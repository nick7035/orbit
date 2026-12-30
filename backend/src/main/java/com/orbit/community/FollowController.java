package com.orbit.community;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.auth.LoginUser;
import com.orbit.common.response.ApiResponse;
import com.orbit.community.FollowDtos.FolderRecipe;
import com.orbit.community.FollowDtos.FollowForm;
import com.orbit.community.FollowDtos.Preview;
import com.orbit.community.FollowDtos.Result;
import com.orbit.community.FollowDtos.StartBundle;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "커뮤니티 발사", description = "설계도를 내 Orbit 팀의 마일스톤과 체크리스트가 있는 할 일 카드 한 장으로 (따라 만들기). 시작 묶음 말고는 로그인 필요")
@RestController
@RequestMapping("/api/community")
public class FollowController {

    private final FollowService follows;
    private final StartBundleService startBundles;

    public FollowController(FollowService follows, StartBundleService startBundles) {
        this.follows = follows;
        this.startBundles = startBundles;
    }

    @Operation(summary = "발사 미리보기",
            description = "생길 카드 제목 · 체크리스트 · 마일스톤 기간 · 클라우드에 들어갈 파일과 못 넣는 설정 · 넣을 수 있는 곳과 이미 넣은 기록(existing) · 오늘 남은 횟수")
    @GetMapping("/recipes/{id}/follow")
    public ApiResponse<Preview> preview(@PathVariable long id, @LoginUser Long userId) {
        return ApiResponse.ok(follows.preview(id, userId));
    }

    @Operation(summary = "발사",
            description = "teamId 가 없으면 내 개인 공간. cards · files 로 카드와 파일을 골라요(없으면 둘 다). 하루 5번까지. 이미 넣은 것은 409, 10분 안의 같은 요청은 앞의 결과를 줘요. 그래도 또 넣으려면 after 에 해당 팀의 lastId 를 보내세요")
    @PostMapping("/recipes/{id}/follow")
    public ApiResponse<Result> follow(@PathVariable long id, @RequestBody(required = false) FollowForm form,
                                      @LoginUser Long userId) {
        return ApiResponse.ok(follows.follow(id, userId, form));
    }

    @Operation(summary = "클라우드 폴더의 설계도",
            description = "발사로 생긴 폴더면 recipeId, 아니거나 숨긴 설계도면 null. 팀원이 아니면 없는 폴더와 똑같이 404")
    @GetMapping("/follows/folders/{folderId}")
    public ApiResponse<FolderRecipe> folderRecipe(@PathVariable long folderId, @LoginUser Long userId) {
        return ApiResponse.ok(follows.folderRecipe(folderId, userId));
    }

    // @LoginUser 를 받지 않아요. 누구에게나 답이 같고, 끝난 출입증이 실려 와도 401 이 나지 않아야 해요
    @Operation(summary = "AI로 바로 시작 묶음 (로그인 필요 없음)",
            description = "걸러진 시작 파일 · 프롬프트 · 승인된 설정. 숨긴 설계도는 누구에게나 404. 주소별 1분 20번, 서버 전체에서 한 번에 하나")
    @GetMapping("/recipes/{id}/start-bundle")
    public ApiResponse<StartBundle> startBundle(@PathVariable long id, HttpServletRequest request,
                                                HttpServletResponse response) {
        return ApiResponse.ok(startBundles.bundle(id, request, response));
    }
}
