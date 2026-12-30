package com.orbit.report;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.orbit.report.ReportDtos.CardRef;
import com.orbit.report.ReportDtos.NextTask;

/**
 * 주간 리포트의 신호: 숫자만 보면 놓치기 쉬운 것을 서버가 규칙으로 찾아요.
 * AI 는 여기서 찾은 신호를 설명만 해요 (숫자를 세거나 새 사실을 만들지 않아요). 신호마다 근거 카드가 붙어 있어요.
 * 팀은 리포트를 그 주가 끝난 월요일에 읽어요. 그래서 리포트의 "다음 주" 를 여기서는 "이번 주" 라고 불러요.
 */
final class ReportSignals {

    static final String ASSIGN = "ASSIGN";
    /** AI 에게 보내는 신호 수와, 신호 하나에 붙이는 근거 카드 수 */
    static final int MAX = 12;
    static final int MAX_CARDS = 6;
    /** 검토를 이만큼(일) 넘게 기다리면 신호 */
    static final int REVIEW_WAIT_DAYS = 3;

    /** 신호 하나. action 은 화면에서 바로 처리할 수 있는 일 (ASSIGN = 담당자 정하기·바꾸기), 없으면 null */
    record Signal(String id, String text, List<CardRef> cards, Long meetingId, String meetingTitle, String action) {
    }

    /** 밀린 선행 작업 하나와, 그 뒤에서 기다리는 할 일 */
    record Blocker(CardRef card, LocalDate dueDate, List<CardRef> waiting) {
    }

    /** 검토를 기다리는 카드 */
    record Waiting(CardRef card, LocalDate since) {
    }

    /** 곧 끝나는 마일스톤과 남은 할 일 */
    record Milestone(String title, LocalDate endDate, List<CardRef> open) {
    }

    /** 회의에서 결론이 나지 않은 것 */
    record OpenTopic(long meetingId, String meetingTitle, String topic) {
    }

    record Facts(List<Blocker> blockers, List<Waiting> reviews, List<Milestone> milestones, List<OpenTopic> topics) {
    }

    private ReportSignals() {
    }

    /**
     * @param next    다음 주에 할 일 (넘어온 일 포함)
     * @param members 지금 팀원 수 (혼자면 "한 사람에게 몰림" 은 뜻이 없어요)
     * @param asOf    며칠 지났는지 세는 기준 날짜
     */
    static List<Signal> find(List<NextTask> next, int members, Facts facts, LocalDate asOf) {
        List<Signal> out = new ArrayList<>();
        // 1) 밀린 일이 뒤의 일을 막고 있어요
        for (Blocker b : facts.blockers()) {
            List<CardRef> cards = new ArrayList<>(List.of(b.card()));
            cards.addAll(b.waiting());
            add(out, "'%s' 할 일이 마감을 %d일 넘겼고, 이 일이 끝나야 시작할 수 있는 할 일이 %d개 있음"
                    .formatted(b.card().title(), days(b.dueDate(), asOf), b.waiting().size()), cards, null);
        }
        // 2) 마감이 한 사람에게 몰렸어요: 4개 이상이고, 그중 3개 이상이면서 절반을 넘을 때
        if (members > 1 && next.size() >= 4) {
            Map<Long, List<NextTask>> byAssignee = next.stream().filter(t -> t.assigneeId() != null)
                    .collect(Collectors.groupingBy(NextTask::assigneeId, LinkedHashMap::new, Collectors.toList()));
            byAssignee.values().stream().filter(l -> l.size() >= 3 && l.size() * 2 > next.size())
                    .forEach(l -> add(out, "이번 주까지 끝낼 일 %d개 중 %d개를 %s 님 한 사람이 맡고 있음"
                            .formatted(next.size(), l.size(), l.getFirst().assigneeName()), refs(l), ASSIGN));
        }
        // 3) 다음 주 마감인데 담당자가 없어요
        List<NextTask> unassigned = next.stream().filter(t -> t.assigneeId() == null).toList();
        if (!unassigned.isEmpty()) {
            add(out, "이번 주까지 끝낼 일 중 담당자가 없는 할 일이 %d개 있음".formatted(unassigned.size()), refs(unassigned), ASSIGN);
        }
        // 4) 마일스톤이 곧 끝나는데 할 일이 남았어요
        for (Milestone m : facts.milestones()) {
            add(out, "마일스톤 '%s' 의 끝나는 날이 %s 인데 남은 할 일이 %d개 있음"
                    .formatted(m.title(), m.endDate(), m.open().size()), m.open(), null);
        }
        // 5) 다 해 놓고 검토를 기다려요
        if (!facts.reviews().isEmpty()) {
            long longest = facts.reviews().stream().mapToLong(w -> days(w.since(), asOf)).max().orElse(0);
            add(out, "제출했는데 검토를 %d일 넘게 기다리는 할 일이 %d개 있음 (가장 오래된 것은 %d일)"
                    .formatted(REVIEW_WAIT_DAYS, facts.reviews().size(), longest),
                    facts.reviews().stream().map(Waiting::card).toList(), null);
        }
        // 6) 지난 회의에서 결론이 안 났어요
        for (OpenTopic t : facts.topics()) {
            if (out.size() < MAX) {
                out.add(new Signal(nextId(out), "회의 '%s' 에서 결론이 나지 않은 이야기: %s".formatted(t.meetingTitle(), t.topic()),
                        List.of(), t.meetingId(), t.meetingTitle(), null));
            }
        }
        return List.copyOf(out);
    }

    private static void add(List<Signal> out, String text, List<CardRef> cards, String action) {
        if (out.size() < MAX) {
            out.add(new Signal(nextId(out), text, cards.stream().filter(Objects::nonNull).limit(MAX_CARDS).toList(),
                    null, null, action));
        }
    }

    private static String nextId(List<Signal> out) {
        return "S" + (out.size() + 1);
    }

    private static List<CardRef> refs(List<NextTask> tasks) {
        return tasks.stream().map(t -> new CardRef(t.taskId(), t.number(), t.title())).toList();
    }

    private static long days(LocalDate from, LocalDate to) {
        return Math.max(0, ChronoUnit.DAYS.between(from, to));
    }
}
