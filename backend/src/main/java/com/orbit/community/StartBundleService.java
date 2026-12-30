package com.orbit.community;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.ClientAddress;
import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.Prompt;
import com.orbit.community.CommunityDtos.Role;
import com.orbit.community.FollowDtos.SkippedSetup;
import com.orbit.community.FollowDtos.StartBundle;
import com.orbit.community.FollowDtos.StartFile;
import com.orbit.community.RecipeRepository.Row;
import com.orbit.community.RecipeRepository.SetupRow;

/**
 * "AI로 바로 시작" 묶음. 로그인 없이 주는 것이라 상세 화면에 이미 있는 내용을 발사와 같은 규칙으로 걸러서만 줘요.
 * 설계: docs/커뮤니티-AI로-바로-시작-설계.md 5-1
 */
@Service
class StartBundleService {

    private static final long WAIT_SECONDS = 3;

    private final RecipeRepository recipes;
    private final OgPage og;
    private final TransactionTemplate read;
    private final int perMinute;
    private final SlidingWindow window = new SlidingWindow(Duration.ofMinutes(1), 50_000);
    /** 비밀 키 검사가 CPU 를 오래 써서 서버 전체에서 한 번에 하나만 해요 (운영 서버는 CPU 2개) */
    final Semaphore slot = new Semaphore(1, true);

    StartBundleService(RecipeRepository recipes, OgPage og, PlatformTransactionManager manager,
                       @Value("${orbit.community.start-per-minute:20}") int perMinute) {
        this.recipes = recipes;
        this.og = og;
        this.perMinute = perMinute;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        // 숨김 확인과 그 뒤의 읽기가 같은 시점을 보게 해요 (그 사이에 고친 내용이 섞이지 않게)
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 검사에 쓸 원문 */
    private record Source(Row row, List<Prompt> prompts, List<SetupRow> setups, List<Role> roles) {
    }

    StartBundle bundle(long recipeId, HttpServletRequest request, HttpServletResponse response) {
        // 승인이 취소되면 다음 요청부터 바로 빠져야 해요
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (perMinute > 0 && !window.tryAcquire(ClientAddress.key(request.getRemoteAddr()), perMinute)) {
            throw limited(response, "60");
        }
        // 자리를 기다리는 동안에는 DB 연결을 잡지 않아요
        acquire(response);
        try {
            return build(recipeId);
        } finally {
            slot.release();
        }
    }

    private void acquire(HttpServletResponse response) {
        try {
            if (slot.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw limited(response, "5");
    }

    private static BusinessException limited(HttpServletResponse response, String retryAfter) {
        response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter);
        return new BusinessException(ErrorCode.COMMUNITY_RATE_LIMITED);
    }

    private StartBundle build(long recipeId) {
        Source source = read.execute(status -> {
            // find 는 숨김을 보지 않아요. 숨긴 것은 작성자 · 운영자에게도 주지 않아요
            Row row = recipes.find(recipeId, null).filter(r -> !r.hidden()).orElseThrow(RecipeService::notFound);
            return new Source(row, recipes.prompts(recipeId), recipes.setups(recipeId), recipes.roles(recipeId));
        });
        FollowSafe.Safe safe = FollowSafe.of(recipeId, source.row(), source.prompts(), source.setups(), source.roles());
        String url = FollowService.blueprintUrl(og, recipeId);
        FollowFiles.Built built = FollowFiles.build(safe, url);
        List<StartFile> files = built.files().stream()
                .map(f -> new StartFile(f.kind().name(), f.name(), f.text(), f.caution())).toList();
        List<SkippedSetup> skipped = safe.setups().stream().filter(s -> s.skip() != null)
                .map(s -> new SkippedSetup(s.name(), s.skip().name())).toList();
        return new StartBundle(recipeId, safe.title(), built.folderName(), url, files, skipped, safe.skippedPrompts());
    }
}
