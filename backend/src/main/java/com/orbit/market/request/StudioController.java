package com.orbit.market.request;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.message.MessageDtos.QuoteForm;
import com.orbit.market.message.MessageDtos.QuoteView;
import com.orbit.market.request.StudioDtos.InboxItem;
import com.orbit.market.request.StudioDtos.QuestionForm;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 외주 스튜디오 의뢰함 API (마켓 B) */
@Tag(name = "외주 스튜디오", description = "내 프로필로 들어온 의뢰 모아 보기 · 질문 · 거절 · 견적")
@RestController
@RequestMapping("/api/market/studio")
public class StudioController {

    private final StudioService service;

    public StudioController(StudioService service) {
        this.service = service;
    }

    @Operation(summary = "내 마켓 프로필", description = "내가 활동할 수 있는 프로필 (개인 + 내가 속한 팀)")
    @GetMapping("/profiles")
    public ApiResponse<List<ProfileBrief>> profiles(@LoginUser Long userId) {
        return ApiResponse.ok(service.myProfiles(userId));
    }

    @Operation(summary = "의뢰함 목록", description = "아직 결정 전인 의뢰. 외주가 된 의뢰는 빠져요 (내 외주 목록에 있어요). status 를 비우면 보관한 것(ARCHIVED)도 빼요")
    @GetMapping("/inbox")
    public ApiResponse<List<InboxItem>> list(@RequestParam long profileId,
                                             @RequestParam(required = false) String category,
                                             @RequestParam(required = false) String status,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, profileId, category, status));
    }

    @Operation(summary = "의뢰함 상세")
    @GetMapping("/inbox/{itemId}")
    public ApiResponse<InboxItem> get(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.get(itemId, userId));
    }

    @Operation(summary = "의뢰함 항목 열어 봄", description = "메뉴의 의뢰함 숫자(안 열어 본 새 의뢰)에서 빠져요")
    @PostMapping("/inbox/{itemId}/seen")
    public ApiResponse<Void> seen(@PathVariable long itemId, @LoginUser Long userId) {
        service.markSeen(itemId, userId);
        return ApiResponse.ok(null);
    }

    public record ImportForm(Long profileId, String url) {
    }

    @Operation(summary = "Orbit 의뢰 주소로 의뢰함에 가져오기", description = "…/market/requests/{id} 주소나 번호. 볼 수 있는 의뢰만, 내가 올린 의뢰는 안 돼요")
    @PostMapping("/inbox/import")
    public ApiResponse<InboxItem> importRequest(@RequestBody ImportForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.importRequest(userId, form.profileId(), form.url()));
    }

    @Operation(summary = "질문 보내기", description = "마켓 의뢰면 의뢰인 대화방으로 보내요")
    @PostMapping("/inbox/{itemId}/question")
    public ApiResponse<InboxItem> question(@PathVariable long itemId, @Valid @RequestBody QuestionForm form,
                                           @LoginUser Long userId) {
        return ApiResponse.ok(service.question(itemId, userId, form.body()));
    }

    @Operation(summary = "거절")
    @PostMapping("/inbox/{itemId}/decline")
    public ApiResponse<InboxItem> decline(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.decline(itemId, userId));
    }

    @Operation(summary = "보관 (목록에서 숨기기)")
    @PostMapping("/inbox/{itemId}/archive")
    public ApiResponse<InboxItem> archive(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(service.archive(itemId, userId));
    }

    public record ThreadRef(long threadId) {
    }

    @Operation(summary = "의뢰인 대화방 열기", description = "마켓 의뢰의 의뢰인 대화방 번호 (없으면 만들어요). 견적은 이 대화방에서 보내요")
    @PostMapping("/inbox/{itemId}/thread")
    public ApiResponse<ThreadRef> thread(@PathVariable long itemId, @LoginUser Long userId) {
        return ApiResponse.ok(new ThreadRef(service.openThread(itemId, userId)));
    }

    @Operation(summary = "견적 보내기", description = "의뢰인에게 보내요")
    @PostMapping("/inbox/{itemId}/quote")
    public ApiResponse<QuoteView> quote(@PathVariable long itemId, @Valid @RequestBody QuoteForm form,
                                        @LoginUser Long userId) {
        return ApiResponse.ok(service.quote(itemId, userId, form));
    }
}
