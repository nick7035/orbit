package com.orbit.market.contract;

import com.orbit.market.contract.ContractRepository.ContractRow;
import com.orbit.market.contract.ContractRepository.MilestoneRow;
import com.orbit.task.TaskDtos;
import com.orbit.task.TaskService;
import com.orbit.team.TeamDto;
import com.orbit.team.TeamMember;
import com.orbit.team.TeamRepository;
import com.orbit.team.TeamService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 외주 계약 → Orbit 팀 공간.
 * 계약금을 받았다고 확인하면(계약이 진행 중이 되면) 이 외주만의 팀 공간을 만들어요.
 *   - 이름 "[외주] 계약 제목", 프로젝트 이름 = 계약 제목, 마감 = 마지막 단계 마감일
 *   - 팀장: 확인한 작업자. 팀 프로필이면 그 팀의 팀원도 모두 팀원으로
 *   - 계약 단계(마일스톤)마다 할 일 카드 하나 (설명: 이 단계에서 낼 것 · 의뢰 내용 · AI 분석 할 일)
 *   - 그다음 AI 가 단계별로 만들 화면·API·디자인 등을 할 일 카드로 쪼개 넣어요 (WorkspacePlanner, 저장 뒤 따로)
 *   - 의뢰인은 넣지 않아요 (외주 진행 화면의 클라이언트 보기로만)
 * 부르는 쪽(ContractService)의 트랜잭션 안에서 돌아요. 계약 행을 잠근 뒤에 불러야 두 번 안 만들어져요.
 */
@Component
public class ContractWorkspace {

    static final String PREFIX = "[외주] ";

    private final ContractRepository contracts;
    private final TeamService teams;
    private final TeamRepository teamRepository;
    private final TaskService tasks;
    private final JsonMapper json;
    private final WorkspacePlanner planner;

    public ContractWorkspace(ContractRepository contracts, TeamService teams, TeamRepository teamRepository,
                             TaskService tasks, JsonMapper json, WorkspacePlanner planner) {
        this.json = json;
        this.planner = planner;
        this.contracts = contracts;
        this.teams = teams;
        this.teamRepository = teamRepository;
        this.tasks = tasks;
    }

    /** 팀 공간을 만들고 id 를 돌려줘요. 이미 있으면 그 id */
    public long ensure(ContractRow c, long leaderId) {
        var existing = contracts.workspaceTeamOf(c.id());
        if (existing.isPresent()) {
            return existing.get();
        }
        List<MilestoneRow> milestones = contracts.findMilestones(c.id());
        LocalDate deadline = milestones.stream().map(MilestoneRow::dueDate).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        String category = contracts.categoryOf(c.id()).orElse("");
        String template = category.startsWith("DEV") ? "DEV" : "BLANK";

        TeamDto.CreateRequest req = new TeamDto.CreateRequest(cut(PREFIX + c.title(), 100), cut(c.title(), 100),
                template, deadline, cut("외주 진행 · 의뢰인 " + c.clientName(), 200), null, null);
        long teamId = teams.create(req, leaderId).team().id();

        // 팀 프로필로 계약했으면 그 팀의 팀원도 모두 (의뢰인은 빼요)
        Set<Long> members = new LinkedHashSet<>();
        if (c.teamId() != null) {
            members.addAll(contracts.teamMemberIds(c.teamId()));
        } else if (c.profileUserId() != null) {
            members.add(c.profileUserId());
        }
        members.remove(leaderId);
        members.remove(c.clientId());
        for (Long userId : members) {
            teamRepository.insertMember(teamId, userId, TeamMember.MEMBER);
        }

        // 계약 단계 → 할 일 카드. 설명에 "이 단계에서 낼 것" · 의뢰 내용 · (있으면) AI 분석의 할 일을 넣어요.
        // 받은 의뢰함에서 AI 분석을 했으면 그 할 일도 단계 마감일로 카드를 따로 만들어요 (담당은 팀장이 정해요)
        ContractRepository.WorkspaceBrief brief = contracts.workspaceBrief(c.id());
        Map<Long, String> stepNotes = contracts.milestoneDescriptions(c.id());
        Map<Integer, List<AiTask>> aiTasks = aiTasksByStep(brief.aiAnalysis(), milestones);
        // 개인이 맡은 외주는 할 사람이 한 명뿐이라 담당 배정을 건너뛰어요: 모든 카드를 그 사람에게 바로 맡겨요
        Long solo = soloWorker(c, leaderId);
        String original = firstNonBlank(brief.requestDescription(), brief.serviceDescription());
        for (int i = 0; i < milestones.size(); i++) {
            MilestoneRow m = milestones.get(i);
            List<AiTask> mine = aiTasks.getOrDefault(i, List.of());
            StringBuilder d = new StringBuilder();
            d.append("[외주] ").append(c.title()).append(" — ").append(i + 1).append('/').append(milestones.size())
                    .append("단계 (지급 ").append(m.ratioPct()).append("%)\n\n");
            d.append("■ 이 단계에서 낼 것\n").append(firstNonBlank(stepNotes.get(m.id()),
                    "따로 정한 내용이 없어요. 의뢰인과 대화에서 정해 주세요.")).append("\n\n");
            if (!mine.isEmpty()) {
                d.append("■ 할 일 (받은 요청 AI 분석)\n");
                mine.forEach(t -> d.append("- ").append(t.title())
                        .append(t.assignee() == null || solo != null ? "" : " (추천: " + t.assignee() + ")").append('\n'));
                d.append('\n');
            }
            if (i == 0 && !brief.includes().isEmpty()) {
                d.append("■ 패키지에 포함된 것\n");
                brief.includes().forEach(x -> d.append("- ").append(x).append('\n'));
                d.append('\n');
            }
            if (original != null) {
                d.append(brief.requestId() != null ? "■ 의뢰 내용\n" : "■ 서비스 설명\n").append(cut(original, 1500)).append("\n\n");
            }
            d.append("다 되면 외주 진행 화면(/contracts/").append(c.id()).append(")에서 작업물을 보내 주세요.");
            var card = tasks.create(teamId, new TaskDtos.CreateRequest(cut((i + 1) + "단계 · " + m.title(), 200),
                    cut(d.toString(), 5000), solo, m.dueDate()), leaderId);
            // 보드에서 한눈에: 단계 라벨, 기간(앞 단계 마감 다음 날 ~ 이 단계 마감), 납품 전 확인할 것
            planner.decorate(teamId, card.id(), "HIGH", WorkspacePlanner.stepStart(milestones, i), m.dueDate(),
                    List.of("외주", (i + 1) + "단계", "작업물"),
                    List.of("이 단계 할 일 카드 모두 끝내기", "팀 안에서 작업물 확인", "외주 진행 화면에서 작업물 보내기"), leaderId);
        }

        contracts.setWorkspaceTeam(c.id(), teamId);
        // 단계별로 만들 화면·기능을 AI 가 할 일 카드로 쪼개 넣어요 (저장 뒤 따로, 몇 초 걸려요)
        planner.planAfterCommit(c.id(), teamId, leaderId);
        return teamId;
    }

    /** 개인 프로필로 맡은 외주면 그 사람(= 팀장) id, 팀 프로필이면 null (팀장이 담당을 정해요) */
    static Long soloWorker(ContractRow c, long leaderId) {
        return c.teamId() == null ? leaderId : null;
    }

    record AiTask(String title, String milestone, String assignee) {
    }

    /**
     * 받은 의뢰 AI 분석의 할 일을 계약 단계 순번으로 나눠요.
     * 단계 이름이 같으면 그 단계로, 아니면 AI 견적 초안의 몇 번째 단계였는지로 맞춰요 (넘치면 마지막 단계).
     */
    Map<Integer, List<AiTask>> aiTasksByStep(String analysisJson, List<MilestoneRow> milestones) {
        return aiTasksByStep(json, analysisJson, milestones);
    }

    @SuppressWarnings("unchecked")
    static Map<Integer, List<AiTask>> aiTasksByStep(JsonMapper json, String analysisJson, List<MilestoneRow> milestones) {
        Map<Integer, List<AiTask>> out = new HashMap<>();
        if (analysisJson == null || milestones.isEmpty()) {
            return out;
        }
        Map<String, Object> a;
        try {
            a = json.readValue(analysisJson, Map.class);
        } catch (RuntimeException e) {
            return out; // 모양이 이상하면 AI 할 일 없이
        }
        List<String> aiSteps = new ArrayList<>();
        if (a.get("quote") instanceof Map<?, ?> q && q.get("milestones") instanceof List<?> ms) {
            ms.forEach(x -> aiSteps.add(x instanceof Map<?, ?> mm ? String.valueOf(mm.get("title")) : ""));
        }
        if (!(a.get("tasks") instanceof List<?> list)) {
            return out;
        }
        for (Object o : list.stream().limit(20).toList()) {
            if (!(o instanceof Map<?, ?> t) || !(t.get("title") instanceof String title) || title.isBlank()) {
                continue;
            }
            if (Boolean.TRUE.equals(t.get("off"))) {
                continue; // 의뢰함에서 빼기로 고른 할 일
            }
            String step = t.get("milestone") instanceof String st ? st : "";
            int idx = -1;
            for (int i = 0; i < milestones.size(); i++) {
                if (milestones.get(i).title().equals(step)) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                int pos = aiSteps.indexOf(step);
                idx = pos < 0 ? 0 : Math.min(pos, milestones.size() - 1);
            }
            String who = t.get("assignee") instanceof String w && !w.isBlank() ? w : null;
            out.computeIfAbsent(idx, k -> new ArrayList<>()).add(new AiTask(title.strip(), step, who));
        }
        return out;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a.strip() : b != null && !b.isBlank() ? b.strip() : null;
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
