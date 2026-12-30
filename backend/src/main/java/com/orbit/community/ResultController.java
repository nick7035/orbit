package com.orbit.community;

import org.springframework.http.MediaType;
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
import com.orbit.community.CommunityDtos.ReportForm;
import com.orbit.community.CommunityDtos.Uploaded;
import com.orbit.community.ResultDtos.Result;
import com.orbit.community.ResultDtos.ResultForm;
import com.orbit.community.ResultDtos.ResultPage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 결과물", description = "\"이 설계도로 만들었어요\". 설계도를 발사한 사람이 만든 사이트를 올려요. 읽기는 로그인 없이 돼요")
@RestController
@RequestMapping("/api/community")
public class ResultController {

    private final ResultService results;
    private final CommunityReportService reports;
    private final CommunityImageService images;

    public ResultController(ResultService results, CommunityReportService reports, CommunityImageService images) {
        this.results = results;
        this.reports = reports;
        this.images = images;
    }

    @Operation(summary = "결과물 목록", description = "최신 순 12개씩. mine: 내 결과물(숨겨졌어도), canAdd: 지금 올릴 수 있는지")
    @GetMapping("/recipes/{id}/results")
    public ApiResponse<ResultPage> list(@PathVariable long id, @RequestParam(defaultValue = "0") int page,
                                        @LoginUser(required = false) Long userId) {
        return ApiResponse.ok(results.list(id, userId, page));
    }

    @Operation(summary = "내 결과물 올리기 · 고치기", description = "siteUrl(http(s)://, 500자) + note(한 줄, 100자) + imageTokens(선택, 5장까지). "
            + "없으면 만들고 있으면 고쳐요. 고칠 때는 받은 updatedAt 을 baseUpdatedAt 으로 보내요 (다르거나 없으면 409). imageTokens 를 안 보내면 있던 사진을 그대로 둬요. "
            + "tools · models(하나 이상, 10개까지) · effort(LOW|MEDIUM|HIGH|MAX) 는 필수예요")
    @PutMapping("/recipes/{id}/results/mine")
    public ApiResponse<Result> save(@PathVariable long id, @RequestBody ResultForm form, @LoginUser Long userId) {
        return ApiResponse.ok(results.save(userId, id, form));
    }

    @Operation(summary = "결과물 사진 올리기", description = "PNG·JPG·GIF·WEBP, 5MB, 가로·세로 8192 까지. 돌려준 token 을 imageTokens 에 넣어요")
    @PostMapping(path = "/results/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Uploaded> uploadImage(@RequestPart(value = "file", required = false) MultipartFile file,
                                             @LoginUser Long userId) {
        return ApiResponse.ok(images.uploadForResult(userId, file));
    }

    @Operation(summary = "내 결과물 지우기", description = "resultId: 보고 있던 결과물. 그 사이 새로 올린 것이면 지우지 않고 404")
    @DeleteMapping("/recipes/{id}/results/mine")
    public ApiResponse<Void> delete(@PathVariable long id, @RequestParam(required = false) Long resultId,
                                    @LoginUser Long userId) {
        results.delete(userId, id, resultId);
        return ApiResponse.ok();
    }

    @Operation(summary = "결과물 신고", description = "reason: SPAM | SECRET | ABUSE | OTHER, note 는 선택(200자)")
    @PostMapping("/results/{id}/report")
    public ApiResponse<Void> report(@PathVariable long id, @RequestBody ReportForm form, @LoginUser Long userId) {
        reports.reportResult(userId, id, form);
        return ApiResponse.ok();
    }
}
