package com.orbit.community;

import java.util.List;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.ReportForm;
import com.orbit.community.CommunityDtos.ReportPage;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.RecipeRepository.Head;
import com.orbit.community.RecipeRepository.Lock;

/** 신고 받기와 운영자의 숨기기 · 넘기기 */
@Service
public class CommunityReportService {

    private static final Set<String> REASONS = Set.of("SPAM", "SECRET", "ABUSE", "OTHER");
    private static final int MAX_PAGE = 10000;

    private final CommunityReportRepository reports;
    private final CommentRepository comments;
    private final ResultRepository results;
    private final RecipeService recipes;
    private final CommunityAdmins admins;
    private final CommunityLimits limits;
    private final TransactionTemplate tx;

    public CommunityReportService(CommunityReportRepository reports, CommentRepository comments,
                                  ResultRepository results, RecipeService recipes, CommunityAdmins admins,
                                  CommunityLimits limits, TransactionTemplate tx) {
        this.reports = reports;
        this.comments = comments;
        this.results = results;
        this.recipes = recipes;
        this.admins = admins;
        this.limits = limits;
        this.tx = tx;
    }

    private static BusinessException noComment() {
        return new BusinessException(ErrorCode.NOT_FOUND, "없는 질문이에요");
    }

    // ── 신고 ──

    public void reportRecipe(long userId, long recipeId, ReportForm form) {
        Head head = recipes.require(recipeId, userId, Lock.NONE);
        if (head.hidden()) {
            throw RecipeService.notFound();
        }
        report(userId, recipeId, null, null, head.authorId(), form);
    }

    public void reportComment(long userId, long commentId, ReportForm form) {
        CommentRepository.Row row = comments.find(commentId).orElseThrow(CommunityReportService::noComment);
        if (row.deleted() || row.hidden()) {
            throw noComment();
        }
        Head head = recipes.require(row.recipeId(), userId, Lock.NONE);
        if (head.hidden()) {
            throw RecipeService.notFound();
        }
        report(userId, row.recipeId(), commentId, null, row.authorId(), form);
    }

    public void reportResult(long userId, long resultId, ReportForm form) {
        ResultRepository.Row row = results.find(resultId).orElseThrow(ResultService::notFound);
        if (row.deleted() || row.hidden()) {
            throw ResultService.notFound();
        }
        Head head = recipes.require(row.recipeId(), userId, Lock.NONE);
        if (head.hidden()) {
            throw RecipeService.notFound();
        }
        report(userId, row.recipeId(), null, resultId, row.authorId(), form);
    }

    /** commentId · resultId 가 둘 다 null 이면 설계도 신고 */
    private void report(long userId, long recipeId, Long commentId, Long resultId, long authorId, ReportForm form) {
        Checks c = new Checks();
        c.text("reason", form.reason(), 10);
        c.text("note", form.note(), 200);
        c.throwIfAny();
        if (form.note() != null) {
            RecipeService.blockSecrets(List.of(new SecretScan.Text("note", form.note())));
        }
        if (form.reason() == null || !REASONS.contains(form.reason())) {
            throw CommunityException.invalid("reason", "신고 이유를 골라 주세요");
        }
        String note = Checks.line(form.note());
        if (authorId == userId) {
            throw CommunityException.invalid("reason", "내 글은 신고할 수 없어요");
        }
        limits.count(Action.REPORT, userId);
        try {
            reports.insert(recipeId, commentId, resultId, userId, form.reason(), note);
        } catch (DataIntegrityViolationException e) {
            // 그 사이 지워졌어요
            throw commentId != null ? noComment() : resultId != null ? ResultService.notFound() : RecipeService.notFound();
        }
    }

    // ── 운영자 ──

    public ReportPage list(long adminId, String status, int page) {
        admins.requireAdmin(adminId);
        Checks c = new Checks();
        if (status != null && !status.equals("open") && !status.equals("closed")) {
            c.add("status", "open 이나 closed 여야 해요");
        }
        if (page < 0 || page > MAX_PAGE) {
            c.add("page", "0에서 " + MAX_PAGE + " 사이여야 해요");
        }
        c.throwIfAny();
        var found = reports.targets(!"closed".equals(status), page);
        return new ReportPage(found.items(), found.hasNext());
    }

    public void setRecipeHidden(long adminId, long recipeId, boolean hidden) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!reports.lockRecipe(recipeId)) {
                throw RecipeService.notFound();
            }
            reports.setRecipeHidden(recipeId, hidden);
            if (hidden) {
                reports.closeRecipeReports(recipeId, adminId);
            }
        });
    }

    public void setCommentHidden(long adminId, long commentId, boolean hidden) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!reports.lockLiveComment(commentId)) {
                throw noComment();
            }
            reports.setCommentHidden(commentId, hidden);
            if (hidden) {
                reports.closeCommentReports(commentId, adminId);
            }
        });
    }

    public void dismissRecipe(long adminId, long recipeId) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!reports.recipeExists(recipeId)) {
                throw RecipeService.notFound();
            }
            reports.closeRecipeReports(recipeId, adminId);
        });
    }

    /** 숨기면 그 결과물의 신고도 닫아요. 쓴 사람이 지운 것은 404 */
    public void setResultHidden(long adminId, long resultId, boolean hidden) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!results.lockLive(resultId)) {
                throw ResultService.notFound();
            }
            results.setHidden(resultId, hidden);
            if (hidden) {
                reports.closeResultReports(resultId, adminId);
            }
        });
    }

    /** 숨기지 않고 신고만 닫아요. 쓴 사람이 지운 것도 돼요 */
    public void dismissResult(long adminId, long resultId) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!results.exists(resultId)) {
                throw ResultService.notFound();
            }
            reports.closeResultReports(resultId, adminId);
        });
    }

    /** 지운 질문이어도 넘길 수 있어요 */
    public void dismissComment(long adminId, long commentId) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(s -> {
            if (!reports.commentExists(commentId)) {
                throw noComment();
            }
            reports.closeCommentReports(commentId, adminId);
        });
    }
}
