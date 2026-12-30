package com.orbit.community;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Author;
import com.orbit.community.CommunityDtos.Image;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.community.RecipeRepository.Head;
import com.orbit.community.RecipeRepository.Lock;
import com.orbit.community.ResultDtos.Result;
import com.orbit.community.ResultDtos.ResultForm;
import com.orbit.community.ResultDtos.ResultPage;

/** "이 설계도로 만들었어요": 설계도를 발사한 사람이 올린 결과물 */
@Service
public class ResultService {

    static final int MAX_URL = 500;
    static final int MAX_NOTE = 100;
    static final int MAX_IMAGES = 5;
    static final int MAX_NAMES = 10;
    private static final int MAX_PAGE = 10000;

    private final ResultRepository results;
    private final ResultImageRepository images;
    private final StorageService storage;
    private final RecipeService recipes;
    private final ProfileService profiles;
    private final CommunityLimits limits;
    private final CommunityAdmins admins;
    private final TransactionTemplate tx;

    private final CommunityNotificationService notifications;

    public ResultService(ResultRepository results, ResultImageRepository images, StorageService storage,
                         RecipeService recipes, ProfileService profiles, CommunityLimits limits, CommunityAdmins admins, TransactionTemplate tx,
                         CommunityNotificationService notifications) {
        this.notifications = notifications;
        this.results = results;
        this.images = images;
        this.storage = storage;
        this.recipes = recipes;
        this.profiles = profiles;
        this.limits = limits;
        this.admins = admins;
        this.tx = tx;
    }

    static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "없는 결과물이에요");
    }

    // ── 읽기 ──

    public ResultPage list(long recipeId, Long userId, int page) {
        if (page < 0 || page > MAX_PAGE) {
            throw CommunityException.invalid("page", "0에서 " + MAX_PAGE + " 사이여야 해요");
        }
        Head head = recipes.requireReadable(recipeId, userId);
        boolean admin = admins.isAdmin(userId);
        List<ResultRepository.Row> rows = results.page(recipeId, admin, page);
        boolean hasNext = rows.size() > ResultRepository.PAGE_SIZE;
        List<ResultRepository.Row> shown = hasNext ? rows.subList(0, ResultRepository.PAGE_SIZE) : rows;
        Optional<ResultRepository.Row> mine = userId == null ? Optional.empty() : results.findMine(recipeId, userId);
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        shown.forEach(r -> ids.add(r.id()));
        mine.ifPresent(r -> ids.add(r.id()));
        Map<Long, List<Image>> photos = images.of(ids);
        List<Result> items = new ArrayList<>();
        for (ResultRepository.Row row : shown) {
            items.add(view(row, photos, userId));
        }
        Result mineView = mine.filter(r -> !r.deleted()).map(r -> view(r, photos, userId)).orElse(null);
        boolean canAdd = userId != null && !head.hidden() && head.authorId() != userId && mine.isEmpty()
                && results.followed(recipeId, userId);
        return new ResultPage(List.copyOf(items), hasNext, results.total(recipeId, admin), mineView, canAdd);
    }

    /** 숨긴 줄은 쓴 사람과 운영자만 받아요 (목록에서 이미 걸렀어요). 숨긴 것의 사진은 열리지 않아서 안 담아요 */
    private static Result view(ResultRepository.Row row, Map<Long, List<Image>> photos, Long userId) {
        boolean mine = userId != null && userId == row.authorId();
        return new Result(row.id(), new Author(row.nickname(), row.avatar()), row.siteUrl(), row.note(),
                row.hidden() ? List.of() : List.copyOf(photos.getOrDefault(row.id(), List.of())), row.tools(),
                row.models(), row.effort(), row.createdAt(), mine, row.hidden(), mine ? row.updatedAt() : null);
    }

    // ── 올리기 · 고치기 ──

    public Result save(long userId, long recipeId, ResultForm form) {
        String siteUrl = form == null ? null : form.siteUrl();
        String rawNote = form == null ? null : form.note();
        Checks c = new Checks();
        c.text("siteUrl", siteUrl, MAX_URL);
        c.text("note", rawNote, MAX_NOTE);
        c.singleLine("siteUrl", siteUrl);
        c.singleLine("note", rawNote);
        List<String> tokens = tokens(c, form == null ? null : form.imageTokens());
        List<String> tools = names(c, "tools", form == null ? null : form.tools());
        List<String> models = names(c, "models", form == null ? null : form.models());
        String rawEffort = form == null ? null : form.effort();
        c.text("effort", rawEffort, 20);
        c.throwIfAny();
        String effort = RecipeForms.choice(c, "effort", rawEffort, RecipeForms.EFFORTS);
        String url = Checks.line(siteUrl);
        String note = Checks.line(rawNote);
        if (url == null) {
            c.add("siteUrl", "사이트 주소를 써 주세요");
        } else if (!RecipeForms.isLink(url)) {
            c.add("siteUrl", "http:// 또는 https:// 로 시작하는 주소를 써 주세요");
        }
        if (note == null) {
            c.add("note", "한 줄 소개를 써 주세요");
        }
        if (tools.isEmpty()) {
            c.add("tools", "사용한 도구를 하나 이상 골라 주세요");
        }
        if (models.isEmpty()) {
            c.add("models", "사용 모델을 하나 이상 골라 주세요");
        }
        if (effort == null) {
            c.add("effort", "생각 깊이를 골라 주세요");
        }
        c.throwIfAny();
        List<SecretScan.Text> texts = new ArrayList<>(List.of(new SecretScan.Text("siteUrl", url),
                new SecretScan.Text("note", note)));
        tools.forEach(t -> texts.add(new SecretScan.Text("tools", t)));
        models.forEach(m -> texts.add(new SecretScan.Text("models", m)));
        RecipeService.blockSecrets(texts);

        Head head = recipes.require(recipeId, userId, Lock.NONE);
        checkCanSave(head, userId, results.findMine(recipeId, userId), form);
        profiles.requireNickname(userId);
        // 거절된 요청은 세지 않게 검사 뒤에 세요
        limits.count(Action.RESULT, userId);
        long id = tx.execute(status -> {
            // 설계도를 잠가서, 그 사이 지워졌거나 숨겨졌으면 다시 걸러요
            Head locked = recipes.require(recipeId, userId, Lock.COMMENT);
            Optional<ResultRepository.Row> before = results.lockForSave(recipeId, userId);
            checkCanSave(locked, userId, before, form);
            profiles.lockActive(userId);
            long saved = results.upsert(recipeId, userId, url, note, tools, models, effort)
                    .orElseThrow(ResultService::hiddenByAdmin);
            // 새로 올렸을 때만 알려요 (고치기는 알리지 않아요)
            if (before.isEmpty()) {
                notifications.result(userId, locked.authorId(), recipeId, saved);
            }
            if (tokens != null) {
                List<String> removed = images.removeExcept(saved, tokens);
                attach(saved, userId, tokens);
                AfterCommit.run(() -> removed.forEach(storage::deleteQuietly));
            }
            return saved;
        });
        return view(results.find(id).orElseThrow(ResultService::notFound), images.of(List.of(id)), userId);
    }

    /** 도구 · 모델 이름. 대소문자만 다른 것은 하나로, 빈 이름은 빼요. null 이면 빈 목록 */
    private static List<String> names(Checks c, String field, List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        RecipeForms.names(c, field, raw, MAX_NAMES);
        raw.stream().limit(MAX_NAMES).forEach(v -> c.singleLine(field, v));
        return RecipeForms.dedupe(raw);
    }

    /** 겹친 것은 하나로. null 이면 null (있던 사진을 그대로 둬요) */
    private static List<String> tokens(Checks c, List<String> raw) {
        if (raw == null) {
            return null;
        }
        if (raw.size() > MAX_IMAGES) {
            c.add("imageTokens", "사진은 " + MAX_IMAGES + "장까지 올릴 수 있어요");
            return null;
        }
        if (raw.stream().anyMatch(t -> t == null || !Checks.storable(t))) {
            c.add("imageTokens", "사진을 다시 골라 주세요");
            return null;
        }
        return List.copyOf(new LinkedHashSet<>(raw));
    }

    /** 잠그는 순서가 늘 같게 token 순서로 붙여요 (설계도 사진과 같아요) */
    private void attach(long resultId, long userId, List<String> tokens) {
        for (String token : tokens.stream().sorted().toList()) {
            if (!images.attach(resultId, tokens.indexOf(token) + 1, token, userId)) {
                throw CommunityException.invalid("imageTokens", "쓸 수 없는 사진이 있어요. 사진을 다시 올려 주세요");
            }
        }
    }

    private void checkCanSave(Head head, long userId, Optional<ResultRepository.Row> mine, ResultForm form) {
        if (head.hidden()) {
            throw RecipeService.notFound();
        }
        if (head.authorId() == userId) {
            throw CommunityException.invalid("recipe", "내 설계도에는 결과물을 올릴 수 없어요");
        }
        if (!results.followed(head.id(), userId)) {
            throw CommunityException.invalid("recipe", "이 설계도를 발사한 뒤에 올릴 수 있어요");
        }
        if (mine.isPresent() && mine.get().deleted()) {
            throw CommunityException.invalid("recipe", "운영자가 숨긴 결과물이라 다시 올릴 수 없어요");
        }
        if (mine.isPresent() && mine.get().hidden()) {
            throw hiddenByAdmin();
        }
        // 새로 올리는 창(기준 시각 없음)인데 이미 있으면, 다른 창에서 먼저 올린 글과 사진을 덮지 않게 막아요
        if (form.baseUpdatedAt() == null && mine.isPresent()) {
            throw new BusinessException(ErrorCode.COMMUNITY_EDIT_CONFLICT);
        }
        RecipeService.checkBase(form.baseUpdatedAt(), mine.map(ResultRepository.Row::updatedAt).orElse(null));
    }

    private static CommunityException hiddenByAdmin() {
        return CommunityException.invalid("recipe", "운영자가 숨긴 결과물은 수정할 수 없어요. 삭제만 할 수 있어요");
    }

    // ── 지우기 ──

    /**
     * 안 숨긴 것은 줄을 지우고, 숨긴 것은 지운 때만 남겨요 (다시 올리기를 막으려고). 사진은 둘 다 지워요.
     *
     * @param resultId 화면에서 보고 지운 결과물. 그 사이 지우고 새로 올렸으면 새것은 안 지우고 404. 예전 화면은 안 보내요(null)
     */
    public void delete(long userId, long recipeId, Long resultId) {
        tx.executeWithoutResult(status -> {
            ResultRepository.Row row = results.lockMine(recipeId, userId)
                    .filter(r -> resultId == null || r.id() == resultId)
                    .orElseThrow(ResultService::notFound);
            List<String> removed = images.removeExcept(row.id(), List.of());
            AfterCommit.run(() -> removed.forEach(storage::deleteQuietly));
            if (row.hidden()) {
                results.markDeleted(row.id());
            } else {
                results.delete(row.id());
            }
        });
    }
}
