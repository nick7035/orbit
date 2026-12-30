package com.orbit.market.contract;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.market.contract.DevlogDtos.AnswerForm;
import com.orbit.market.contract.DevlogDtos.CaseList;
import com.orbit.market.contract.DevlogDtos.CasePage;
import com.orbit.market.contract.DevlogDtos.Devlog;
import com.orbit.market.contract.DevlogDtos.DevlogForm;
import com.orbit.market.contract.DevlogDtos.DevlogPage;
import com.orbit.market.contract.DevlogDtos.DisclosureForm;
import com.orbit.market.contract.DevlogDtos.DraftForm;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "외주 진행 일지", description = "작업자가 쓰고 의뢰인에게 공유하는 진행 일지 · 의뢰인 공개 동의 · 끝난 외주 사례")
@RestController
@RequestMapping("/api/market")
public class DevlogController {

    private final DevlogService service;

    public DevlogController(DevlogService service) {
        this.service = service;
    }

    @Operation(summary = "진행 일지 목록", description = "작업자는 초안까지, 의뢰인은 공유한 것만 봐요. 공개 동의 상태도 같이")
    @GetMapping("/contracts/{id}/devlogs")
    public ApiResponse<DevlogPage> list(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(service.page(id, userId));
    }

    @Operation(summary = "일지 쓰기 (초안)", description = "작업자만. 공유하기 전까지 의뢰인에게 안 보여요")
    @PostMapping("/contracts/{id}/devlogs")
    public ApiResponse<Devlog> create(@PathVariable long id, @RequestBody DevlogForm form, @LoginUser Long userId) {
        return ApiResponse.ok(service.create(id, userId, form));
    }

    @Operation(summary = "AI 초안 만들기", description = "팀 공간의 끝낸 할 일·단계·커밋·사진 이름·회의 요약으로 의뢰인용 초안을 써요")
    @PostMapping("/contracts/{id}/devlogs/ai-draft")
    public ApiResponse<Devlog> aiDraft(@PathVariable long id, @RequestBody(required = false) DraftForm form,
                                      @LoginUser Long userId) {
        return ApiResponse.ok(service.aiDraft(id, userId, form));
    }

    @Operation(summary = "초안·올린 상황 고치기", description = "올린 것은 작업 중인 단계의 마지막 것만. 고치면 의뢰인에게 다시 안 읽은 것으로 보여요")
    @PutMapping("/contracts/{id}/devlogs/{logId}")
    public ApiResponse<Devlog> update(@PathVariable long id, @PathVariable long logId, @RequestBody DevlogForm form,
                                     @LoginUser Long userId) {
        return ApiResponse.ok(service.update(id, logId, userId, form));
    }

    @Operation(summary = "초안 지우기")
    @DeleteMapping("/contracts/{id}/devlogs/{logId}")
    public ApiResponse<Void> delete(@PathVariable long id, @PathVariable long logId, @LoginUser Long userId) {
        service.delete(id, logId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "의뢰인에게 공유", description = "의뢰인 진행 일지 탭에 보이고 알림이 가요")
    @PostMapping("/contracts/{id}/devlogs/{logId}/share")
    public ApiResponse<Devlog> share(@PathVariable long id, @PathVariable long logId, @LoginUser Long userId) {
        return ApiResponse.ok(service.share(id, logId, userId));
    }

    @Operation(summary = "읽음 (의뢰인)")
    @PostMapping("/contracts/{id}/devlogs/{logId}/read")
    public ApiResponse<Void> read(@PathVariable long id, @PathVariable long logId, @LoginUser Long userId) {
        service.read(id, logId, userId);
        return ApiResponse.ok();
    }

    @Operation(summary = "크루 질문에 답하기 (의뢰인)", description = "외주 메시지에도 같은 글이 남아요")
    @PostMapping("/contracts/{id}/devlogs/{logId}/answer")
    public ApiResponse<Devlog> answer(@PathVariable long id, @PathVariable long logId, @RequestBody AnswerForm form,
                                     @LoginUser Long userId) {
        return ApiResponse.ok(service.answer(id, logId, userId, form == null ? null : form.answer()));
    }

    @Operation(summary = "공개 동의 (의뢰인)", description = "NONE 공개 안 함 / RESULT 결과물만 / PROCESS 과정까지")
    @PutMapping("/contracts/{id}/disclosure")
    public ApiResponse<DevlogPage> disclosure(@PathVariable long id, @RequestBody DisclosureForm form,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(service.setDisclosure(id, userId, form == null ? null : form.disclosure()));
    }

    @Operation(summary = "프로필의 끝난 외주 사례", description = "의뢰인이 공개에 동의한 것만")
    @GetMapping("/profiles/{profileId}/cases")
    public ApiResponse<CaseList> cases(@PathVariable long profileId, @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(service.cases(profileId, userId));
    }

    @Operation(summary = "사례 화면", description = "의뢰인 이름·금액·내부 메모는 빼요")
    @GetMapping("/cases/{contractId}")
    public ApiResponse<CasePage> casePage(@PathVariable long contractId) {
        return ApiResponse.ok(service.casePage(contractId));
    }
}
