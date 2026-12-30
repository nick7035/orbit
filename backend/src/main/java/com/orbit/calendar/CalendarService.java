package com.orbit.calendar;

import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;

/**
 * 팀 캘린더 일정.
 *  - 팀원 누구나 보고 만들 수 있어요 (여행·모임처럼 시간표가 있는 일정)
 *  - 고치기·지우기는 만든 사람, 팀장, 관리자
 *  - 할 일 마감은 여기 없어요. 화면이 보드(/board) 의 마감일로 같이 그려요
 */
@Service
public class CalendarService {

    /** 한 번에 불러올 수 있는 날 수 (달력 6주 + 여유) */
    static final int MAX_RANGE_DAYS = 100;
    /** 일정 하나의 최대 길이 (긴 여행도 넉넉히) */
    static final Duration MAX_LENGTH = Duration.ofDays(60);

    private final CalendarRepository repository;
    private final TeamAccess access;

    public CalendarService(CalendarRepository repository, TeamAccess access) {
        this.repository = repository;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public List<CalendarDtos.Item> items(Long teamId, Long userId, LocalDate from, LocalDate to) {
        TeamMember me = access.requireMember(teamId, userId);
        if (from == null || to == null || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new BusinessException(ErrorCode.CALENDAR_BAD_RANGE);
        }
        return repository.findBetween(teamId, from, to).stream()
                .map(it -> new CalendarDtos.Item(it.source(), it.id(), it.type(), it.title(), it.startsAt(), it.endsAt(),
                        it.allDay(), it.location(), it.description(), it.createdBy(), it.createdByName(),
                        "EVENT".equals(it.source()) && canEdit(me, userId, it.createdBy()), it.version()))
                .toList();
    }

    @Transactional
    public List<CalendarDtos.Item> create(Long teamId, Long userId, CalendarDtos.EventRequest req, LocalDate from, LocalDate to) {
        access.requireMember(teamId, userId);
        checkTimes(req);
        repository.insert(teamId, userId, req, typeOf(req));
        return items(teamId, userId, from, to);
    }

    @Transactional
    public List<CalendarDtos.Item> update(Long teamId, Long userId, Long eventId, CalendarDtos.EventRequest req,
                                          LocalDate from, LocalDate to) {
        requireEditable(teamId, userId, eventId, req.version());
        checkTimes(req);
        repository.update(teamId, eventId, req, typeOf(req));
        return items(teamId, userId, from, to);
    }

    @Transactional
    public List<CalendarDtos.Item> delete(Long teamId, Long userId, Long eventId, String version, LocalDate from,
                                          LocalDate to) {
        requireEditable(teamId, userId, eventId, version);
        repository.delete(teamId, eventId);
        return items(teamId, userId, from, to);
    }

    /** 일정을 잠그고 권한과, 보고 있던 내용(version)이 지금과 같은지 확인해요. version 이 없으면(예전 화면) 안 봐요 */
    private void requireEditable(Long teamId, Long userId, Long eventId, String version) {
        TeamMember me = access.requireMember(teamId, userId);
        CalendarRepository.EventOwner owner = repository.findOwner(teamId, eventId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CALENDAR_EVENT_NOT_FOUND));
        if (!canEdit(me, userId, owner.createdBy())) {
            throw new BusinessException(ErrorCode.CALENDAR_EVENT_FORBIDDEN);
        }
        if (version != null && !version.equals(owner.version())) {
            throw new BusinessException(ErrorCode.CALENDAR_EVENT_CHANGED);
        }
    }

    private static boolean canEdit(TeamMember me, Long userId, Long createdBy) {
        return me.canManage() || Objects.equals(userId, createdBy);
    }

    private static void checkTimes(CalendarDtos.EventRequest req) {
        if (req.endsAt().isBefore(req.startsAt())
                || Duration.between(req.startsAt(), req.endsAt()).compareTo(MAX_LENGTH) > 0) {
            throw new BusinessException(ErrorCode.CALENDAR_BAD_TIME);
        }
    }

    private static String typeOf(CalendarDtos.EventRequest req) {
        return req.type() == null ? "ETC" : req.type();
    }
}
