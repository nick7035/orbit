package com.orbit.contribution;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.contribution.ContributionDtos.Activity;
import com.orbit.contribution.ContributionDtos.Kind;
import com.orbit.contribution.ContributionDtos.Parts;
import com.orbit.contribution.ContributionDtos.Scored;
import com.orbit.team.TeamAccess;

/**
 * 기여도: "몇 번 눌렀나"가 아니라 "실제로 해낸 일"을 점수로 보여 줘요. 팀원만 볼 수 있어요.
 * 대화는 점수에 넣지 않아요 (채팅 기능·기록은 그대로예요).
 *
 * 점수표는 여기 WEIGHTS 한 곳에서만 바꿔요. 점수는 저장하지 않고 볼 때마다 실제 데이터에서 다시 계산해요.
 *   업무 완료 5점: 승인되어 완료된 카드의 담당자. 다시 열리면 빠져요
 *   업무 생성 1점: 카드를 만든 사람. 지운 카드는 빠지고, 한 사람이 하루(한국 날짜)에 5점까지만
 *   파일 기여 3점: 업무 제출에 첨부해 그 업무와 함께 승인된 파일을 올린 사람. 파일 하나에 한 번 (새 버전·이름 바꾸기는 다시 안 줘요)
 *   업무 검증 2점: 다른 사람 카드를 승인한 사람. 본인 카드를 승인했으면 0점 (승인 자체는 그대로)
 *   회의 참석 1점: 끝난 회의에 10분 넘게 있었으면 (회의 하나에 한 번)
 *   코드 커밋 2점: 팀 저장소 커밋을 했거나 실시간 코딩으로 함께 고쳤으면. 한 사람이 하루에 6점까지 (머지 커밋은 빼요)
 * 기간은 활동이 일어난 날짜로 나눠요: 완료·검증 = 승인 시각, 생성 = 만든 시각, 파일 = 승인 시각.
 */
@Service
public class ContributionService {

    /** 1건당 점수: 업무 완료 5 · 업무 생성 1 (하루 5점까지) · 파일 기여 3 · 업무 검증 2 · 회의 참석 1 · 코드 커밋 2 (하루 6점까지) */
    static final ContributionDtos.Weights WEIGHTS = new ContributionDtos.Weights(5, 1, 3, 2, 1, 2, 5, 6);
    /** 주별 흐름은 늘 최근 8주 */
    static final int WEEKS = 8;
    /** 상세 활동 목록은 최근 것부터 이만큼까지 */
    static final int DETAIL_LIMIT = 200;
    static final String NOTE_SELF_REVIEW = "본인 카드 승인이라 0점";
    static final String NOTE_DAILY_CAP = "하루 " + WEIGHTS.taskCreatedDailyCap() + "점 제한을 넘어 0점";
    static final String NOTE_CODE_CAP = "하루 " + WEIGHTS.codeDailyCap() + "점 제한을 넘어 0점";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ContributionRepository repository;
    private final FileReviewTable fileTable;
    private final TeamAccess teamAccess;
    private final Supplier<LocalDate> today;

    @Autowired
    public ContributionService(ContributionRepository repository, FileReviewTable fileTable, TeamAccess teamAccess) {
        this(repository, fileTable, teamAccess, () -> LocalDate.now(SEOUL));
    }

    /** 테스트에서 오늘 날짜를 정해 쓰려고 */
    ContributionService(ContributionRepository repository, FileReviewTable fileTable, TeamAccess teamAccess,
                        Supplier<LocalDate> today) {
        this.repository = repository;
        this.fileTable = fileTable;
        this.teamAccess = teamAccess;
        this.today = today;
    }

    /** days: 최근 며칠 (7, 28 …). 0 이면 전체 기간 */
    @Transactional(readOnly = true)
    public ContributionDtos.Contribution contribution(Long teamId, int days, Long userId) {
        ContributionDtos.TeamInfo team = prepare(teamId, days, userId);
        LocalDate from = from(days);
        OffsetDateTime since = startOf(from);
        LocalDate firstWeek = thisMonday().minusWeeks(WEEKS - 1L);
        // 비교용 바로 앞 기간: 같은 길이로 이번 기간 바로 전 (전체 기간이면 없어요)
        LocalDate prevFrom = from == null ? null : from.minusDays(days);
        OffsetDateTime prevSince = startOf(prevFrom);
        // 앞 기간·이번 기간·주별 흐름(8주)을 한 번에 읽어요. 모두 날짜 경계라 하루 제한도 그대로 맞아요
        OffsetDateTime fetchFrom = since == null ? null : startOf(prevFrom.isBefore(firstWeek) ? prevFrom : firstWeek);

        boolean ready = fileTable.ready();
        List<ContributionDtos.Member> members = repository.members(teamId);
        List<Scored> scored = score(repository.activities(teamId, fetchFrom, ready));
        List<Scored> inPeriod = within(scored, since);
        List<Scored> before = since == null ? List.of() : scored.stream()
                .filter(s -> !s.activity().at().isBefore(prevSince) && s.activity().at().isBefore(since))
                .toList();

        Map<Long, List<Scored>> byUser = inPeriod.stream().collect(Collectors.groupingBy(s -> s.activity().userId()));
        Map<Long, List<Scored>> prevByUser = before.stream().collect(Collectors.groupingBy(s -> s.activity().userId()));
        int total = members.stream().mapToInt(m -> points(byUser.get(m.userId())).sum()).sum();
        List<ContributionDtos.MemberContribution> rows = members.stream()
                .map(m -> {
                    List<Scored> mine = byUser.get(m.userId());
                    Parts counts = counts(mine);
                    Parts points = points(mine);
                    int[] due = onTime(mine);
                    Integer prevScore = since == null ? null : points(prevByUser.get(m.userId())).sum();
                    return new ContributionDtos.MemberContribution(m.userId(), m.name(), m.userId().equals(userId),
                            counts.taskDone(), counts.taskCreated(), counts.file(), counts.review(),
                            counts.meeting(), counts.code(),
                            points, points.sum(), share(points.sum(), total), prevScore, due[0], due[1]);
                })
                .sorted(Comparator.comparingInt(ContributionDtos.MemberContribution::score).reversed()
                        .thenComparing(ContributionDtos.MemberContribution::name))
                .toList();

        ContributionDtos.PreviousPeriod previous = null;
        if (since != null) {
            // 지금 팀원 것만 (팀을 나간 사람은 이번 기간과 똑같이 빼요)
            List<Scored> prevMembers = members.stream()
                    .flatMap(m -> prevByUser.getOrDefault(m.userId(), List.of()).stream())
                    .toList();
            Parts prevPoints = points(prevMembers);
            previous = new ContributionDtos.PreviousPeriod(prevFrom, from.minusDays(1), prevPoints, prevPoints.sum());
        }
        return new ContributionDtos.Contribution(team, new ContributionDtos.Period(days, from), WEIGHTS, ready,
                previous, rows, weeks(scored, firstWeek, rows));
    }

    public String teamName(Long teamId) {
        return repository.findTeam(teamId).map(ContributionDtos.TeamInfo::name).orElse(null);
    }

    private static String counterpartName(Long id, Map<Long, String> members, Map<Long, String> left) {
        if (id == null) {
            return null;
        }
        String name = members.get(id);
        if (name == null && left.containsKey(id)) {
            name = left.get(id) + " (나간 팀원)";
        }
        return name;
    }

    /** 한 팀원의 항목별 건수·점수와 활동 목록 */
    @Transactional(readOnly = true)
    public ContributionDtos.MemberDetail memberDetail(Long teamId, Long memberId, int days, Long userId) {
        prepare(teamId, days, userId);
        LocalDate from = from(days);
        OffsetDateTime since = startOf(from);

        List<ContributionDtos.Member> members = repository.members(teamId);
        Map<Long, String> names = members.stream()
                .collect(Collectors.toMap(ContributionDtos.Member::userId, ContributionDtos.Member::name, (a, b) -> a));
        if (!names.containsKey(memberId)) {
            throw new BusinessException(ErrorCode.TEAM_MEMBER_NOT_FOUND);
        }
        boolean ready = fileTable.ready();
        List<Scored> inPeriod = within(score(repository.activities(teamId, since, ready)), since).stream()
                .filter(s -> names.containsKey(s.activity().userId()))
                .toList();
        int total = inPeriod.stream().mapToInt(Scored::points).sum();
        List<Scored> mine = inPeriod.stream().filter(s -> s.activity().userId().equals(memberId)).toList();
        Parts points = points(mine);

        List<Scored> shown = mine.reversed().stream().limit(DETAIL_LIMIT).toList();
        // 상대가 팀을 나갔으면 이름을 따로 찾아요 (한 번에)
        Map<Long, String> left = repository.userNames(teamId, shown.stream().map(s -> s.activity().counterpartId())
                .filter(id -> id != null && !names.containsKey(id))
                .distinct().toList());
        List<ContributionDtos.ActivityItem> items = shown.stream()
                .map(s -> {
                    Activity a = s.activity();
                    return new ContributionDtos.ActivityItem(a.kind().name(), a.at(), s.points(), s.note(),
                            a.taskId(), a.taskNumber(), a.taskTitle(), a.fileId(), a.fileName(),
                            counterpartName(a.counterpartId(), names, left), a.refId(), a.refTitle(),
                            a.onTime());
                })
                .toList();
        int[] due = onTime(mine);
        return new ContributionDtos.MemberDetail(memberId, names.get(memberId), memberId.equals(userId),
                new ContributionDtos.Period(days, from), WEIGHTS, ready, counts(mine), points, points.sum(),
                due[0], due[1], share(points.sum(), total), items, mine.size() > DETAIL_LIMIT);
    }

    // ── 점수 규칙 ──────────────────────────────────────────

    /**
     * 활동마다 점수를 매겨요 (시각 순으로 받아요).
     * 업무 생성은 한 사람·한국 날짜마다 하루 제한까지만, 본인 카드 승인은 0점.
     */
    static List<Scored> score(List<Activity> activities) {
        List<Activity> sorted = activities.stream()
                .sorted(Comparator.comparing(Activity::at)
                        .thenComparing(a -> a.taskId() == null ? Long.MAX_VALUE : a.taskId()))
                .toList();
        Map<String, Integer> usedToday = new HashMap<>();
        List<Scored> out = new ArrayList<>(sorted.size());
        for (Activity a : sorted) {
            out.add(switch (a.kind()) {
                case TASK_DONE -> new Scored(a, WEIGHTS.taskDone(), null);
                case FILE -> new Scored(a, WEIGHTS.file(), null);
                case REVIEW -> a.userId().equals(a.counterpartId())
                        ? new Scored(a, 0, NOTE_SELF_REVIEW)
                        : new Scored(a, WEIGHTS.review(), null);
                case MEETING -> new Scored(a, WEIGHTS.meeting(), null);
                case TASK_CREATED -> capped(a, WEIGHTS.taskCreated(), WEIGHTS.taskCreatedDailyCap(), NOTE_DAILY_CAP, usedToday);
                case CODE -> capped(a, WEIGHTS.code(), WEIGHTS.codeDailyCap(), NOTE_CODE_CAP, usedToday);
            });
        }
        return out;
    }

    /** 한 사람·한국 날짜·종류마다 하루 제한(cap)까지만 점수를 줘요 */
    private static Scored capped(Activity a, int weight, int cap, String note, Map<String, Integer> usedToday) {
        String key = a.kind() + ":" + a.userId() + "@" + a.at().atZoneSameInstant(SEOUL).toLocalDate();
        int used = usedToday.getOrDefault(key, 0);
        int pts = Math.max(0, Math.min(weight, cap - used));
        usedToday.put(key, used + pts);
        return new Scored(a, pts, pts == 0 ? note : null);
    }

    /** 업무 완료 중 [기한이 있던 카드 수, 그중 기한 안에 제출한 수]. 점수에는 쓰지 않아요 */
    static int[] onTime(List<Scored> list) {
        int due = 0, kept = 0;
        if (list != null) {
            for (Scored s : list) {
                Boolean onTime = s.activity().onTime();
                if (s.activity().kind() == Kind.TASK_DONE && onTime != null) {
                    due++;
                    if (onTime) {
                        kept++;
                    }
                }
            }
        }
        return new int[] {due, kept};
    }

    static Parts counts(List<Scored> list) {
        return sum(list, s -> 1);
    }

    static Parts points(List<Scored> list) {
        return sum(list, Scored::points);
    }

    private static Parts sum(List<Scored> list, Function<Scored, Integer> value) {
        int[] p = new int[Kind.values().length];
        if (list != null) {
            list.forEach(s -> p[s.activity().kind().ordinal()] += value.apply(s));
        }
        return new Parts(p[Kind.TASK_DONE.ordinal()], p[Kind.TASK_CREATED.ordinal()], p[Kind.FILE.ordinal()],
                p[Kind.REVIEW.ordinal()], p[Kind.MEETING.ordinal()], p[Kind.CODE.ordinal()]);
    }

    // ── 도우미 ──────────────────────────────────────────

    private ContributionDtos.TeamInfo prepare(Long teamId, int days, Long userId) {
        if (days < 0 || days > 3650) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "기간은 0(전체)부터 3650일까지예요");
        }
        teamAccess.requireMember(teamId, userId);
        return repository.findTeam(teamId).orElseThrow(() -> new BusinessException(ErrorCode.TEAM_NOT_FOUND));
    }

    private LocalDate from(int days) {
        return days == 0 ? null : today.get().minusDays(days - 1L);
    }

    private static OffsetDateTime startOf(LocalDate day) {
        return day == null ? null : day.atStartOfDay(SEOUL).toOffsetDateTime();
    }

    private LocalDate thisMonday() {
        return today.get().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private static List<Scored> within(List<Scored> list, OffsetDateTime since) {
        return since == null ? list : list.stream().filter(s -> !s.activity().at().isBefore(since)).toList();
    }

    private static int share(int score, int total) {
        return total == 0 ? 0 : (int) Math.round(score * 100.0 / total);
    }

    /** 최근 8주를 빠짐없이 (활동이 없는 주·팀원은 0) */
    private static List<ContributionDtos.WeekPoint> weeks(List<Scored> scored, LocalDate firstWeek,
                                                          List<ContributionDtos.MemberContribution> members) {
        Map<LocalDate, Map<Long, Integer>> byWeek = new LinkedHashMap<>();
        for (int i = 0; i < WEEKS; i++) {
            Map<Long, Integer> zero = new LinkedHashMap<>();
            members.forEach(m -> zero.put(m.userId(), 0));
            byWeek.put(firstWeek.plusWeeks(i), zero);
        }
        for (Scored s : scored) {
            LocalDate monday = s.activity().at().atZoneSameInstant(SEOUL).toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            Map<Long, Integer> week = byWeek.get(monday);
            if (week != null && week.containsKey(s.activity().userId())) {
                week.merge(s.activity().userId(), s.points(), Integer::sum);
            }
        }
        List<ContributionDtos.WeekPoint> points = new ArrayList<>();
        byWeek.forEach((start, scores) -> points.add(new ContributionDtos.WeekPoint(start, scores)));
        return points;
    }
}
