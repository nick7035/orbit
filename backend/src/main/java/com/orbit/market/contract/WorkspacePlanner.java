package com.orbit.market.contract;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.ai.AiClient;
import com.orbit.common.AfterCommit;
import com.orbit.market.contract.ContractRepository.ContractRow;
import com.orbit.market.contract.ContractRepository.MilestoneRow;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.task.TaskDtos;
import com.orbit.task.TaskService;

import tools.jackson.databind.json.JsonMapper;

/**
 * 외주 팀 공간 할 일을 AI 로 쪼개 넣어요 (AI 서버 POST /market/plan).
 * 단계 카드만으로는 "뭘 해야 하는지" 가 안 보여서, 계약 내용·단계·팀원 기술을 보고
 * 화면(페이지)·API·디자인·문서 단위 카드를 할 내용·완료 기준·추천 담당과 함께 만들어요.
 *
 * <p>팀 공간을 만든 요청(계약금 받았어요)이 저장된 뒤 따로 돌아요 (AI 를 기다리느라 버튼이 느려지지 않게).
 * AI 서버가 꺼져 있거나 실패하면, 의뢰함 AI 분석에서 고른 할 일이 있으면 그걸로 넣어요.
 * 외주 진행 화면의 "AI 로 할 일 뽑기" 버튼으로 다시 돌릴 수 있어요.
 */
@Component
public class WorkspacePlanner {

    private static final Logger log = LoggerFactory.getLogger(WorkspacePlanner.class);
    static final String MARK = "AI 할 일 초안";

    public record PlanStep(String title, String description, String dueDate) {
    }

    public record PlanMember(String name, List<String> skills) {
    }

    public record PlanRequest(String title, String category, String description, List<String> includes,
                              List<PlanStep> steps, List<PlanMember> members, List<String> hints) {
    }

    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "workspace-plan");
        t.setDaemon(true);
        return t;
    });

    private final ContractRepository contracts;
    private final AiClient ai;
    private final TaskService tasks;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final NotificationService notifications;
    private final TransactionTemplate tx;
    private final com.orbit.task.TaskRepository taskRepository;
    private final com.orbit.task.TaskDetailRepository taskDetails;

    public WorkspacePlanner(ContractRepository contracts, AiClient ai, TaskService tasks, JdbcTemplate jdbc,
                            JsonMapper json, NotificationService notifications, PlatformTransactionManager txm,
                            com.orbit.task.TaskRepository taskRepository, com.orbit.task.TaskDetailRepository taskDetails) {
        this.taskRepository = taskRepository;
        this.taskDetails = taskDetails;
        this.contracts = contracts;
        this.ai = ai;
        this.tasks = tasks;
        this.jdbc = jdbc;
        this.json = json;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(txm);
    }

    /** 지금 트랜잭션이 저장된 뒤 따로 돌려요. 실패해도 계약금 확인은 그대로예요 */
    public void planAfterCommit(long contractId, long teamId, long leaderId) {
        AfterCommit.run(() -> exec.submit(() -> {
            try {
                run(contractId, teamId, leaderId, true);
            } catch (RuntimeException e) {
                log.warn("외주 팀 공간 AI 할 일을 만들지 못했어요 (contract {})", contractId, e);
            }
        }));
    }

    /**
     * AI 로 할 일을 만들어 넣고 몇 개 넣었는지 돌려줘요.
     * fallback 이면 AI 가 실패했을 때 의뢰함 분석의 할 일로 넣어요 (버튼으로 부를 때는 실패를 그대로 알려요).
     */
    public int run(long contractId, long teamId, long leaderId, boolean fallback) {
        ContractRow c = contracts.findContract(contractId).orElseThrow();
        List<MilestoneRow> milestones = contracts.findMilestones(contractId);
        if (milestones.isEmpty()) {
            return 0;
        }
        ContractRepository.WorkspaceBrief brief = contracts.workspaceBrief(contractId);
        Map<Long, String> notes = contracts.milestoneDescriptions(contractId);
        List<PlanStep> steps = milestones.stream().map(m -> new PlanStep(m.title(), notes.get(m.id()),
                m.dueDate() == null ? null : m.dueDate().toString())).limit(20).toList(); // AI 서버 상한: 단계 20개
        List<Map<String, Object>> drafted;
        try {
            // AI 서버 상한(넘으면 422): 제목 200자, 설명 20000자, 포함 30개, 팀원 30명(기술 30개씩)
            String desc = java.util.Objects.requireNonNullElse(firstNonBlank(brief.requestDescription(), brief.serviceDescription()), "");
            PlanRequest req = new PlanRequest(cut(c.title(), 200), contracts.categoryOf(contractId).orElse(null),
                    cut(desc, 20000), brief.includes() == null ? List.of() : brief.includes().stream().limit(30).toList(),
                    steps, members(teamId, c.profileId()).stream().limit(30).toList(), hints(brief.aiAnalysis()));
            @SuppressWarnings("unchecked")
            Map<String, Object> res = ai.post("/market/plan", req, Map.class);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> list = (List<Map<String, Object>>) res.getOrDefault("tasks", List.of());
            drafted = list;
        } catch (RuntimeException e) {
            if (!fallback) {
                throw e;
            }
            log.info("AI 서버로 할 일을 못 만들어서 의뢰함 분석의 할 일로 넣어요 (contract {}): {}", contractId, e.getMessage());
            drafted = analysisTasks(brief.aiAnalysis(), milestones);
        }
        if (drafted.isEmpty()) {
            return 0;
        }
        List<Map<String, Object>> rows = drafted;
        Long solo = ContractWorkspace.soloWorker(c, leaderId); // 개인 외주: 모든 카드를 그 사람에게
        Integer added = tx.execute(status -> {
            int n = 0;
            // 다시 뽑아도 같은 할 일이 또 들어가지 않게: 이 팀 보드에 이미 있는 제목은 건너뛰어요
            Set<String> seen = new HashSet<>();
            for (String t : jdbc.queryForList("select title from tasks where team_id = ?", String.class, teamId)) {
                seen.add(norm(t));
            }
            for (Map<String, Object> t : rows) {
                int step = Math.min(Math.max(num(t.get("step"), 1), 1), milestones.size());
                MilestoneRow m = milestones.get(step - 1);
                String title = str(t.get("title"));
                if (title == null || !seen.add(norm(title))) {
                    continue;
                }
                StringBuilder d = new StringBuilder();
                d.append("[외주] ").append(c.title()).append(" — ").append(step).append("단계 '").append(m.title())
                        .append("' (").append(MARK).append(")\n");
                String kindKey = str(t.get("kind"));
                String kind = kindKey == null ? null : KIND.get(kindKey);
                String who = solo != null ? null : str(t.get("assignee")); // 개인 외주는 추천 담당을 안 적어요
                if (kind != null || who != null) {
                    d.append(kind == null ? "" : "구분: " + kind).append(kind != null && who != null ? " · " : "")
                            .append(who == null ? "" : "추천 담당: " + who).append('\n');
                }
                int hours = num(t.get("estimateHours"), 0);
                if (hours > 0) {
                    d.append("예상 시간: 약 ").append(hours).append("시간\n");
                }
                String detail = str(t.get("detail"));
                if (detail != null) {
                    d.append('\n').append(detail).append('\n');
                }
                LocalDate due = m.dueDate();
                var card = tasks.create(teamId, new TaskDtos.CreateRequest(cut(title, 200), cut(d.toString(), 5000), solo, due),
                        leaderId);
                // 우선순위·기간·라벨(외주·N단계·구분)·체크리스트(세부 작업·완료 기준)까지 채워요
                List<String> labels = new ArrayList<>(List.of("외주", step + "단계"));
                if (kind != null) {
                    labels.add(kind);
                }
                List<String> checklist = new ArrayList<>();
                if (t.get("checklist") instanceof List<?> items) {
                    items.forEach(x -> {
                        String s = str(x);
                        if (s != null) {
                            checklist.add(s);
                        }
                    });
                }
                decorate(teamId, card.id(), str(t.get("priority")), stepStart(milestones, step - 1), due, labels,
                        checklist, leaderId);
                n++;
            }
            if (n > 0) {
                List<Long> to = jdbc.queryForList("select user_id from team_members where team_id = ?", Long.class, teamId);
                notifications.send(Notice.of(NotificationType.TEAM, teamId, "외주 할 일 " + n + "개를 넣었어요")
                        .body("'" + c.title() + "' 단계별로 만들 화면·기능을 할 일로 나눴어요 (AI 초안)")
                        .link("/teams/" + teamId + "/board"), to);
            }
            return n;
        });
        return added == null ? 0 : added;
    }

    /**
     * 카드 속성 채우기: 우선순위, 시작일(마감보다 늦으면 빼요), 라벨(30자), 체크리스트(최대 10개).
     * 실패해도 카드는 그대로 둬요
     */
    public void decorate(long teamId, long taskId, String priority, LocalDate start, LocalDate due,
                         List<String> labels, List<String> checklist, long userId) {
        try {
            com.orbit.task.TaskPriority p;
            try {
                p = priority == null ? com.orbit.task.TaskPriority.MEDIUM : com.orbit.task.TaskPriority.valueOf(priority);
            } catch (IllegalArgumentException e) {
                p = com.orbit.task.TaskPriority.MEDIUM;
            }
            LocalDate s = start != null && due != null && start.isAfter(due) ? null : start;
            List<String> ls = labels.stream().map(x -> cut(x.strip(), 30)).filter(x -> !x.isEmpty()).distinct().toList();
            taskRepository.updateProperties(teamId, taskId, p, s, due, ls);
            checklist.stream().map(x -> cut(x.strip(), 200)).filter(x -> !x.isEmpty()).distinct().limit(10)
                    .forEach(x -> taskDetails.insertChecklistItem(taskId, x, userId));
        } catch (RuntimeException e) {
            log.warn("할 일 카드 속성을 채우지 못했어요 (task {})", taskId, e);
        }
    }

    /** i 번째 단계(0부터)의 시작일: 앞 단계 마감 다음 날, 첫 단계는 오늘 */
    static LocalDate stepStart(List<MilestoneRow> milestones, int i) {
        if (i <= 0) {
            return LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        }
        LocalDate prev = milestones.get(i - 1).dueDate();
        return prev == null ? null : prev.plusDays(1);
    }

    /** 같은 제목인지 비교용: 앞뒤·가운데 공백과 대소문자를 무시 */
    private static String norm(String t) {
        return t == null ? "" : t.strip().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    private static final Map<String, String> KIND = Map.of("SCREEN", "화면", "SERVER", "서버", "DESIGN", "디자인",
            "DOC", "기획·문서", "TEST", "테스트·배포", "ETC", "기타");

    /** 팀원 이름과 기술: 개인 마켓 프로필 기술, 없으면 계약한 프로필(팀) 기술 */
    private List<PlanMember> members(long teamId, long profileId) {
        return jdbc.query("""
                select coalesce(nullif(u.nickname, ''), u.name) as name,
                       coalesce((select mp.skills from market_profiles mp where mp.user_id = u.id
                                  and cardinality(mp.skills) > 0 limit 1),
                                (select p.skills from market_profiles p where p.id = ?)) as skills
                  from team_members tm join users u on u.id = tm.user_id
                 where tm.team_id = ?
                 order by tm.joined_at
                """, (rs, i) -> {
            java.sql.Array a = rs.getArray("skills");
            List<String> skills = a == null ? List.of()
                    : java.util.Arrays.stream((Object[]) a.getArray()).map(String::valueOf).limit(30).toList();
            return new PlanMember(rs.getString("name"), skills);
        }, profileId, teamId);
    }

    /** 의뢰함 AI 분석에서 참고로 넘길 것: 기능 이름 + 고른 할 일 */
    @SuppressWarnings("unchecked")
    private List<String> hints(String analysisJson) {
        if (analysisJson == null) {
            return List.of();
        }
        try {
            Map<String, Object> a = json.readValue(analysisJson, Map.class);
            List<String> out = new ArrayList<>();
            if (a.get("features") instanceof List<?> fs) {
                for (Object o : fs) {
                    if (o instanceof Map<?, ?> f && f.get("name") instanceof String name) {
                        out.add("기능: " + (f.get("area") instanceof String area ? area + " · " : "") + name);
                    }
                }
            }
            if (a.get("tasks") instanceof List<?> ts) {
                for (Object o : ts) {
                    if (o instanceof Map<?, ?> t && t.get("title") instanceof String title && !Boolean.TRUE.equals(t.get("off"))) {
                        out.add("할 일: " + title);
                    }
                }
            }
            return out.stream().limit(40).toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** AI 서버를 못 쓸 때: 의뢰함 분석의 할 일(고른 것)을 단계에 맞춰서 */
    private List<Map<String, Object>> analysisTasks(String analysisJson, List<MilestoneRow> milestones) {
        List<Map<String, Object>> out = new ArrayList<>();
        ContractWorkspace.aiTasksByStep(json, analysisJson, milestones).forEach((idx, list) -> list.forEach(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("step", idx + 1);
            m.put("title", t.title());
            m.put("assignee", t.assignee());
            out.add(m);
        }));
        out.sort(java.util.Comparator.comparingInt(m -> (Integer) m.get("step")));
        return out;
    }

    private static int num(Object o, int dflt) {
        return o instanceof Number n ? n.intValue() : dflt;
    }

    private static String str(Object o) {
        return o instanceof String s && !s.isBlank() ? s.strip() : null;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return null;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
