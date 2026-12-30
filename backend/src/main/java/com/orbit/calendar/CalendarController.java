package com.orbit.calendar;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 팀 캘린더 일정. 만들기·고치기·지우기는 화면이 보고 있는 기간(from~to)의 목록을 다시 돌려줘요.
 */
@Tag(name = "팀 캘린더", description = "일정(여행·모임·회의 등 시간이 있는 일정) 보기·만들기·고치기·지우기 (팀원만)")
@RestController
@RequestMapping("/api/teams/{teamId}/calendar")
public class CalendarController {

    private final CalendarService service;

    public CalendarController(CalendarService service) {
        this.service = service;
    }

    @Operation(summary = "기간 안의 일정", description = "from~to (YYYY-MM-DD, 서울 날짜, 둘 다 포함) 에 걸친 일정과 예약 회의. 최대 100일")
    @GetMapping
    public ApiResponse<List<CalendarDtos.Item>> items(@PathVariable Long teamId, @LoginUser Long userId,
                                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(service.items(teamId, userId, from, to));
    }

    @Operation(summary = "일정 만들기", description = "팀원 누구나. 돌려주는 값은 from~to 의 일정 목록")
    @PostMapping("/events")
    public ApiResponse<List<CalendarDtos.Item>> create(@PathVariable Long teamId, @LoginUser Long userId,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                       @Valid @RequestBody CalendarDtos.EventRequest req) {
        return ApiResponse.ok(service.create(teamId, userId, req, from, to));
    }

    @Operation(summary = "일정 고치기", description = "만든 사람 · 팀장 · 관리자")
    @PatchMapping("/events/{eventId}")
    public ApiResponse<List<CalendarDtos.Item>> update(@PathVariable Long teamId, @PathVariable Long eventId,
                                                       @LoginUser Long userId,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                       @Valid @RequestBody CalendarDtos.EventRequest req) {
        return ApiResponse.ok(service.update(teamId, userId, eventId, req, from, to));
    }

    @Operation(summary = "일정 지우기", description = "만든 사람 · 팀장 · 관리자")
    @DeleteMapping("/events/{eventId}")
    public ApiResponse<List<CalendarDtos.Item>> delete(@PathVariable Long teamId, @PathVariable Long eventId,
                                                       @LoginUser Long userId,
                                                       @RequestParam(required = false) String version,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(service.delete(teamId, userId, eventId, version, from, to));
    }
}
