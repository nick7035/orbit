package com.orbit.assistant;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * AI 가 준 제안을 그대로 믿지 않고 다시 검사해요 (종류·날짜·길이). 규칙에 안 맞는 제안은 그것만 버리고, 답(reply)은 살려요.
 * 순수 계산이라 서버 없이 시험할 수 있어요.
 */
final class AssistantSanitizer {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final String CREATE_EVENT = "CREATE_EVENT";
    static final String CREATE_MEETING = "CREATE_MEETING";
    static final String DELETE_EVENT = "DELETE_EVENT";
    static final String CANCEL_MEETING = "CANCEL_MEETING";

    static final int MAX_ACTIONS = 3;
    static final int REPLY_MAX = 1500;
    static final int EVENT_TITLE_MAX = 200;
    static final int MEETING_TITLE_MAX = 100; // 회의 채팅방 이름(varchar 100)으로도 써요
    static final int LOCATION_MAX = 200;
    static final int DESCRIPTION_MAX = 2000;
    /** CalendarService.MAX_LENGTH 와 같아요 */
    static final Duration MAX_LENGTH = Duration.ofDays(60);
    static final String PAST = "지난 시각이에요";

    private AssistantSanitizer() {
    }

    /** 이번 요청에서 AI 에게 보여 준 항목 중 질문자가 지울 수 있는 것 (id → DB 행). 지우기 제안은 여기 있는 것만 통과해요 */
    record Targets(Map<Long, AssistantRepository.EventRow> events, Map<Long, AssistantRepository.EventRow> meetings) {
        static final Targets NONE = new Targets(Map.of(), Map.of());
    }

    static AssistantDtos.ChatResponse sanitize(AssistantDtos.AiResult result, ZonedDateTime now, boolean canEvent, boolean canMeeting) {
        return sanitize(result, now, canEvent, canMeeting, Targets.NONE);
    }

    static AssistantDtos.ChatResponse sanitize(AssistantDtos.AiResult result, ZonedDateTime now, boolean canEvent, boolean canMeeting,
                                               Targets targets) {
        List<AssistantDtos.Action> actions = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<AssistantDtos.AiAction> drafts = result == null || result.actions() == null ? List.of() : result.actions();
        for (AssistantDtos.AiAction draft : drafts) {
            if (actions.size() >= MAX_ACTIONS) {
                break;
            }
            AssistantDtos.Action action = draft != null && (DELETE_EVENT.equals(draft.kind()) || CANCEL_MEETING.equals(draft.kind()))
                    ? removal(draft, now, canEvent, canMeeting, targets)
                    : one(draft, now, canEvent, canMeeting);
            if (action == null) {
                continue;
            }
            String key = action.targetId() != null
                    ? action.kind() + "|" + action.targetId()
                    : action.kind() + "|" + action.title() + "|" + action.startsAt() + "|" + action.endsAt() + "|" + action.allDay();
            if (seen.add(key)) {
                actions.add(action);
            }
        }
        String reply = clean(result == null ? null : result.reply(), REPLY_MAX, true);
        if (reply == null) {
            reply = defaultReply(actions);
        }
        boolean needInfo = result != null && Boolean.TRUE.equals(result.needInfo()) && actions.isEmpty();
        return new AssistantDtos.ChatResponse(reply, List.copyOf(actions), needInfo);
    }

    /** AI 가 reply 를 비워 보냈을 때 제안 종류에 맞는 기본 문구 */
    private static String defaultReply(List<AssistantDtos.Action> actions) {
        if (actions.isEmpty()) {
            return "잘 알아듣지 못했어요. 다시 한번 말해 주세요.";
        }
        boolean removing = actions.stream().anyMatch(a -> DELETE_EVENT.equals(a.kind()) || CANCEL_MEETING.equals(a.kind()));
        boolean creating = actions.stream().anyMatch(a -> CREATE_EVENT.equals(a.kind()) || CREATE_MEETING.equals(a.kind()));
        if (removing && creating) {
            return "아래 내용을 확인해 주세요.";
        }
        return removing ? "아래 내용을 지울까요?" : "이렇게 만들까요?";
    }

    /**
     * 지우기·취소 제안: AI 가 말한 번호가 이번 요청 맥락에서 질문자가 지울 수 있다고 알려 준 항목일 때만 통과해요.
     * 카드에 보일 제목·시각·종일은 AI 값이 아니라 DB 값으로 채워요.
     */
    private static AssistantDtos.Action removal(AssistantDtos.AiAction d, ZonedDateTime now, boolean canEvent, boolean canMeeting,
                                                Targets targets) {
        boolean meeting = CANCEL_MEETING.equals(d.kind());
        if (d.targetId() == null || (meeting ? !canMeeting : !canEvent)) {
            return null;
        }
        AssistantRepository.EventRow row = (meeting ? targets.meetings() : targets.events()).get(d.targetId());
        if (row == null) {
            return null; // 맥락에 없거나 질문자가 지울 수 없는 항목
        }
        OffsetDateTime endsAt = meeting ? null : row.endsAt();
        String title = clean(row.title(), meeting ? MEETING_TITLE_MAX : EVENT_TITLE_MAX);
        return new AssistantDtos.Action(UUID.randomUUID().toString(), d.kind(), title == null ? (meeting ? "회의" : "(제목 없음)") : title,
                row.startsAt(), endsAt, !meeting && row.allDay(), meeting ? null : clean(row.location(), LOCATION_MAX), null, null, row.id(), row.version());
    }

    private static AssistantDtos.Action one(AssistantDtos.AiAction d, ZonedDateTime now, boolean canEvent, boolean canMeeting) {
        if (d == null || d.kind() == null) {
            return null;
        }
        boolean meeting = CREATE_MEETING.equals(d.kind());
        if (!meeting && !CREATE_EVENT.equals(d.kind())) {
            return null; // 모르는 종류는 버려요
        }
        if (meeting ? !canMeeting : !canEvent) {
            return null; // 팀에서 그 메뉴를 껐거나(여행 팀 포함) 쓸 수 없어요
        }
        String title = clean(d.title(), meeting ? MEETING_TITLE_MAX : EVENT_TITLE_MAX);
        if (title == null) {
            if (!meeting) {
                return null;
            }
            title = "회의";
        }
        LocalDate today = now.toLocalDate();
        LocalDate minDay = today.minusYears(1);
        LocalDate maxDay = today.plusYears(2);

        boolean allDay = !meeting && Boolean.TRUE.equals(d.allDay());
        OffsetDateTime startsAt;
        OffsetDateTime endsAt;
        try {
            if (meeting) {
                LocalDateTime start = dateTime(d.start());
                if (start == null || !inRange(start.toLocalDate(), minDay, maxDay)) {
                    return null; // 시각이 없는 회의는 만들지 않아요 (scheduledAt 이 비면 "지금 시작" 회의가 돼요)
                }
                startsAt = start.atZone(SEOUL).toOffsetDateTime();
                endsAt = null;
                allDay = false;
            } else if (allDay || dateTime(d.start()) == null) {
                // 종일: 날짜만 봐요 (시각이 붙어 와도 버려요). 시각이 아예 없는 일정도 종일이에요
                LocalDate start = date(d.start());
                LocalDate end = d.end() == null || d.end().isBlank() ? start : date(d.end());
                if (start == null || end == null || end.isBefore(start)
                        || !inRange(start, minDay, maxDay) || !inRange(end, minDay, maxDay)) {
                    return null;
                }
                allDay = true;
                startsAt = start.atStartOfDay(SEOUL).toOffsetDateTime();
                endsAt = end.atTime(LocalTime.of(23, 59)).atZone(SEOUL).toOffsetDateTime();
            } else {
                LocalDateTime start = dateTime(d.start());
                LocalDateTime end = d.end() == null || d.end().isBlank() ? start.plusHours(1) : dateTime(d.end());
                if (end == null || end.isBefore(start)
                        || !inRange(start.toLocalDate(), minDay, maxDay) || !inRange(end.toLocalDate(), minDay, maxDay)) {
                    return null;
                }
                startsAt = start.atZone(SEOUL).toOffsetDateTime();
                endsAt = end.atZone(SEOUL).toOffsetDateTime();
            }
        } catch (DateTimeParseException e) {
            return null; // 2026-02-30, T24:00 같은 없는 날짜·시각
        }
        if (endsAt != null && Duration.between(startsAt, endsAt).compareTo(MAX_LENGTH) > 0) {
            return null;
        }
        OffsetDateTime last = endsAt != null ? endsAt : startsAt;
        String warning = last.isBefore(now.toOffsetDateTime()) ? PAST : null;
        return new AssistantDtos.Action(UUID.randomUUID().toString(), d.kind(), title, startsAt, endsAt, allDay,
                meeting ? null : clean(d.location(), LOCATION_MAX),
                meeting ? null : clean(d.description(), DESCRIPTION_MAX, true),
                warning, null, null);
    }

    private static boolean inRange(LocalDate day, LocalDate min, LocalDate max) {
        return !day.isBefore(min) && !day.isAfter(max);
    }

    /** "2026-12-03" (뒤에 시각이 붙어도 날짜만). 비었으면 null, 잘못되면 예외 */
    private static LocalDate date(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.strip();
        return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
    }

    /** "2026-12-03T09:00" (초가 붙어도 돼요). 시각이 없으면 null, 잘못되면 예외 */
    private static LocalDateTime dateTime(String text) {
        if (text == null || text.isBlank() || text.strip().length() <= 10) {
            return null;
        }
        String t = text.strip().replace(' ', 'T');
        if (t.length() > 16 && t.charAt(16) != ':') {
            t = t.substring(0, 16); // 시간대 표시(Z, +09:00)는 서울 시각으로 보고 떼요
        } else if (t.length() > 19) {
            t = t.substring(0, 19);
        }
        return LocalDateTime.parse(t);
    }

    /** 한 줄 글(제목·장소): 줄바꿈도 공백으로 */
    static String clean(String text, int max) {
        return clean(text, max, false);
    }

    /** 앞뒤 공백·제어문자를 정리하고 길이(String.length 기준, 서로게이트 반쪽은 자르지 않아요)를 자르고, 비면 null. multiline 이면 줄바꿈을 살려요 */
    static String clean(String text, int max, boolean multiline) {
        if (text == null) {
            return null;
        }
        String t = multiline ? text.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ") : text.replaceAll("[\\p{Cntrl}\\s]+", " ");
        t = t.strip();
        if (t.isEmpty()) {
            return null;
        }
        if (t.length() > max) {
            int end = max;
            if (Character.isHighSurrogate(t.charAt(end - 1))) {
                end--;
            }
            t = t.substring(0, end).strip();
        }
        return t.isEmpty() ? null : t;
    }
}
