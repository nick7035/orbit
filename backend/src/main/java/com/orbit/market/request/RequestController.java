package com.orbit.market.request;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.contract.ContractDtos.ContractStarted;
import com.orbit.market.request.RequestDtos.ApplicationForm;
import com.orbit.market.request.RequestDtos.ApplicationView;
import com.orbit.market.request.RequestDtos.AttachmentView;
import com.orbit.market.request.RequestDtos.InviteCandidate;
import com.orbit.market.request.RequestDtos.MyApplication;
import com.orbit.market.request.RequestDtos.RequestDetail;
import com.orbit.market.request.RequestDtos.RequestForm;
import com.orbit.market.request.RequestDtos.RequestSummary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/** 공개 의뢰 · 지원 API (마켓 B) */
@Tag(name = "마켓 의뢰", description = "의뢰 올리기 · 공개 의뢰 · 지원 · 지원 팀 비교 · 이 팀으로 결정")
@RestController
@RequestMapping("/api/market")
public class RequestController {

    private final RequestService service;

    public RequestController(RequestService service) {
        this.service = service;
    }

    // ── 의뢰 ─────────────────────────────────────────────

    @Operation(summary = "의뢰 올리기")
    @PostMapping("/requests")
    public ApiResponse<RequestDetail> create(@Valid @RequestBody RequestForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.create(userId, form));
    }

    @Operation(summary = "공개 의뢰 목록", description = "모집 중(OPEN)만. 로그인하지 않아도 볼 수 있어요 (의뢰인 이름은 빼요). category 분야, q 제목·설명 검색, sort = latest(기본)·due(마감 임박)·budget(예산 높은 순). "
            + "거르기: budget = LT50·B50_200·B200_500·GT500·QUOTE, due = WEEK·MONTH, scope = VERIFIED_ONLY, fresh = NEW(7일 안)·NO_APPLY(지원 없음)")
    @GetMapping("/requests")
    public ApiResponse<List<RequestSummary>> list(@RequestParam(required = false) String category,
                                                  @RequestParam(required = false) String q,
                                                  @RequestParam(required = false) String budget,
                                                  @RequestParam(required = false) String due,
                                                  @RequestParam(required = false) String scope,
                                                  @RequestParam(required = false) String fresh,
                                                  @RequestParam(required = false) String sort,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size,
                                                  @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(service.listOpen(userId, new RequestRepository.OpenFilter(category, q, budget, due, scope, fresh), sort, page, size));
    }

    @Operation(summary = "공개 의뢰 수 (페이지 번호·거르기 숫자용)", description = "목록과 같은 거르기")
    @GetMapping("/requests/count")
    public ApiResponse<Long> count(@RequestParam(required = false) String category,
                                   @RequestParam(required = false) String q,
                                   @RequestParam(required = false) String budget,
                                   @RequestParam(required = false) String due,
                                   @RequestParam(required = false) String scope,
                                   @RequestParam(required = false) String fresh,
                                   @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(service.countOpen(userId, new RequestRepository.OpenFilter(category, q, budget, due, scope, fresh)));
    }

    @Operation(summary = "내가 올린 의뢰")
    @GetMapping("/requests/mine")
    public ApiResponse<List<RequestSummary>> mine(@LoginUser Long userId) {
        return ApiResponse.ok(service.listMine(userId));
    }

    @Operation(summary = "의뢰 상세", description = "내 프로필별 지원 가능 여부(applyAs)도 같이 와요")
    @GetMapping("/requests/{requestId}")
    public ApiResponse<RequestDetail> detail(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.detail(requestId, userId));
    }

    @Operation(summary = "의뢰 고치기", description = "모집 중일 때만, 의뢰인만")
    @PutMapping("/requests/{requestId}")
    public ApiResponse<RequestDetail> update(@PathVariable long requestId, @Valid @RequestBody RequestForm form,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.update(requestId, userId, form));
    }

    @Operation(summary = "모집 마감", description = "지원은 더 받지 않아요. 지원한 팀 중에서 결정은 할 수 있어요")
    @PostMapping("/requests/{requestId}/close")
    public ApiResponse<RequestDetail> close(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.close(requestId, userId));
    }

    @Operation(summary = "의뢰 지우기", description = "의뢰인만. 진행 중인 외주가 있으면 못 지워요 (취소된 외주의 의뢰는 지울 수 있어요)")
    @DeleteMapping("/requests/{requestId}")
    public ApiResponse<Void> delete(@PathVariable long requestId, @LoginUser Long userId) {
        service.delete(requestId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "다시 모집")
    @PostMapping("/requests/{requestId}/reopen")
    public ApiResponse<RequestDetail> reopen(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.reopen(requestId, userId));
    }

    @Operation(summary = "30일 더 받기", description = "의뢰인만. 견적 마감일을 정하지 않은 의뢰를 오늘부터 30일 뒤까지 받아요")
    @PostMapping("/requests/{requestId}/extend")
    public ApiResponse<RequestDetail> extend(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.extend(requestId, userId));
    }

    @Operation(summary = "예산·기간 참고값", description = "의뢰 쓸 때: 이 분야 외주 금액(하위 25%·가운데·상위 25%)과 기간, 다른 의뢰인이 적은 예산. "
            + "외주가 3건보다 적으면 이 분야에서 판매 중인 서비스 가격으로 (basis = CONTRACT / SERVICE / null)")
    @GetMapping("/requests/budget-hint")
    public ApiResponse<RequestDtos.BudgetHint> budgetHint(@RequestParam(required = false) String category,
                                                         @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(service.budgetHint(category));
    }

    @Operation(summary = "초대할 팀 찾기", description = "공개 마켓 프로필을 이름으로 찾아요 (\"초대한 팀만\" 의뢰용)")
    @GetMapping("/requests/invite-candidates")
    public ApiResponse<List<InviteCandidate>> candidates(@RequestParam(required = false) String q,
                                                         @LoginUser Long userId) {
        return ApiResponse.ok(service.searchProfiles(userId, q));
    }

    // ── 첨부 ─────────────────────────────────────────────

    @Operation(summary = "참고 자료 올리기", description = "의뢰인만, 파일당 50MB, 10개까지")
    @PostMapping(path = "/requests/{requestId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AttachmentView> upload(@PathVariable long requestId, @RequestPart("file") MultipartFile file,
                                              @LoginUser Long userId) {
        return ApiResponse.ok(service.addAttachment(requestId, userId, file));
    }

    @Operation(summary = "참고 자료 지우기")
    @DeleteMapping("/requests/attachments/{attachmentId}")
    public ApiResponse<Void> deleteAttachment(@PathVariable long attachmentId, @LoginUser Long userId) {
        service.deleteAttachment(attachmentId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "참고 자료 내려받기", description = "의뢰를 볼 수 있는 사람만")
    @GetMapping("/requests/attachments/{attachmentId}")
    public ResponseEntity<Resource> download(@PathVariable long attachmentId, @LoginUser Long userId) {
        RequestService.Download d = service.download(attachmentId, userId);
        MediaType type;
        try {
            type = d.mimeType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(d.mimeType());
        } catch (RuntimeException e) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.name(), StandardCharsets.UTF_8).build().toString())
                .body(d.resource());
    }

    // ── 지원 ─────────────────────────────────────────────

    @Operation(summary = "지원하기", description = "제안 금액·기간·무료 수정·메시지·제안 마일스톤(비율 합 100)")
    @PostMapping("/requests/{requestId}/applications")
    public ApiResponse<ApplicationView> apply(@PathVariable long requestId, @Valid @RequestBody ApplicationForm form,
                                              @LoginUser Long userId) {
        return ApiResponse.ok(service.apply(requestId, userId, form));
    }

    @Operation(summary = "지원 팀 비교", description = "의뢰인만. 인증 이력 많은 순")
    @GetMapping("/requests/{requestId}/applications")
    public ApiResponse<List<ApplicationView>> applications(@PathVariable long requestId, @LoginUser Long userId) {
        return ApiResponse.ok(service.applications(requestId, userId));
    }

    @Operation(summary = "내(내 팀)가 지원한 의뢰")
    @GetMapping("/applications/mine")
    public ApiResponse<List<MyApplication>> myApplications(@LoginUser Long userId) {
        return ApiResponse.ok(service.myApplications(userId));
    }

    @Operation(summary = "지원 취소")
    @PostMapping("/applications/{applicationId}/withdraw")
    public ApiResponse<Void> withdraw(@PathVariable long applicationId, @LoginUser Long userId) {
        service.withdraw(applicationId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "이 팀으로 결정", description = "계약(계약금 대기)을 만들고 orderId 를 돌려줘요 (화면은 /market/pay/{orderId}). 다른 지원은 모두 REJECTED")
    @PostMapping("/applications/{applicationId}/accept")
    public ApiResponse<ContractStarted> accept(@PathVariable long applicationId, @LoginUser Long userId) {
        return ApiResponse.ok(service.accept(applicationId, userId));
    }
}
