package com.orbit.community;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.AdminContest;
import com.orbit.community.CommunityDtos.AdminEntry;
import com.orbit.community.CommunityDtos.AwardForm;
import com.orbit.community.CommunityDtos.Card;
import com.orbit.community.CommunityDtos.CardPage;
import com.orbit.community.CommunityDtos.ContestDetail;
import com.orbit.community.CommunityDtos.ContestForm;
import com.orbit.community.CommunityDtos.ContestSummary;
import com.orbit.community.CommunityDtos.Created;
import com.orbit.community.CommunityDtos.EnterForm;
import com.orbit.community.CommunityDtos.VoteForm;
import com.orbit.community.CommunityDtos.Winner;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.ContestRepository.EntryRow;
import com.orbit.community.ContestRepository.Head;
import com.orbit.community.RecipeRepository.Lock;

/**
 * 콘테스트: 유저 투표가 끝나면 운영자가 상을 붙이고 발표해요. 설계: docs/커뮤니티-콘테스트-설계.md
 * 직접 투표: docs/커뮤니티-직접-투표-설계.md
 * 잠그는 순서는 늘 레시피 → 콘테스트예요 (서로 기다리다 멈추지 않게).
 */
@Service
public class ContestService {

    private static final int MAX_PAGE = 10000;
    static final int TITLE_MAX = 80;
    static final int DESCRIPTION_MAX = 2000;
    static final int AWARD_MAX = 20;
    static final String FIRST = "1등";

    private final ContestRepository contests;
    private final RecipeRepository recipes;
    private final RecipeService recipeService;
    private final ProfileService profiles;
    private final CommunityLimits limits;
    private final CommunityAdmins admins;
    private final TransactionTemplate tx;
    private final CommunityNotificationService notifications;

    public ContestService(ContestRepository contests, RecipeRepository recipes, RecipeService recipeService,
                          ProfileService profiles, CommunityLimits limits, CommunityAdmins admins,
                          TransactionTemplate tx, CommunityNotificationService notifications) {
        this.notifications = notifications;
        this.contests = contests;
        this.recipes = recipes;
        this.recipeService = recipeService;
        this.profiles = profiles;
        this.limits = limits;
        this.admins = admins;
        this.tx = tx;
    }

    static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "없는 콘테스트예요");
    }

    private Head require(long id, boolean lock) {
        return contests.find(id, lock).orElseThrow(ContestService::notFound);
    }

    // ── 누구나 ──

    public List<ContestSummary> list() {
        return contests.list();
    }

    /** 한 시점으로 읽어요. 읽는 사이 발표를 취소하고 상을 바꿔도 발표 전 상이 섞이지 않아요 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ContestDetail get(long id, Long userId) {
        Head c = require(id, false);
        List<Winner> winners = List.of();
        if (ContestRepository.ANNOUNCED.equals(c.status())) {
            Map<Long, String> awards = contests.awards(id);
            Map<Long, Long> wins = c.voteEndsAt() == null ? null : contests.wins(id);
            winners = new ArrayList<>();
            for (Card card : recipes.contestWinners(id, userId)) {
                winners.add(new Winner(awards.get(card.id()), card,
                        wins == null ? null : wins.getOrDefault(card.id(), 0L)));
            }
        }
        Long mine = userId == null ? null : contests.entryOf(id, userId).orElse(null);
        var myVote = userId == null ? null : contests.voteOf(id, userId).orElse(null);
        return new ContestDetail(c.id(), c.title(), c.description(), c.startsAt(), c.endsAt(), c.status(),
                c.announcedAt(), c.entryCount(), winners, mine, c.voteEndsAt(),
                myVote == null ? null : myVote.recipeId(), myVote == null ? null : myVote.title());
    }

    public CardPage entries(long id, Long userId, int page) {
        if (page < 0 || page > MAX_PAGE) {
            throw CommunityException.invalid("page", "0에서 " + MAX_PAGE + " 사이여야 해요");
        }
        Head c = require(id, false);
        var found = recipes.contestEntries(id, userId, page, ContestRepository.VOTING.equals(c.status()));
        return new CardPage(found.items(), found.hasNext());
    }

    // ── 로그인한 사람: 내 레시피 내기 · 빼기 ──

    public void enter(long userId, long recipeId, EnterForm form) {
        if (form == null || form.contestId() == null) {
            throw CommunityException.invalid("contestId", "콘테스트를 골라 주세요");
        }
        long contestId = form.contestId();
        // 잠그기 전에 한 번 봐요: 남의 글 · 없는 글 · 없는 콘테스트는 횟수를 세지 않아요
        requireEnterable(recipeId, userId, Lock.NONE, false);
        require(contestId, false);
        profiles.requireNickname(userId);
        limits.count(Action.CONTEST, userId);
        tx.executeWithoutResult(status -> {
            var recipe = requireEnterable(recipeId, userId, Lock.UPDATE, false);
            Head c = require(contestId, true);
            if (!ContestRepository.OPEN.equals(c.status())) {
                throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED);
            }
            List<EntryRow> mine = contests.entriesOf(recipeId);
            if (mine.stream().anyMatch(e -> e.contestId() == contestId)) {
                return; // 같은 회차에 다시 내면 성공으로 봐요
            }
            // 발표 전 회차를 먼저 봐요. 상을 먼저 보면 안내 글로 발표 전에 수상 여부를 알 수 있어요
            if (mine.stream().anyMatch(e -> !ContestRepository.ANNOUNCED.equals(e.status()))) {
                throw entered("다른 콘테스트에 나가 있어요. 발표가 끝나면 낼 수 있어요");
            }
            if (mine.stream().anyMatch(e -> e.award() != null)) {
                throw entered("상을 받은 설계도는 다시 낼 수 없어요");
            }
            if (contests.entryOf(contestId, userId).isPresent()) {
                throw entered("이 콘테스트에는 이미 낸 설계도가 있어요");
            }
            if (Checks.line(recipe.siteUrl()) == null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "투표하는 사람이 직접 해 볼 수 있게 사이트 주소를 넣어 주세요");
            }
            try {
                contests.enter(contestId, recipeId, userId);
            } catch (DataIntegrityViolationException e) {
                // 다른 레시피를 거의 같은 때 냈어요 (unique) · 그 사이 지워졌어요 (외래 키)
                throw entered("이 콘테스트에는 이미 낸 설계도가 있어요");
            }
        });
    }

    /**
     * contestId 가 있으면 그 회차에서만, 없으면 진행 중인 회차에서 빼요.
     * 발표를 취소하면 옛 회차가 다시 심사 중이 되는데, 그 때문에 진행 중인 회차에서 못 빼면 안 돼요.
     */
    public void withdraw(long userId, long recipeId, Long contestId) {
        requireEnterable(recipeId, userId, Lock.NONE, true);
        limits.count(Action.CONTEST, userId);
        tx.executeWithoutResult(status -> {
            requireEnterable(recipeId, userId, Lock.UPDATE, true);
            boolean closed = false;
            boolean left = false;
            for (EntryRow e : contests.entriesOf(recipeId)) {
                // 끝난 회차의 기록은 그대로 둬요
                if (ContestRepository.ANNOUNCED.equals(e.status())
                        || contestId != null && contestId != e.contestId()) {
                    continue;
                }
                if (ContestRepository.OPEN.equals(require(e.contestId(), true).status())) {
                    contests.withdraw(e.contestId(), recipeId);
                    left = true;
                } else {
                    closed = true;
                }
            }
            if (closed && !left) {
                throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED, "마감된 콘테스트에서는 뺄 수 없어요");
            }
        });
    }

    /** 볼 수 없으면 404, 남의 글이면 403. 숨긴 글은 낼 수 없어요(400). 빼기는 숨긴 글도 돼요 */
    private RecipeRepository.Head requireEnterable(long recipeId, long userId, Lock lock, boolean allowHidden) {
        var head = recipeService.require(recipeId, userId, lock);
        if (head.authorId() != userId) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (head.hidden() && !allowHidden) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "운영자가 숨긴 설계도는 콘테스트에 낼 수 없어요");
        }
        return head;
    }

    private static BusinessException entered(String message) {
        return new BusinessException(ErrorCode.COMMUNITY_CONTEST_ENTERED, message);
    }

    private void checkVote(Head c, long recipeId, long userId) {
        if (!ContestRepository.VOTING.equals(c.status())) {
            throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED, "지금은 투표 기간이 아니에요");
        }
        long authorId = contests.votableAuthor(c.id(), recipeId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT, "이 콘테스트의 참가작이 아니에요"));
        if (authorId == userId) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "내 작품에는 투표할 수 없어요");
        }
    }

    public void vote(long userId, long id, VoteForm form) {
        if (form == null || form.recipeId() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "투표할 작품을 골라 주세요");
        }
        long recipeId = form.recipeId();
        checkVote(require(id, false), recipeId, userId);
        limits.count(Action.VOTE, userId);
        tx.executeWithoutResult(status -> {
            checkVote(contests.findForVote(id).orElseThrow(ContestService::notFound), recipeId, userId);
            try {
                contests.vote(id, userId, recipeId);
            } catch (DataIntegrityViolationException e) {
                // 그 사이 참가작이 지워졌어요 (외래 키)
                throw new BusinessException(ErrorCode.INVALID_INPUT, "이 콘테스트의 참가작이 아니에요");
            }
        });
    }

    // ── 운영자 ──

    public List<AdminContest> adminList(long adminId) {
        admins.requireAdmin(adminId);
        return contests.adminList();
    }

    public List<AdminEntry> adminEntries(long adminId, long id) {
        admins.requireAdmin(adminId);
        require(id, false);
        return contests.adminEntries(id);
    }

    /** 투표를 지금 끝내요. 투표 중일 때만 */
    public void closeVote(long adminId, long id) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(status -> {
            require(id, true);
            if (!contests.closeVoteNow(id)) {
                throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED, "투표 중인 콘테스트만 투표를 끝낼 수 있어요");
            }
        });
    }

    public Created create(long adminId, ContestForm form) {
        admins.requireAdmin(adminId);
        Clean f = clean(form, true);
        return new Created(contests.insert(f.title(), f.description(), f.startsAt(), f.endsAt(), f.voteEndsAt(), adminId));
    }

    public void update(long adminId, long id, ContestForm form) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(status -> {
            Head c = require(id, true);
            Clean f = clean(form, c.voteEndsAt() != null);
            boolean periodChanged = !f.startsAt().equals(c.startsAt()) || !f.endsAt().equals(c.endsAt());
            if (periodChanged) {
                checkPeriodChange(c, f);
            }
            checkVotePeriodChange(c, f);
            contests.update(id, f.title(), f.description(), f.startsAt(), f.endsAt(), f.voteEndsAt());
        });
    }

    /** 기간을 바꿀 수 있는지: 발표 · 마감 뒤에는 안 돼요, 시작한 뒤에는 시작 시각을 못 바꿔요 */
    private static void checkPeriodChange(Head c, Clean f) {
        Instant now = Instant.now();
        Checks checks = new Checks();
        if (closed(c)) {
            checks.add("endsAt", "마감한 콘테스트는 기간을 바꿀 수 없어요");
        } else {
            if (!f.startsAt().equals(c.startsAt()) && !ContestRepository.UPCOMING.equals(c.status())) {
                checks.add("startsAt", "이미 시작한 콘테스트는 시작 시각을 바꿀 수 없어요");
            }
            if (!f.endsAt().equals(c.endsAt()) && !f.endsAt().isAfter(now)) {
                checks.add("endsAt", "지난 시각으로는 바꿀 수 없어요. 일찍 끝내려면 마감 버튼을 눌러 주세요");
            }
        }
        checks.throwIfAny();
    }

    private static boolean closed(Head c) {
        return ContestRepository.VOTING.equals(c.status()) || ContestRepository.JUDGING.equals(c.status())
                || ContestRepository.ANNOUNCED.equals(c.status());
    }

    private static void checkVotePeriodChange(Head c, Clean f) {
        Checks checks = new Checks();
        if (f.voteEndsAt() != null && !f.voteEndsAt().equals(c.voteEndsAt())) {
            if (ContestRepository.JUDGING.equals(c.status()) || ContestRepository.ANNOUNCED.equals(c.status())) {
                checks.add("voteEndsAt", "투표가 끝난 콘테스트는 투표 기간을 바꿀 수 없어요");
            } else if (!f.voteEndsAt().isAfter(Instant.now())) {
                checks.add("voteEndsAt", "지난 시각으로는 바꿀 수 없어요. 일찍 끝내려면 투표 끝내기 버튼을 눌러 주세요");
            }
        }
        checks.throwIfAny();
    }

    public void close(long adminId, long id) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(status -> {
            require(id, true);
            if (!contests.closeNow(id)) {
                throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED, "진행 중인 콘테스트만 마감할 수 있어요");
            }
        });
    }

    public void delete(long adminId, long id) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(status -> {
            require(id, true);
            if (contests.hasEntries(id)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "참가작이 있는 콘테스트는 삭제할 수 없어요");
            }
            contests.delete(id);
        });
    }

    public void setAward(long adminId, long id, long recipeId, AwardForm form) {
        admins.requireAdmin(adminId);
        String award = form == null ? null : Checks.line(form.award());
        Integer order = form == null ? null : form.order();
        Checks checks = new Checks();
        if (form != null) {
            checks.text("award", form.award(), AWARD_MAX);
            checks.singleLine("award", form.award());
        }
        if (award == null) {
            checks.add("award", "상 이름을 써 주세요");
        }
        if (order == null || order < 1 || order > 100) {
            checks.add("order", "순서는 1에서 100 사이여야 해요");
        }
        checks.throwIfAny();
        writeAward(id, recipeId, award, order);
    }

    public void removeAward(long adminId, long id, long recipeId) {
        admins.requireAdmin(adminId);
        writeAward(id, recipeId, null, null);
    }

    /** 상은 마감 뒤 · 발표 전에만 바꿔요 */
    private void writeAward(long id, long recipeId, String award, Integer order) {
        tx.executeWithoutResult(status -> {
            Head c = require(id, true);
            if (!ContestRepository.JUDGING.equals(c.status())) {
                throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED,
                        ContestRepository.ANNOUNCED.equals(c.status())
                                ? "발표한 뒤에는 상을 바꿀 수 없어요. 발표를 취소한 뒤 바꿔 주세요"
                                : "마감한 뒤에 상을 고를 수 있어요");
            }
            // 숨긴 설계도는 발표해도 수상작에 안 보여요. 상 빼기(null)는 그대로 돼요
            if (award != null && contests.isHiddenEntry(id, recipeId)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "숨긴 설계도에는 상을 줄 수 없어요. 먼저 되살려 주세요");
            }
            // 회차를 잠근 채로 봐서, 동시에 줘도 1등은 하나예요
            if (FIRST.equals(award) && contests.hasOtherAward(id, recipeId, FIRST)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "1등은 한 작품에만 줄 수 있어요. 먼저 준 1등을 빼 주세요. 동점이면 상 이름을 '공동 1등'으로 써 주세요");
            }
            if (!contests.setAward(id, recipeId, award, order)) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "이 콘테스트의 참가작이 아니에요");
            }
        });
    }

    public void announce(long adminId, long id, boolean on) {
        admins.requireAdmin(adminId);
        tx.executeWithoutResult(status -> {
            Head c = require(id, true);
            if (on) {
                if (ContestRepository.ANNOUNCED.equals(c.status())) {
                    return; // 이미 발표했어요
                }
                if (!ContestRepository.JUDGING.equals(c.status())) {
                    throw new BusinessException(ErrorCode.COMMUNITY_CONTEST_CLOSED, "마감한 뒤에 발표할 수 있어요");
                }
                if (!contests.hasAwards(id)) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT, "수상작을 먼저 골라 주세요 (숨긴 설계도는 수상작으로 안 보여요)");
                }
            }
            contests.announce(id, on);
            if (on) {
                notifications.announced(adminId, id);
            } else {
                notifications.announceCanceled(id);
            }
        });
    }

    // ── 칸 검사 ──

    private record Clean(String title, String description, Instant startsAt, Instant endsAt, Instant voteEndsAt) {
    }

    private static Clean clean(ContestForm form, boolean hasVote) {
        Checks c = new Checks();
        if (form == null) {
            c.add("title", "제목을 써 주세요");
            c.throwIfAny();
        }
        c.text("title", form.title(), TITLE_MAX);
        c.singleLine("title", form.title());
        c.text("description", form.description(), DESCRIPTION_MAX);
        String title = Checks.line(form.title());
        String description = Checks.block(form.description());
        if (title == null) {
            c.add("title", "제목을 써 주세요");
        }
        // DB 는 마이크로초까지 저장해요. 먼저 맞춰 두고 견줘야 저장할 때 같은 시각이 되지 않아요
        Instant startsAt = micros(form.startsAt());
        Instant endsAt = micros(form.endsAt());
        Instant voteEndsAt = micros(form.voteEndsAt());
        if (startsAt == null) {
            c.add("startsAt", "시작 시각을 정해 주세요");
        }
        if (endsAt == null) {
            c.add("endsAt", "마감 시각을 정해 주세요");
        }
        if (startsAt != null && endsAt != null && !endsAt.isAfter(startsAt)) {
            c.add("endsAt", "마감은 시작보다 뒤여야 해요");
        }
        if (!hasVote && voteEndsAt != null) {
            c.add("voteEndsAt", "운영자가 고르는 옛 콘테스트에는 투표 기간을 넣을 수 없어요");
        } else if (hasVote && voteEndsAt == null) {
            c.add("voteEndsAt", "투표가 끝나는 시각을 정해 주세요");
        } else if (voteEndsAt != null && endsAt != null && !voteEndsAt.isAfter(endsAt)) {
            c.add("voteEndsAt", "투표는 마감보다 뒤에 끝나야 해요");
        }
        c.throwIfAny();
        return new Clean(title, description == null ? "" : description, startsAt, endsAt, voteEndsAt);
    }

    private static Instant micros(Instant at) {
        return at == null ? null : at.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }
}
