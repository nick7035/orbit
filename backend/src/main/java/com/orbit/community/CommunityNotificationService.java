package com.orbit.community;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Author;

/**
 * 커뮤니티 알림. 넣기는 모두 그 일과 같은 트랜잭션에서 불러요 (되돌려지면 함께 사라져요).
 * 내가 한 일은 나에게 알리지 않아요. 설계: docs/커뮤니티-알림-설계.md
 */
@Service
public class CommunityNotificationService {

    private static final int TEXT_MAX = 80;
    private static final int LABEL_MAX = 200;
    private static final Pattern NEWLINE = Pattern.compile("\\R");

    public record Item(long id, String kind, long recipeId, String recipeTitle, Author actor, String text,
                       String label, String reason, Long contestId, String contestTitle, String award, boolean read,
                       Instant createdAt) {
    }

    public record Page(List<Item> items, boolean hasNext) {
    }

    public record Unread(long count) {
    }

    private final CommunityNotificationRepository repository;

    public CommunityNotificationService(CommunityNotificationRepository repository) {
        this.repository = repository;
    }

    // ── 생기는 자리 ──

    /** 질문이 달림: 설계도를 쓴 사람에게 */
    void question(long actorId, long recipeAuthorId, long recipeId, long commentId) {
        if (recipeAuthorId != actorId) {
            repository.addComment(recipeAuthorId, "QUESTION", recipeId, commentId);
        }
    }

    /** 답글이 달림: 질문을 쓴 사람과 설계도를 쓴 사람에게 (같은 사람이면 한 번) */
    void reply(long actorId, long questionAuthorId, long recipeAuthorId, long recipeId, long commentId) {
        repository.lockUsers(questionAuthorId, recipeAuthorId); // 두 사람을 번호 순으로
        if (questionAuthorId != actorId) {
            repository.addComment(questionAuthorId, "REPLY", recipeId, commentId);
        }
        if (recipeAuthorId != actorId && recipeAuthorId != questionAuthorId) {
            repository.addComment(recipeAuthorId, "REPLY", recipeId, commentId);
        }
    }

    /** 결과물이 새로 올라옴: 설계도를 쓴 사람에게 */
    void result(long actorId, long recipeAuthorId, long recipeId, long resultId) {
        if (recipeAuthorId != actorId) {
            repository.addResult(recipeAuthorId, recipeId, resultId);
        }
    }

    /** 새 설계도를 올림: 쓴 사람의 팔로워에게. 고치기와 숨김 되살리기에서는 부르지 않아요 */
    void published(long authorId, long recipeId) {
        repository.addNewRecipe(authorId, recipeId);
    }

    /** 설정 확인 결과가 달라짐. 설정 하나에 알림은 늘 최신 하나라서 앞의 것은 지워요 */
    void setupReviewed(long actorId, long recipeAuthorId, long recipeId, String reviewKey, String status,
                       String name) {
        repository.deleteSetup(recipeAuthorId, recipeId, reviewKey);
        if (recipeAuthorId != actorId) {
            repository.addSetup(recipeAuthorId, "SETUP_" + status, recipeId, reviewKey, cut(name, LABEL_MAX));
        }
    }

    void announced(long actorId, long contestId) {
        repository.addAwards(contestId, actorId);
    }

    void announceCanceled(long contestId) {
        repository.deleteAwards(contestId);
    }

    // ── 내 알림 ──

    public Page list(long userId, Long before) {
        if (before != null && before < 1) {
            throw CommunityException.invalid("before", "1 이상이어야 해요");
        }
        List<CommunityNotificationRepository.Row> rows = repository.page(userId, before);
        boolean hasNext = rows.size() > CommunityNotificationRepository.PAGE_SIZE;
        List<Item> items = rows.stream().limit(CommunityNotificationRepository.PAGE_SIZE)
                .map(CommunityNotificationService::view).toList();
        return new Page(items, hasNext);
    }

    public Unread unread(long userId) {
        return new Unread(repository.unread(userId));
    }

    public void read(long userId, long id) {
        if (!repository.markRead(userId, id)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "없는 알림이에요");
        }
    }

    public void readUpTo(long userId, Long upTo) {
        if (upTo == null || upTo < 1) {
            throw CommunityException.invalid("upTo", "1 이상이어야 해요");
        }
        repository.markReadUpTo(userId, upTo);
    }

    private static Item view(CommunityNotificationRepository.Row row) {
        String text = row.body() == null ? null : cut(NEWLINE.matcher(row.body()).replaceAll(" "), TEXT_MAX);
        return new Item(row.id(), row.kind(), row.recipeId(), row.recipeTitle(),
                row.nickname() == null ? null : new Author(row.nickname(), row.avatar()), text, row.label(), row.reason(),
                row.contestId(), row.contestTitle(), row.award(), row.read(), row.createdAt());
    }

    /** 코드 포인트로 잘라요 (이모지가 반으로 갈라지지 않게) */
    private static String cut(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max));
    }
}
