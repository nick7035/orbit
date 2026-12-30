package com.orbit.notice;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "팀 공지", description = "팀장·관리자가 쓰는 공지. 팀 대화·할 일 보드 위 띠, 필독 확인")
@RestController
@RequestMapping("/api/teams/{teamId}/notices")
public class NoticeController {

    private final NoticeService notices;

    public NoticeController(NoticeService notices) {
        this.notices = notices;
    }

    @Operation(summary = "공지 목록", description = "고정된 것 먼저, 최근 것 먼저. readByMe: 내가 확인했는지, readCount/memberCount: 확인한 팀원 수")
    @GetMapping
    public ApiResponse<NoticeDtos.NoticeList> list(@PathVariable long teamId, @LoginUser long userId) {
        return ApiResponse.ok(notices.list(teamId, userId));
    }

    @Operation(summary = "공지 쓰기", description = "팀장·관리자만. 팀원 모두에게 알림이 가요. 채팅 메시지에서 올리면 sourceMessageId")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Map<String, Long>> create(@PathVariable long teamId, @Valid @RequestBody NoticeDtos.NoticeRequest req,
                                                 @LoginUser long userId) {
        return ApiResponse.ok(Map.of("id", notices.create(teamId, userId, req)));
    }

    @Operation(summary = "공지 고치기", description = "팀장·관리자만. 제목·내용·필독·고정. baseUpdatedAt 이 지금 것과 다르면 409 NOTICE_CHANGED")
    @PatchMapping("/{noticeId}")
    public ApiResponse<Void> update(@PathVariable long teamId, @PathVariable long noticeId,
                                    @Valid @RequestBody NoticeDtos.NoticeRequest req, @LoginUser long userId) {
        notices.update(teamId, noticeId, userId, req);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "띠에 고정하기 · 풀기", description = "팀장·관리자만. 제목과 내용은 그대로예요")
    @PutMapping("/{noticeId}/pin")
    public ApiResponse<Void> pin(@PathVariable long teamId, @PathVariable long noticeId,
                                 @RequestBody NoticeDtos.PinRequest req, @LoginUser long userId) {
        notices.pin(teamId, noticeId, userId, req.pinned());
        return ApiResponse.ok(null);
    }

    @Operation(summary = "공지 지우기", description = "팀장·관리자만. 확인 기록도 같이 지워져요")
    @DeleteMapping("/{noticeId}")
    public ApiResponse<Void> delete(@PathVariable long teamId, @PathVariable long noticeId, @LoginUser long userId) {
        notices.delete(teamId, noticeId, userId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "확인했어요", description = "팀원 누구나. 여러 번 눌러도 처음 시각 그대로")
    @PutMapping("/{noticeId}/read")
    public ApiResponse<Void> read(@PathVariable long teamId, @PathVariable long noticeId, @LoginUser long userId) {
        notices.markRead(teamId, noticeId, userId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "확인 현황", description = "팀장·관리자만. 확인한 팀원(시각 순)과 아직 안 한 팀원")
    @GetMapping("/{noticeId}/reads")
    public ApiResponse<NoticeDtos.NoticeReads> reads(@PathVariable long teamId, @PathVariable long noticeId,
                                                     @LoginUser long userId) {
        return ApiResponse.ok(notices.reads(teamId, noticeId, userId));
    }
}
