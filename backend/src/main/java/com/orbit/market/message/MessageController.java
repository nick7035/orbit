package com.orbit.market.message;

import java.util.List;
import java.util.Map;

import java.nio.charset.StandardCharsets;

import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.contract.ContractDtos.ContractStarted;
import com.orbit.market.message.MessageDtos.MessageView;
import com.orbit.market.message.MessageDtos.OpenThreadForm;
import com.orbit.market.message.MessageDtos.QuoteForm;
import com.orbit.market.message.MessageDtos.QuoteView;
import com.orbit.market.message.MessageDtos.SendForm;
import com.orbit.market.message.MessageDtos.ThreadDetail;
import com.orbit.market.message.MessageDtos.ThreadSummary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 마켓 메시지 · 맞춤 견적 API (마켓 B).
 * 새 메시지는 웹소켓 {@code /user/queue/market} 으로도 와요 ({type: MESSAGE|READ, threadId, message}).
 */
@Tag(name = "마켓 메시지", description = "의뢰인 ↔ 작업자 대화방 · 맞춤 견적")
@RestController
@RequestMapping("/api/market")
public class MessageController {

    private final MessageService service;

    public MessageController(MessageService service) {
        this.service = service;
    }

    @Operation(summary = "대화방 열기", description = "의뢰 질문(requestId+profileId) / 서비스 문의(serviceId) / 프로필 문의(profileId). 있으면 그 방")
    @PostMapping("/threads")
    public ApiResponse<ThreadSummary> open(@Valid @RequestBody OpenThreadForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.open(userId, form));
    }

    @Operation(summary = "내 대화방 목록", description = "최근 대화 순, 안 읽은 개수 포함")
    @GetMapping("/threads")
    public ApiResponse<List<ThreadSummary>> list(@RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "100") int size,
                                                 @LoginUser Long userId) {
        return ApiResponse.ok(service.list(userId, page, size));
    }

    @Operation(summary = "안 읽은 메시지 수", description = "내 대화방 전체에서 상대가 보낸 안 읽은 메시지 (마켓 메뉴 숫자)")
    @GetMapping("/threads/unread-count")
    public ApiResponse<Map<String, Integer>> unread(@LoginUser Long userId) {
        return ApiResponse.ok(Map.of("count", service.unreadTotal(userId)));
    }

    @Operation(summary = "대화방 정보 + 견적 목록")
    @GetMapping("/threads/{threadId}")
    public ApiResponse<ThreadDetail> detail(@PathVariable long threadId, @LoginUser Long userId) {
        return ApiResponse.ok(service.detail(threadId, userId));
    }

    @Operation(summary = "메시지 목록", description = "오래된 것 → 새것. before(메시지 id) 로 더 앞의 것")
    @GetMapping("/threads/{threadId}/messages")
    public ApiResponse<List<MessageView>> messages(@PathVariable long threadId,
                                                   @RequestParam(required = false) Long before,
                                                   @RequestParam(defaultValue = "50") int size,
                                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.messages(threadId, userId, before, size));
    }

    @Operation(summary = "메시지 보내기")
    @PostMapping("/threads/{threadId}/messages")
    public ApiResponse<MessageView> send(@PathVariable long threadId, @Valid @RequestBody SendForm form,
                                         @LoginUser Long userId) {
        return ApiResponse.ok(service.send(threadId, userId, form.body()));
    }

    @Operation(summary = "사진·영상 보내기",
            description = "multipart: file(사진 PNG·JPG·GIF·WEBP 10MB / 영상 MP4·WEBM·MOV 50MB) + body(같이 보낼 글, 없어도 돼요)")
    @PostMapping(path = "/threads/{threadId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MessageView> sendFile(@PathVariable long threadId, @RequestPart("file") MultipartFile file,
                                             @RequestParam(required = false) String body, @LoginUser Long userId) {
        return ApiResponse.ok(service.sendFile(threadId, userId, file, body));
    }

    @Operation(summary = "대화방 사진·영상 열기", description = "메시지 목록이 준 서명 주소(6시간, 열 때 참여자인지 다시 봐요. 실시간으로 받은 주소는 10분)로 열어요. 로그인 없이 &lt;img&gt;·&lt;video&gt; 에서 열려요")
    @GetMapping("/message-files/{messageId}")
    public ResponseEntity<Resource> file(@PathVariable long messageId, @RequestParam String token) {
        MessageService.FileContent c = service.fileContent(messageId, token);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.mime()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(c.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(c.resource());
    }

    @Operation(summary = "읽음 표시", description = "상대가 보낸 메시지를 모두 읽음으로")
    @PostMapping("/threads/{threadId}/read")
    public ApiResponse<Map<String, Integer>> read(@PathVariable long threadId, @LoginUser Long userId) {
        return ApiResponse.ok(Map.of("updated", service.markRead(threadId, userId)));
    }

    @Operation(summary = "대화방 삭제", description = "내 목록에서만 숨겨요. 상대에게는 그대로 보이고, 새 메시지가 오면 다시 보여요")
    @PostMapping("/threads/{threadId}/hide")
    public ApiResponse<Void> hide(@PathVariable long threadId, @LoginUser Long userId) {
        service.hide(threadId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "견적 보내기", description = "작업자 쪽만")
    @PostMapping("/threads/{threadId}/quotes")
    public ApiResponse<QuoteView> sendQuote(@PathVariable long threadId, @Valid @RequestBody QuoteForm form,
                                            @LoginUser Long userId) {
        return ApiResponse.ok(service.sendQuote(threadId, userId, form));
    }

    @Operation(summary = "견적 수락", description = "의뢰인만. 계약(계약금 대기)을 만들고 orderId 를 돌려줘요 (화면은 /market/pay/{orderId})")
    @PostMapping("/quotes/{quoteId}/accept")
    public ApiResponse<ContractStarted> accept(@PathVariable long quoteId, @LoginUser Long userId) {
        return ApiResponse.ok(service.acceptQuote(quoteId, userId));
    }

    @Operation(summary = "견적 거절", description = "의뢰인만")
    @PostMapping("/quotes/{quoteId}/decline")
    public ApiResponse<QuoteView> decline(@PathVariable long quoteId, @LoginUser Long userId) {
        return ApiResponse.ok(service.declineQuote(quoteId, userId));
    }
}
