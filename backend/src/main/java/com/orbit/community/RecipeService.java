package com.orbit.community;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse.FieldErrorDetail;
import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.CardPage;
import com.orbit.community.CommunityDtos.Created;
import com.orbit.community.CommunityDtos.Recipe;
import com.orbit.community.CommunityDtos.RecipeForm;
import com.orbit.community.CommunityDtos.RoleForm;
import com.orbit.community.CommunityDtos.Setup;
import com.orbit.community.CommunityDtos.Toggle;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.RecipeRepository.Head;
import com.orbit.community.RecipeRepository.Lock;
import com.orbit.community.RecipeRepository.Row;

@Service
public class RecipeService {

    private static final int MAX_PAGE = 10000;
    private static final int MAX_QUERY = 100;

    private final RecipeRepository recipes;
    private final ImageRepository images;
    private final ResultImageRepository resultImages;
    private final ProfileService profiles;
    private final CommunityLimits limits;
    private final StorageService storage;
    private final TransactionTemplate tx;
    private final TransactionTemplate read;
    private final CommunityAdmins admins;
    private final ContestRepository contests;
    private final FollowRepository follows;
    private final CommunityNotificationService notifications;

    public RecipeService(RecipeRepository recipes, ImageRepository images, ResultImageRepository resultImages,
                         ProfileService profiles, CommunityLimits limits, StorageService storage, TransactionTemplate tx,
                         CommunityAdmins admins, ContestRepository contests, FollowRepository follows,
                         CommunityNotificationService notifications) {
        this.notifications = notifications;
        this.follows = follows;
        this.admins = admins;
        this.contests = contests;
        this.recipes = recipes;
        this.images = images;
        this.resultImages = resultImages;
        this.profiles = profiles;
        this.limits = limits;
        this.storage = storage;
        this.tx = tx;
        read = new TransactionTemplate(tx.getTransactionManager());
        read.setReadOnly(true);
        // 숨김 확인과 그 뒤의 읽기가 같은 시점을 보게 해요 (그 사이에 숨기거나 고친 내용이 섞이지 않게)
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 볼 수 없으면 404 */
    Head require(long id, Long userId, Lock lock) {
        return recipes.visible(id, userId, lock).orElseThrow(RecipeService::notFound);
    }

    /** 읽기용: 운영자는 숨긴 글도 읽어요. 쓰기에는 쓰지 않아요 */
    Head requireReadable(long id, Long userId) {
        return requireReadable(id, userId, admins.isAdmin(userId));
    }

    private Head requireReadable(long id, Long userId, boolean admin) {
        return recipes.visible(id, userId, admin, Lock.NONE).orElseThrow(RecipeService::notFound);
    }

    /** 볼 수 없으면 404, 남의 글이면 403 */
    private Head requireMine(long id, long userId, Lock lock) {
        Head head = require(id, userId, lock);
        if (head.authorId() != userId) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return head;
    }

    static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "없는 설계도예요");
    }

    // ── 읽기 ──

    public CardPage list(Long userId, String q, String tool, String category, String sort, boolean multi, int page) {
        Checks c = new Checks();
        c.text("q", q, MAX_QUERY);
        c.text("tool", tool, 40);
        String cat = Checks.line(category);
        if (cat != null && !RecipeForms.CATEGORIES.contains(cat)) {
            c.add("category", "고를 수 없는 값이에요");
        }
        checkPage(c, page);
        c.throwIfAny();
        var found = recipes.list(userId, Checks.line(q), Checks.line(tool), cat, sort, multi, page);
        return new CardPage(found.items(), found.hasNext());
    }

    public CardPage mine(long userId, int page) {
        Checks c = new Checks();
        checkPage(c, page);
        c.throwIfAny();
        var found = recipes.mine(userId, page);
        return new CardPage(found.items(), found.hasNext());
    }

    public CardPage saved(long userId, int page) {
        Checks c = new Checks();
        checkPage(c, page);
        c.throwIfAny();
        var found = recipes.saved(userId, page);
        return new CardPage(found.items(), found.hasNext());
    }

    private static void checkPage(Checks c, int page) {
        if (page < 0 || page > MAX_PAGE) {
            c.add("page", "0에서 " + MAX_PAGE + " 사이여야 해요");
        }
    }

    public Recipe get(long id, Long userId) {
        boolean admin = admins.isAdmin(userId);
        return read.execute(status -> get(id, userId, admin));
    }

    private Recipe get(long id, Long userId, boolean admin) {
        requireReadable(id, userId, admin);
        Row r = recipes.find(id, userId).orElseThrow(RecipeService::notFound);
        boolean mine = userId != null && userId == r.authorId();
        var prompts = recipes.prompts(id);
        var setupRows = recipes.setups(id);
        // 거절되지 않은 설정이 있으면 마지막에 확인 항목을 더해요.
        boolean hasSetups = setupRows.stream().anyMatch(s -> !"REJECTED".equals(s.review()));
        int checkCount = FollowCards.count(r.workflow(), prompts.size(), hasSetups);
        return new Recipe(id, r.title(), r.category(), r.siteUrl(), r.repoUrl(), new Author(r.nickname(), r.avatar()), r.tools(), r.models(),
                r.stacks(), r.effort(), r.plan(), r.costNote(), r.durationNote(), r.promptCount(), r.experience(),
                r.workflow(), r.deployNote(), r.envNames(), r.stuckNote(), r.stuckBad(), r.stuckFixed(),
                prompts, recipes.roles(id), setups(setupRows, admin || mine), images.of(id), r.likeCount(), r.saveCount(),
                r.commentCount(), r.liked(), r.saved(), mine, r.hidden(),
                r.createdAt(), r.updatedAt(), contests.ofRecipe(id), checkCount, follows.followerCount(id));
    }

    /** 작성자 · 운영자 말고는 확인 전(PENDING) · 거절(REJECTED) 칸의 내용 · 링크 · 출처 · 이유를 가려요 */
    private List<Setup> setups(List<RecipeRepository.SetupRow> rows, boolean seeAll) {
        return rows.stream().map(s -> {
            boolean waiting = "PENDING".equals(s.review()) || "REJECTED".equals(s.review());
            if (seeAll || !waiting) {
                return new Setup(s.kind(), s.name(), s.note(), s.content(), s.url(), s.source(), s.review(),
                        s.reason());
            }
            return new Setup(s.kind(), s.name(), s.note(), null, null, null, s.review(), null);
        }).toList();
    }

    // ── 비밀 키 ──

    /** 올리기 화면의 미리 검사. 필수 칸은 안 봐요 */
    public List<SecretScan.Finding> checkSecrets(long userId, RecipeForm form) {
        limits.count(Action.SECRET_CHECK, userId);
        RecipeForms.checkLimits(form);
        return scanForm(form);
    }

    private static List<SecretScan.Finding> scanForm(RecipeForm form) {
        var texts = RecipeForms.scanFields(form);
        var found = new ArrayList<>(SecretScan.scan(texts));
        found.sort(java.util.Comparator.comparing(SecretScan.Finding::level));
        found.addAll(PersonalScan.scan(texts));
        return found.stream().limit(SecretScan.MAX_FINDINGS).toList();
    }

    /** 확실한 키가 있으면 저장하지 않아요. 키 값은 알려 주지 않아요 */
    static void blockSecrets(List<SecretScan.Text> texts) {
        blockFound(SecretScan.scan(texts));
    }

    private static void blockFound(List<SecretScan.Finding> found) {
        List<FieldErrorDetail> fields = new ArrayList<>();
        for (SecretScan.Finding f : found) {
            if (f.level() == SecretScan.Level.BLOCK) {
                fields.add(new FieldErrorDetail(f.field(),
                        f.line() + "번째 줄에 " + f.kind() + "(으)로 보이는 값이 있어요. 지우고 다시 올려 주세요"));
            }
        }
        if (!fields.isEmpty()) {
            throw new CommunityException(ErrorCode.COMMUNITY_SECRET_FOUND, fields);
        }
    }

    // ── 쓰기 ──

    private static RecipeForm prepare(RecipeForm form, boolean needCategory) {
        RecipeForms.checkLimits(form);
        checkUnsure(form, scanForm(form));
        return RecipeForms.clean(form, needCategory);
    }

    /** 확실한 키는 체크해도 막고, 애매한 값은 모두 확인했을 때만 통과해요 (검사는 한 번만) */
    private static void checkUnsure(RecipeForm form, List<SecretScan.Finding> found) {
        blockFound(found);
        List<SecretScan.Finding> warns = found.stream().filter(f -> f.level() == SecretScan.Level.WARN).toList();
        if (warns.isEmpty()) {
            return;
        }
        if (warns.size() >= SecretScan.MAX_FINDINGS) {
            throw new CommunityException(ErrorCode.COMMUNITY_SECRET_UNSURE, List.of(new FieldErrorDetail(
                    warns.getFirst().field(), "애매한 값이 너무 많아요. 나눠서 올리거나 줄여 주세요")));
        }
        Set<String> confirmed = new HashSet<>(form.confirmedWarnings() == null ? List.of() : form.confirmedWarnings());
        List<FieldErrorDetail> fields = new ArrayList<>();
        for (SecretScan.Finding f : warns) {
            if (!confirmed.contains(f.field() + ":" + f.line())) {
                String what = PersonalScan.personal(f.kind()) ? f.kind() + "로 보이는" : "비밀번호나 키일 수 있는";
                fields.add(new FieldErrorDetail(f.field(), f.line() + "번째 줄에 " + what + " 값이 있어요"));
            }
        }
        if (!fields.isEmpty()) {
            throw new CommunityException(ErrorCode.COMMUNITY_SECRET_UNSURE, fields);
        }
    }

    public Created create(long userId, RecipeForm form) {
        RecipeForm f = prepare(form, true);
        profiles.requireNickname(userId);
        limits.count(Action.CREATE, userId);
        return tx.execute(status -> {
            profiles.lockActive(userId); // 탈퇴와 겹치면 "탈퇴회원" 이름으로 올라가지 않게 해요
            long id = recipes.insert(userId, f);
            recipes.replaceItems(id, f);
            attach(id, userId, f.imageTokens());
            // 팔로워의 회원 행을 잠그는 시간이 짧게 맨 끝에 해요
            notifications.published(userId, id);
            return new Created(id);
        });
    }

    static void checkBase(java.time.Instant base, java.time.Instant current) {
        if (base != null && !base.equals(current)) {
            throw new BusinessException(ErrorCode.COMMUNITY_EDIT_CONFLICT);
        }
    }

    public Created update(long userId, long id, RecipeForm form) {
        Head original = requireMine(id, userId, Lock.NONE);
        checkBase(form.baseUpdatedAt(), original.updatedAt());
        // roles 칸이 없는 요청은 있던 역할을 그대로 두고, 그 역할의 도구 · 모델도 다시 합쳐요
        List<RoleForm> kept = form.roles() == null ? keptRoles(id) : null;
        RecipeForm first = prepare(kept == null ? form : form.withRoles(kept), false);
        limits.count(Action.UPDATE, userId);
        return tx.execute(status -> {
            Head head = requireMine(id, userId, Lock.UPDATE);
            checkBase(first.baseUpdatedAt(), head.updatedAt());
            RecipeForm f = first;
            if (kept != null) {
                // 잠근 뒤 다시 읽어서, 그 사이 역할이 바뀌었으면 새로 합쳐요 (저장과 같은 트랜잭션)
                List<RoleForm> now = keptRoles(id);
                if (!now.equals(kept)) {
                    f = prepare(form.withRoles(now), false);
                }
            }
            if (Checks.line(head.siteUrl()) != null && Checks.line(f.siteUrl()) == null
                    && contests.inUnannouncedVote(id)) {
                throw CommunityException.invalid("siteUrl",
                        "투표가 있는 콘테스트에 낸 설계도라 사이트 주소를 지울 수 없어요. 마감 전이면 콘테스트에서 먼저 빼 주세요");
            }
            recipes.update(id, f);
            recipes.replaceItems(id, f);
            List<String> removed = new ArrayList<>();
            for (String token : images.tokensOf(id)) {
                if (!f.imageTokens().contains(token)) {
                    removed.addAll(images.remove(id, token));
                }
            }
            attach(id, userId, f.imageTokens());
            AfterCommit.run(() -> removed.forEach(storage::deleteQuietly));
            return new Created(id);
        });
    }

    private List<RoleForm> keptRoles(long id) {
        return recipes.roles(id).stream()
                .map(r -> new RoleForm(r.role(), r.tool(), r.model(), r.effort(), r.note())).toList();
    }

    /** 잠그는 순서가 늘 같게 token 순서로 붙여요 (동시에 붙여도 서로 기다리다 멈추지 않게) */
    private void attach(long recipeId, long userId, List<String> tokens) {
        for (String token : tokens.stream().sorted().toList()) {
            if (!images.attach(recipeId, tokens.indexOf(token) + 1, token, userId)) {
                throw CommunityException.invalid("imageTokens", "쓸 수 없는 사진이 있어요. 사진을 다시 올려 주세요");
            }
        }
    }

    public void delete(long userId, long id) {
        tx.executeWithoutResult(status -> {
            requireMine(id, userId, Lock.UPDATE);
            List<String> keys = new ArrayList<>(images.storageKeysOf(id));
            keys.addAll(resultImages.storageKeysOfRecipe(id));
            recipes.delete(id);
            AfterCommit.run(() -> keys.forEach(storage::deleteQuietly));
        });
    }

    // ── 좋아요·저장 ──

    public Toggle like(long userId, long id, boolean on) {
        Head head = require(id, userId, Lock.NONE);
        // 취소는 내 글이어도 돼요 (예전에 눌러 둔 것을 지울 수 있게)
        if (on && head.authorId() == userId) {
            throw CommunityException.invalid("like", "내 설계도에는 좋아요를 누를 수 없어요");
        }
        writeOrNotFound(() -> recipes.like(id, userId, on));
        return new Toggle(on, recipes.likeCount(id));
    }

    public Toggle save(long userId, long id, boolean on) {
        toggle(userId, id, () -> recipes.save(id, userId, on));
        return new Toggle(on, recipes.saveCount(id));
    }

    private void toggle(long userId, long id, Runnable write) {
        require(id, userId, Lock.NONE);
        writeOrNotFound(write);
    }

    private void writeOrNotFound(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException e) {
            // 확인한 뒤에 레시피가 지워졌어요 (외래 키)
            throw notFound();
        }
    }
}
