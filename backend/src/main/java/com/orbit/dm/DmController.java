package com.orbit.dm;

import java.nio.charset.StandardCharsets;
import java.util.List;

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
import com.orbit.dm.DmDtos.Conversation;
import com.orbit.dm.DmDtos.MessageView;
import com.orbit.dm.DmDtos.Peer;
import com.orbit.dm.DmDtos.ReadForm;
import com.orbit.dm.DmDtos.SendForm;
import com.orbit.dm.DmDtos.ThreadView;
import com.orbit.dm.DmDtos.Unread;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 1:1 대화 API. 새 메시지·읽음은 웹소켓 {@code /user/queue/dm} 으로도 와요 ({type: MESSAGE|READ|HIDDEN, ...}).
 */
@Tag(name = "1:1 대화", description = "같은 프로젝트 사람과 둘만의 대화 (프로젝트마다 두 사람에 하나). 대화 주소는 모두 ?teamId= 를 받아요")
@RestController
@RequestMapping("/api/dm")
public class DmController {

    private final DmService service;

    public DmController(DmService service) {
        this.service = service;
    }

    @Operation(summary = "안 읽은 메시지 수",
            description = "{ready, count, others}. count 는 teamId 프로젝트의 수, others 는 다른 프로젝트별 수. "
                    + "DB 에 표가 아직 없으면 ready=false")
    @GetMapping("/unread")
    public ApiResponse<Unread> unread(@RequestParam(required = false) Long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.unread(userId, teamId));
    }

    @Operation(summary = "이 프로젝트의 내 대화 목록", description = "최근 대화 순 최대 200개. 숨긴 대화는 새 메시지가 올 때까지 빠져요")
    @GetMapping("/threads")
    public ApiResponse<List<ThreadView>> threads(@RequestParam long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.threads(userId, teamId));
    }

    @Operation(summary = "대화할 수 있는 사람", description = "이 프로젝트의 팀원 (나 제외, 이름순)")
    @GetMapping("/people")
    public ApiResponse<List<Peer>> people(@RequestParam long teamId, @LoginUser Long userId) {
        return ApiResponse.ok(service.people(userId, teamId));
    }

    @Operation(summary = "대화 정보", description = "상대, 접속 상태(이 프로젝트 팀원이 아니면 null), 보낼 수 있는지(canSend), 상대가 읽은 곳(peerReadId), 안 읽은 수")
    @GetMapping("/with/{peerId}")
    public ApiResponse<Conversation> conversation(@PathVariable long peerId, @RequestParam long teamId,
                                                  @LoginUser Long userId) {
        return ApiResponse.ok(service.conversation(userId, teamId, peerId));
    }

    @Operation(summary = "메시지 목록", description = "오래된 것 → 새것. before(메시지 id) 로 더 앞의 것, size 최대 100")
    @GetMapping("/with/{peerId}/messages")
    public ApiResponse<List<MessageView>> messages(@PathVariable long peerId, @RequestParam long teamId,
                                                   @RequestParam(required = false) Long before,
                                                   @RequestParam(defaultValue = "50") int size,
                                                   @LoginUser Long userId) {
        return ApiResponse.ok(service.messages(userId, teamId, peerId, before, size));
    }

    @Operation(summary = "메시지 보내기", description = "1~2000자. 한 사람이 1분에 60개까지 (파일 포함)")
    @PostMapping("/with/{peerId}/messages")
    public ApiResponse<MessageView> send(@PathVariable long peerId, @RequestParam long teamId,
                                         @RequestBody SendForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.send(userId, teamId, peerId, form.body(), form.clientKey()));
    }

    @Operation(summary = "사진·파일 보내기",
            description = "multipart: file. 사진(PNG·JPG·GIF·WEBP 10MB)은 바로 보이고, 그 밖은 50MB 까지 내려받기로 보내요")
    @PostMapping(path = "/with/{peerId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MessageView> sendFile(@PathVariable long peerId, @RequestParam long teamId,
                                             @RequestPart("file") MultipartFile file,
                                             @RequestParam(required = false) String clientKey, @LoginUser Long userId) {
        return ApiResponse.ok(service.sendFile(userId, teamId, peerId, file, clientKey));
    }

    @Operation(summary = "읽음 표시", description = "messageId 까지 읽음. 뒤로 돌아가지 않아요")
    @PostMapping("/with/{peerId}/read")
    public ApiResponse<Void> read(@PathVariable long peerId, @RequestParam long teamId, @RequestBody ReadForm form,
                                  @LoginUser Long userId) {
        service.read(userId, teamId, peerId, form.messageId());
        return ApiResponse.ok();
    }

    @Operation(summary = "목록에서 숨기기", description = "내 목록에서만 숨기고 읽음 처리해요. 새 메시지가 오면 다시 보여요")
    @PostMapping("/with/{peerId}/hide")
    public ApiResponse<Void> hide(@PathVariable long peerId, @RequestParam long teamId, @LoginUser Long userId) {
        service.hide(userId, teamId, peerId);
        return ApiResponse.ok();
    }

    @Operation(summary = "사진 보기·파일 받기",
            description = "메시지가 준 서명 주소(6시간)로 열어요. 로그인 없이 열리고, 열 때 대화 당사자이고 지금도 팀원인지 다시 봐요")
    @GetMapping("/files/{messageId}")
    public ResponseEntity<Resource> file(@PathVariable long messageId, @RequestParam String token) {
        DmService.FileContent c = service.fileContent(messageId, token);
        // 사진만 화면에서 바로 보여요. 그 밖의 파일은 HTML·SVG 가 사이트 안에서 실행되지 않게 항상 내려받기
        ContentDisposition disposition = (c.image() ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(c.name(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(c.image() ? MediaType.parseMediaType(c.mime()) : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600")
                .body(c.resource());
    }
}
