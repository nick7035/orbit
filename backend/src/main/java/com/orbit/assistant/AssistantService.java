package com.orbit.assistant;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.orbit.ai.AiClient;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;
import com.orbit.team.TeamMenuRepository;
import com.orbit.team.TeamMenus;

/**
 * AI 비서: 팀 일정·할 일을 모아 AI 서버에 물어보고, 돌아온 제안(일정 넣기·지우기, 회의 예약·취소)을 다시 검사해서 돌려줘요.
 * 여기서는 아무것도 만들거나 지우지 않아요. 화면이 확인 카드를 보여 주고, 사용자가 누르면 기존 API 로 실행해요.
 */
@Service
public class AssistantService {

    static final int MAX_MESSAGES = 12;
    static final int MAX_TEXT = 1000;
    static final int MAX_TOTAL = 6000;
    static final int MAX_EVENTS = 80;
    static final int MAX_TASKS = 50;
    /** AI 서버 AssistantRequest.members 상한 (ai-server/app/assistant_schemas.py). 묻는 사람은 asker 로 따로 가요 */
    static final int MAX_MEMBERS = 100;
    static final int DAYS_BACK = 7;
    static final int DAYS_AHEAD = 60;
    static final int NEAR_DAYS = 14;
    static final String AI_FAILED_TEXT = "AI 비서가 지금 답하지 못했어요. 잠시 뒤에 다시 물어봐 주세요";

    private static final String WEEKDAYS = "월화수목금토일";
    private static final DateTimeFormatter NOW = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final DateTimeFormatter HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm");

    private final AiClient ai;
    private final TeamAccess access;
    private final AssistantRepository repository;
    private final TeamLookup lookup;
    private final TeamMenuRepository menus;
    private final AssistantLimiter limiter;
    private final Clock clock;

    @Autowired
    public AssistantService(AiClient ai, TeamAccess access, AssistantRepository repository, TeamLookup lookup,
                            TeamMenuRepository menus, AssistantLimiter limiter) {
        this(ai, access, repository, lookup, menus, limiter, Clock.systemUTC());
    }

    AssistantService(AiClient ai, TeamAccess access, AssistantRepository repository, TeamLookup lookup,
                     TeamMenuRepository menus, AssistantLimiter limiter, Clock clock) {
        this.ai = ai;
        this.access = access;
        this.repository = repository;
        this.lookup = lookup;
        this.menus = menus;
        this.limiter = limiter;
        this.clock = clock;
    }

    public AssistantDtos.ChatResponse chat(long teamId, long userId, AssistantDtos.ChatRequest request) {
        TeamMember me = access.requireMember(teamId, userId);
        List<AssistantDtos.AiMessage> conversation = validate(request);
        try (AssistantLimiter.Permit permit = limiter.acquire(userId)) {
            ZonedDateTime now = ZonedDateTime.now(clock.withZone(AssistantSanitizer.SEOUL));
            AssistantRepository.TeamRow team = repository.team(teamId);
            boolean travel = TeamMenus.TRAVEL_TEMPLATE.equals(team.template());
            List<TeamMenus.Menu> teamMenus = menus.findTeamMenus(teamId);
            boolean canEvent = menuOn(teamMenus, "calendar");
            boolean canMeeting = !travel && menuOn(teamMenus, "meeting");
            boolean hasTasks = !travel && menuOn(teamMenus, "board");

            List<TeamLookup.UserBrief> members = lookup.members(teamId);
            String asker = members.stream().filter(m -> m.id() == userId).map(TeamLookup.UserBrief::name).findFirst().orElse("나");

            List<AssistantRepository.EventRow> rows = repository.events(teamId,
                    now.toLocalDate().minusDays(DAYS_BACK).atStartOfDay(AssistantSanitizer.SEOUL).toOffsetDateTime(),
                    now.toLocalDate().plusDays(DAYS_AHEAD + 1L).atStartOfDay(AssistantSanitizer.SEOUL).toOffsetDateTime());
            List<AssistantRepository.EventRow> pickedEvents = pickEvents(rows, now);
            List<AssistantRepository.TaskRow> openTasks = hasTasks ? repository.openTasks(teamId) : List.of();
            List<AssistantRepository.TaskRow> pickedTasks = pickTasks(openTasks, userId, now);

            // 이름은 팀원 목록에서 먼저 찾고, 없는 사람(나간 팀원)만 한 번에 더 물어봐요
            Map<Long, TeamLookup.UserBrief> names = new HashMap<>();
            members.forEach(m -> names.put(m.id(), m));
            List<Long> missing = new ArrayList<>();
            pickedEvents.stream().map(AssistantRepository.EventRow::createdBy).filter(java.util.Objects::nonNull)
                    .filter(id -> !names.containsKey(id)).distinct().forEach(missing::add);
            pickedTasks.stream().map(AssistantRepository.TaskRow::assigneeId).filter(java.util.Objects::nonNull)
                    .filter(id -> !names.containsKey(id) && !missing.contains(id)).distinct().forEach(missing::add);
            if (!missing.isEmpty()) {
                names.putAll(lookup.users(teamId, missing));
            }

            // 질문자가 지울 수 있는 항목: 일정은 만든 사람·팀장·관리자, 예약 회의는 만든 사람·팀장 (시작 전만). 취소/삭제 API 와 같은 규칙이에요
            boolean manage = me.canManage();
            boolean leader = me.isLeader();
            Map<Long, AssistantRepository.EventRow> eventTargets = new HashMap<>();
            Map<Long, AssistantRepository.EventRow> meetingTargets = new HashMap<>();
            for (AssistantRepository.EventRow e : pickedEvents) {
                if (deletable(e, userId, manage, leader, canEvent, canMeeting)) {
                    (e.meeting() ? meetingTargets : eventTargets).put(e.id(), e);
                }
            }

            AssistantDtos.AiRequest aiRequest = new AssistantDtos.AiRequest(
                    now.format(NOW),
                    team.name(),
                    asker,
                    members.stream().map(TeamLookup.UserBrief::name).limit(MAX_MEMBERS).toList(),
                    groupEvents(pickedEvents, names, now, userId, manage, leader, canEvent, canMeeting),
                    rows.size() > pickedEvents.size() ? "전체 " + rows.size() + "건 중 " + pickedEvents.size() + "건만 보여 줘요" : "",
                    pickedTasks.stream().map(t -> taskLine(t, userId, names, now)).toList(),
                    openTasks.size() > pickedTasks.size() ? "안 끝난 카드 " + openTasks.size() + "개 중 " + pickedTasks.size() + "개만 보여 줘요" : "",
                    teamInfo(team, now.toLocalDate()),
                    canEvent, canMeeting, hasTasks,
                    conversation);

            AssistantDtos.AiResult result;
            try {
                result = ai.postQuick("/assistant", aiRequest, AssistantDtos.AiResult.class);
            } catch (BusinessException e) {
                if (e.getErrorCode() == ErrorCode.AI_FAILED) {
                    // 공용 문구("AI 요약에 실패했어요")는 건드리지 않고 비서 문구로 바꿔요. AI 서버가 준 문구가 있으면 그대로 써요
                    String message = ErrorCode.AI_FAILED.message().equals(e.getMessage()) ? AI_FAILED_TEXT : e.getMessage();
                    throw new BusinessException(ErrorCode.AI_FAILED, message);
                }
                throw e;
            }
            return AssistantSanitizer.sanitize(result, now, canEvent, canMeeting, new AssistantSanitizer.Targets(eventTargets, meetingTargets));
        }
    }

    // ── 요청 검사 ──────────────────────────────────────────────

    /** 대화 검사 (개수 12 · 한 줄 1000자(AI 답은 1500자) · 합 6000자 · 마지막은 user). 모자라면 400 */
    static List<AssistantDtos.AiMessage> validate(AssistantDtos.ChatRequest request) {
        List<AssistantDtos.Message> messages = request == null ? null : request.messages();
        if (messages == null || messages.isEmpty()) {
            throw bad("보낼 말을 적어 주세요");
        }
        if (messages.size() > MAX_MESSAGES) {
            throw bad("대화가 너무 길어요. 새 대화로 시작해 주세요");
        }
        List<AssistantDtos.AiMessage> out = new ArrayList<>();
        int total = 0;
        for (AssistantDtos.Message m : messages) {
            if (m == null || m.role() == null || !("user".equals(m.role()) || "assistant".equals(m.role()))) {
                throw bad("대화 형식이 맞지 않아요");
            }
            String text = m.text() == null ? "" : m.text().strip();
            if (text.isEmpty()) {
                throw bad("빈 말은 보낼 수 없어요");
            }
            // AI 답은 최대 REPLY_MAX 자까지 돌려주니, 다음 질문에 그대로 실려 와도 받아야 해요
            if ("assistant".equals(m.role()) ? text.length() > AssistantSanitizer.REPLY_MAX : text.length() > MAX_TEXT) {
                throw bad("한 번에 " + MAX_TEXT + "자까지 보낼 수 있어요");
            }
            total += text.length();
            out.add(new AssistantDtos.AiMessage(m.role(), text));
        }
        if (total > MAX_TOTAL) {
            throw bad("대화가 너무 길어요. 새 대화로 시작해 주세요");
        }
        if (!"user".equals(out.get(out.size() - 1).role())) {
            throw bad("마지막 말은 사용자가 한 말이어야 해요");
        }
        return out;
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }

    private static boolean menuOn(List<TeamMenus.Menu> menus, String key) {
        return menus.stream().anyMatch(m -> key.equals(m.key()) && m.on());
    }

    // ── 맥락 고르기 ────────────────────────────────────────────

    /** 끝난 회의는 이미 뺐어요. 오늘~+14일 → +15~+60일 → 지난 7일 순으로 80건까지, 각 묶음은 시간순 */
    static List<AssistantRepository.EventRow> pickEvents(List<AssistantRepository.EventRow> rows, ZonedDateTime now) {
        LocalDate today = now.toLocalDate();
        Comparator<AssistantRepository.EventRow> byTime = Comparator.comparing(AssistantRepository.EventRow::startsAt);
        List<AssistantRepository.EventRow> near = new ArrayList<>();
        List<AssistantRepository.EventRow> far = new ArrayList<>();
        List<AssistantRepository.EventRow> past = new ArrayList<>();
        for (AssistantRepository.EventRow e : rows) {
            LocalDate end = e.lastDay();
            LocalDate start = e.startsAt().atZoneSameInstant(AssistantSanitizer.SEOUL).toLocalDate();
            if (end.isBefore(today)) {
                past.add(e);
            } else if (!start.isAfter(today.plusDays(NEAR_DAYS))) {
                near.add(e);
            } else {
                far.add(e);
            }
        }
        List<AssistantRepository.EventRow> out = new ArrayList<>();
        for (List<AssistantRepository.EventRow> group : List.of(near, far, past)) {
            group.sort(byTime);
            for (AssistantRepository.EventRow e : group) {
                if (out.size() < MAX_EVENTS) {
                    out.add(e);
                }
            }
        }
        out.sort(byTime);
        return out;
    }

    /** 내 카드 → 마감 지남·임박(7일) → 진행 중·검토(첫 칸이 아닌 칸) → 나머지, 50개까지 */
    static List<AssistantRepository.TaskRow> pickTasks(List<AssistantRepository.TaskRow> rows, long userId, ZonedDateTime now) {
        OffsetDateTime soon = now.plusDays(7).toOffsetDateTime();
        Comparator<AssistantRepository.TaskRow> order = Comparator
                .comparingInt((AssistantRepository.TaskRow t) -> rank(t, userId, soon))
                .thenComparing(AssistantRepository.TaskRow::dueAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Comparator.comparingInt(AssistantRepository.TaskRow::number).reversed());
        return rows.stream().sorted(order).limit(MAX_TASKS).toList();
    }

    private static int rank(AssistantRepository.TaskRow t, long userId, OffsetDateTime soon) {
        if (t.assigneeId() != null && t.assigneeId() == userId) {
            return 0;
        }
        if (t.dueAt() != null && !t.dueAt().isAfter(soon)) {
            return 1;
        }
        return "TODO".equals(t.stage()) ? 3 : 2;
    }

    // ── 한 줄 압축 ─────────────────────────────────────────────

    /** 일정 묶음 이름 (시간 순). ai-server 가 같은 이름으로 블록을 만들어요 */
    static final List<String> GROUPS = List.of("지난주 이전", "이번 주 지난 날", "오늘", "이번 주 남은 날", "다음 주", "그 뒤");

    /**
     * 그 날짜가 오늘 기준 어느 묶음인지. 이번 주 = 오늘이 속한 월~일.
     * "이번 주 남은 날" 은 내일~일요일, "이번 주 지난 날" 은 월요일~어제예요.
     */
    static String groupOf(LocalDate d, LocalDate today) {
        if (d.equals(today)) {
            return "오늘";
        }
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        LocalDate nextMonday = monday.plusDays(7);
        if (d.isBefore(monday)) {
            return "지난주 이전";
        }
        if (d.isBefore(today)) {
            return "이번 주 지난 날";
        }
        if (d.isBefore(nextMonday)) {
            return "이번 주 남은 날";
        }
        return d.isBefore(nextMonday.plusDays(7)) ? "다음 주" : "그 뒤";
    }

    /** 고른 일정을 묶음별 줄로 나눠요. 여러 날 일정은 걸치는 묶음마다 넣어요 (80건 제한은 일정 개수 기준이라 이미 지켜졌어요) */
    static List<AssistantDtos.EventGroup> groupEvents(List<AssistantRepository.EventRow> picked,
                                                      Map<Long, TeamLookup.UserBrief> names, ZonedDateTime now,
                                                      long userId, boolean manage, boolean leader,
                                                      boolean canEvent, boolean canMeeting) {
        LocalDate today = now.toLocalDate();
        Map<String, List<String>> byGroup = new java.util.LinkedHashMap<>();
        GROUPS.forEach(g -> byGroup.put(g, new ArrayList<>()));
        for (AssistantRepository.EventRow e : picked) {
            String line = eventLine(e, names, now, deletable(e, userId, manage, leader, canEvent, canMeeting));
            LocalDate from = e.startsAt().atZoneSameInstant(AssistantSanitizer.SEOUL).toLocalDate();
            LocalDate to = e.meeting() ? from : e.lastDay();
            java.util.Set<String> labels = new java.util.HashSet<>();
            for (LocalDate d = from; !d.isAfter(to) && !d.isAfter(from.plusDays(120)); d = d.plusDays(1)) {
                labels.add(groupOf(d, today));
            }
            for (String g : GROUPS) {
                if (labels.contains(g)) {
                    byGroup.get(g).add(line);
                }
            }
        }
        return byGroup.entrySet().stream().map(en -> new AssistantDtos.EventGroup(en.getKey(), List.copyOf(en.getValue()))).toList();
    }

    /** 질문자가 이 항목을 지울 수 있는지. 회의는 시작 전만, 팀이 그 메뉴를 껐으면(여행 팀 회의 포함) 지울 수 없어요 */
    static boolean deletable(AssistantRepository.EventRow e, long userId, boolean manage, boolean leader,
                             boolean canEvent, boolean canMeeting) {
        if (e.meeting() ? !canMeeting : !canEvent) {
            return false;
        }
        boolean mine = e.createdBy() != null && e.createdBy() == userId;
        return e.meeting() ? (mine || leader) && !e.started() : mine || manage;
    }

    /** 줄 맨 앞 고정 자리에 참조 번호 [E일정id] / [M회의id], 지울 수 있으면 [E12·지울 수 있음] (사용자 글보다 앞이라 흉내 낼 수 없어요) */
    static String eventLine(AssistantRepository.EventRow e, Map<Long, TeamLookup.UserBrief> authors, ZonedDateTime now, boolean deletable) {
        ZonedDateTime s = e.startsAt().atZoneSameInstant(AssistantSanitizer.SEOUL);
        ZonedDateTime en = e.endsAt().atZoneSameInstant(AssistantSanitizer.SEOUL);
        LocalDate last = e.lastDay();
        StringBuilder sb = new StringBuilder(e.meeting() ? "[M" : "[E").append(e.id()).append(deletable ? "·지울 수 있음" : "").append("] ");
        if (e.allDay()) {
            sb.append(day(s.toLocalDate(), now));
            if (!s.toLocalDate().equals(last)) {
                sb.append('~').append(day(last, now));
            }
            sb.append(" 종일");
        } else if (e.meeting()) {
            sb.append(day(s.toLocalDate(), now)).append(' ').append(s.format(HOUR_MINUTE)); // 회의는 끝 시각이 없어요
        } else {
            sb.append(day(s.toLocalDate(), now)).append(' ').append(s.format(HOUR_MINUTE)).append('~');
            if (!s.toLocalDate().equals(last)) {
                sb.append(day(last, now)).append(' ');
            }
            sb.append(last.equals(en.toLocalDate()) ? en.format(HOUR_MINUTE) : "24:00");
        }
        if (e.meeting() && e.started()) {
            sb.append(" (이미 시작함)");
        }
        LocalDate today = now.toLocalDate();
        LocalDate startDay = s.toLocalDate();
        LocalDate endDay = e.meeting() ? startDay : last;
        if (!startDay.equals(endDay)) {
            // 여러 날 일정: 오늘과의 관계를 줄에 말로 적어요 (모델이 "진행 중" 을 제멋대로 풀지 않게)
            if (endDay.equals(today)) {
                sb.append(", 오늘 끝남");
            } else if (startDay.equals(today)) {
                sb.append(", 오늘 시작");
            } else if (startDay.isBefore(today) && endDay.isAfter(today)) {
                sb.append(", 진행 중, ").append(plainDay(endDay, now)).append("에 끝남");
            }
        }
        sb.append(' ').append(e.meeting() ? "[회의] " : "").append(oneLine(e.title(), 100));
        String location = oneLine(e.location(), 40);
        if (!location.isEmpty()) {
            sb.append(" @").append(location);
        }
        TeamLookup.UserBrief author = e.createdBy() == null ? null : authors.get(e.createdBy());
        if (author != null) {
            sb.append(" · 작성 ").append(oneLine(author.name(), 30));
        }
        return sb.toString();
    }

    static String taskLine(AssistantRepository.TaskRow t, long userId, Map<Long, TeamLookup.UserBrief> assignees, ZonedDateTime now) {
        StringBuilder sb = new StringBuilder("#").append(t.number()).append(' ').append(oneLine(t.title(), 100));
        sb.append(" | ").append(oneLine(t.columnName(), 30)).append(" | ");
        if (t.assigneeId() == null) {
            sb.append("담당 없음");
        } else {
            TeamLookup.UserBrief a = assignees.get(t.assigneeId());
            sb.append(a == null ? "담당자" : oneLine(a.name(), 30));
            if (t.assigneeId() == userId) {
                sb.append("(나)");
            }
        }
        if (t.dueAt() != null) {
            sb.append(" | 마감 ").append(day(t.dueAt().atZoneSameInstant(AssistantSanitizer.SEOUL).toLocalDate(), now));
        }
        return sb.toString();
    }

    static String teamInfo(AssistantRepository.TeamRow team, LocalDate today) {
        List<String> parts = new ArrayList<>();
        if (team.startDate() != null) {
            parts.add("팀 시작 " + team.startDate());
        }
        if (team.finalDeadline() != null) {
            long left = ChronoUnit.DAYS.between(today, team.finalDeadline());
            parts.add("최종 마감 " + team.finalDeadline() + (left >= 0 ? " (D-" + left + ")" : " (" + (-left) + "일 지남)"));
        }
        return String.join(" · ", parts);
    }

    /**
     * 12/4(금·내일) 처럼 날짜마다 오늘과의 관계를 코드로 계산해서 붙여요 (AI 가 이번 주·다음 주를 틀리지 않게).
     * 이번 주 = 오늘이 속한 월~일. 올해가 아니면 앞에 연도.
     */
    static String day(LocalDate d, ZonedDateTime now) {
        String year = d.getYear() == now.getYear() ? "" : d.getYear() + "/";
        return year + d.getMonthValue() + "/" + d.getDayOfMonth() + "(" + WEEKDAYS.charAt(d.getDayOfWeek().getValue() - 1)
                + "·" + relation(d, now.toLocalDate()) + ")";
    }

    static String relation(LocalDate d, LocalDate today) {
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        LocalDate nextMonday = monday.plusDays(7);
        // 오늘·내일도 어느 주인지 같이 적어요 ("이번 주" 질문에서 내일 일정이 빠지지 않게)
        if (d.equals(today)) {
            return "오늘·이번 주";
        }
        if (d.equals(today.plusDays(1))) {
            return d.isBefore(nextMonday) ? "내일·이번 주" : "내일·다음 주";
        }
        LocalDate afterNext = monday.plusDays(14);
        LocalDate lastMonday = monday.minusDays(7);
        if (!d.isBefore(monday) && d.isBefore(nextMonday)) {
            return d.isBefore(today) ? "이번 주 지난 날" : "이번 주";
        }
        if (!d.isBefore(nextMonday) && d.isBefore(afterNext)) {
            return "다음 주";
        }
        if (!d.isBefore(lastMonday) && d.isBefore(monday)) {
            return "지난주";
        }
        return d.isAfter(today) ? "그 뒤" : "그 전";
    }

    /** 12/7(월) — 관계 표시 없이 날짜·요일만 (올해가 아니면 연도) */
    private static String plainDay(LocalDate d, ZonedDateTime now) {
        return (d.getYear() == now.getYear() ? "" : d.getYear() + "/") + d.getMonthValue() + "/" + d.getDayOfMonth()
                + "(" + WEEKDAYS.charAt(d.getDayOfWeek().getValue() - 1) + ")";
    }

    /** 줄바꿈·제어문자를 공백으로, 길이를 자른 한 줄 */
    private static String oneLine(String text, int max) {
        String t = AssistantSanitizer.clean(text == null ? null : text.replaceAll("\\s+", " "), max);
        return t == null ? "" : t;
    }
}
