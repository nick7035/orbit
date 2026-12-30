package com.orbit.community;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Comment;
import com.orbit.community.CommunityDtos.CommentForm;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.RecipeRepository.Lock;

@Service("communityCommentService")
public class CommentService {

    private static final int MAX_PER_RECIPE = 500;

    private final CommentRepository comments;
    private final RecipeService recipes;
    private final ProfileService profiles;
    private final CommunityLimits limits;
    private final TransactionTemplate tx;
    private final CommunityAdmins admins;

    private final CommunityNotificationService notifications;

    public CommentService(CommentRepository comments, RecipeService recipes, ProfileService profiles,
                          CommunityLimits limits, TransactionTemplate tx, CommunityAdmins admins,
                          CommunityNotificationService notifications) {
        this.notifications = notifications;
        this.admins = admins;
        this.comments = comments;
        this.recipes = recipes;
        this.profiles = profiles;
        this.limits = limits;
        this.tx = tx;
    }

    public List<Comment> list(long recipeId, Long userId) {
        recipes.requireReadable(recipeId, userId);
        boolean admin = admins.isAdmin(userId);
        Map<Long, Comment> questions = new LinkedHashMap<>();
        for (CommentRepository.Row row : comments.shown(recipeId)) {
            if (row.parentId() == null) {
                questions.put(row.id(), view(row, userId, admin, new ArrayList<>()));
            } else {
                Comment question = questions.get(row.parentId());
                if (question != null) {
                    question.replies().add(view(row, userId, admin, null));
                }
            }
        }
        return List.copyOf(questions.values());
    }

    /**
     * 지운 글은 쓴 사람도 내용도 알려 주지 않아요 (숨김 이력도요). 지움을 먼저 봐요.
     * 숨긴 글은 쓴 사람과 운영자에게만 내용이 보여요.
     */
    private static Comment view(CommentRepository.Row row, Long userId, boolean admin, List<Comment> replies) {
        if (row.deleted()) {
            return new Comment(row.id(), null, null, row.createdAt(), false, true, false, replies);
        }
        boolean mine = userId != null && userId == row.authorId();
        boolean show = !row.hidden() || mine || admin;
        return new Comment(row.id(), show ? new Author(row.nickname(), row.avatar()) : null, show ? row.body() : null,
                row.createdAt(), mine, false, row.hidden(), replies);
    }

    /** 엔터로 나눈 줄 수예요. 잇따른 빈 줄을 줄인 뒤에 세요. 1000자를 다 써도 보통 글은 여기에 안 걸려요 */
    private static final int MAX_LINES = 30;

    /** 잇따른 빈 줄은 한 줄로 줄여요. 엔터만 여러 번 친 글이 화면을 차지하지 않게 해요 */
    private static String squeezeBlankLines(String body) {
        return body == null ? null : body.replaceAll("\\R", "\n").replaceAll("\n(?:\\h*\n){2,}", "\n\n");
    }

    public Comment add(long userId, long recipeId, CommentForm form) {
        recipes.require(recipeId, userId, Lock.NONE);
        Checks limit = new Checks();
        limit.text("body", form.body(), 1000);
        limit.throwIfAny();
        if (form.body() != null) {
            RecipeService.blockSecrets(List.of(new SecretScan.Text("body", form.body())));
        }
        String body = Checks.block(squeezeBlankLines(form.body()));
        if (body == null) {
            throw CommunityException.invalid("body", "내용을 써 주세요");
        }
        if (body.lines().count() > MAX_LINES) {
            throw CommunityException.invalid("body", MAX_LINES + "줄까지 쓸 수 있어요");
        }
        Long parentId = form.parentId();
        if (parentId != null && comments.find(parentId)
                .filter(p -> p.recipeId() == recipeId && p.parentId() == null && !p.deleted() && !p.hidden()).isEmpty()) {
            throw badParent();
        }
        checkRoom(recipeId);
        profiles.requireNickname(userId);
        limits.count(Action.COMMENT, userId);
        long id = tx.execute(status -> {
            // 레시피를 잠가서, 그 사이 지워졌으면 404 이고 500개를 넘지 않아요
            long recipeAuthor = recipes.require(recipeId, userId, Lock.COMMENT).authorId();
            Long questionAuthor = parentId == null ? null
                    : comments.lockQuestion(parentId, recipeId).orElseThrow(CommentService::badParent);
            checkRoom(recipeId);
            profiles.lockActive(userId);
            long saved = comments.insert(recipeId, parentId, userId, body);
            if (questionAuthor == null) {
                notifications.question(userId, recipeAuthor, recipeId, saved);
            } else {
                notifications.reply(userId, questionAuthor, recipeAuthor, recipeId, saved);
            }
            return saved;
        });
        return view(comments.find(id).orElseThrow(RecipeService::notFound), userId, false,
                parentId == null ? new ArrayList<>() : null);
    }

    private void checkRoom(long recipeId) {
        if (comments.count(recipeId) >= MAX_PER_RECIPE) {
            throw CommunityException.invalid("body", "질문과 답글은 " + MAX_PER_RECIPE + "개까지 달 수 있어요");
        }
    }

    private static CommunityException badParent() {
        return CommunityException.invalid("parentId", "답글을 달 수 없는 질문이에요");
    }

    public void delete(long userId, long commentId) {
        CommentRepository.Row row = comments.find(commentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "없는 질문이에요"));
        recipes.requireReadable(row.recipeId(), userId);
        if (row.authorId() != userId) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        comments.erase(commentId);
    }
}
