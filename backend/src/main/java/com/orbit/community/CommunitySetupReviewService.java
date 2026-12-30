package com.orbit.community;

import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.SetupReviewForm;
import com.orbit.community.CommunityDtos.SetupReviewPage;

/** 운영자의 MCP · skill · 플러그인 · 규칙 파일 · 서브에이전트 설정 확인. 모든 메서드는 운영자 확인이 가장 먼저예요 */
@Service
public class CommunitySetupReviewService {

    private static final int MAX_PAGE = 10000;
    private static final int MAX_REASON = 200;
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");

    private final RecipeRepository recipes;
    private final CommunityAdmins admins;
    private final TransactionTemplate tx;

    private final CommunityAiCheckService ai;
    private final CommunityNotificationService notifications;
    private final SetupRejectionNotice rejectionNotice;

    public CommunitySetupReviewService(RecipeRepository recipes, CommunityAdmins admins, TransactionTemplate tx,
                                       CommunityAiCheckService ai, CommunityNotificationService notifications,
                                       SetupRejectionNotice rejectionNotice) {
        this.notifications = notifications;
        this.rejectionNotice = rejectionNotice;
        this.ai = ai;
        this.recipes = recipes;
        this.admins = admins;
        this.tx = tx;
    }

    public CommunityAiCheckService.Opinion opinion(long adminId, long recipeId, String key, int position) {
        admins.requireAdmin(adminId);
        if (!ai.enabled()) {
            throw new BusinessException(ErrorCode.AI_FAILED, "AI 의견을 쓸 수 없어요");
        }
        if (key == null || !KEY.matcher(key).matches()) {
            throw noSetup();
        }
        var setup = recipes.setupForOpinion(recipeId, position, key).orElseThrow(CommunitySetupReviewService::noSetup);
        return ai.opinion(adminId, setup);
    }

    /** status: pending(기본) | approved | rejected */
    public SetupReviewPage list(long adminId, String status, int page) {
        admins.requireAdmin(adminId);
        Checks c = new Checks();
        String state = null;
        if (status == null || status.equals("pending")) {
            state = "PENDING";
        } else if (status.equals("approved")) {
            state = "APPROVED";
        } else if (status.equals("rejected")) {
            state = "REJECTED";
        } else {
            c.add("status", "pending, approved, rejected 중 하나여야 해요");
        }
        if (page < 0 || page > MAX_PAGE) {
            c.add("page", "0에서 " + MAX_PAGE + " 사이여야 해요");
        }
        c.throwIfAny();
        var found = recipes.setupReviews(state, page);
        return new SetupReviewPage(found.items(), found.hasNext());
    }

    /** 거절이 새로 됐으면 커밋이 끝난 뒤에 파일을 받은 팀에 알려요. 그래서 여기에는 트랜잭션을 걸지 않아요 */
    public SetupRejectionNotice.Sent review(long adminId, long recipeId, String reviewKey, SetupReviewForm form) {
        admins.requireAdmin(adminId);
        String status = form == null ? null : form.status();
        if (!"APPROVED".equals(status) && !"REJECTED".equals(status)) {
            throw CommunityException.invalid("status", "APPROVED 나 REJECTED 여야 해요");
        }
        String reason = null;
        if ("REJECTED".equals(status)) {
            reason = checkReason(form.reason());
        }
        if (reviewKey == null || !KEY.matcher(reviewKey).matches()) {
            throw noSetup();
        }
        String expected = form.expected();
        if (expected != null && !List.of("PENDING", "APPROVED", "REJECTED").contains(expected)) {
            throw CommunityException.invalid("expected", "PENDING, APPROVED, REJECTED 중 하나여야 해요");
        }
        String savedReason = reason;
        RecipeRepository.KeySetup rejected = tx.execute(s -> {
            long authorId = recipes.lockVisibleRecipe(recipeId).orElseThrow(RecipeService::notFound);
            RecipeRepository.KeySetup setup = recipes.setupByKey(recipeId, reviewKey)
                    .orElseThrow(CommunitySetupReviewService::noSetup);
            // 설계도를 잠근 뒤에 앞 상태를 읽어요. 같은 판정을 다시 보내거나 이유만 고치면 알리지 않아요
            String before = recipes.setupReviewStatus(recipeId, reviewKey).orElse("PENDING");
            // 화면이 본 상태와 다르면 저장하지 않아요 ('이유 고치기'인 줄 알았는데 팀 알림이 가지 않게)
            if (expected != null && !expected.equals(before)) {
                throw new BusinessException(ErrorCode.COMMUNITY_EDIT_CONFLICT);
            }
            boolean changed = !status.equals(before);
            recipes.saveSetupReview(recipeId, reviewKey, status, savedReason, adminId);
            if (!changed) {
                return null;
            }
            notifications.setupReviewed(adminId, authorId, recipeId, reviewKey, status, setup.name());
            return "REJECTED".equals(status) ? setup : null;
        });
        // 링크만 있는 설정은 받은 파일이 없어요
        if (rejected == null || rejected.content() == null || rejected.content().isBlank()) {
            return SetupRejectionNotice.Sent.NONE;
        }
        return rejectionNotice.send(recipeId, rejected.name(), rejected.content(), savedReason);
    }

    /** 거절 이유: 공백을 정리한 뒤 1~200자 한 줄, 저장할 수 있는 글자, 비밀 키 없음 */
    private static String checkReason(String raw) {
        Checks c = new Checks();
        c.text("reason", raw, MAX_REASON * 2);
        c.singleLine("reason", raw);
        c.throwIfAny();
        String reason = Checks.line(raw);
        if (reason == null) {
            throw CommunityException.invalid("reason", "거절하는 이유를 한 줄로 써 주세요");
        }
        c.text("reason", reason, MAX_REASON);
        c.throwIfAny();
        RecipeService.blockSecrets(List.of(new SecretScan.Text("reason", raw)));
        return reason;
    }

    private static BusinessException noSetup() {
        return new BusinessException(ErrorCode.NOT_FOUND, "확인할 설정이 없어요");
    }
}
