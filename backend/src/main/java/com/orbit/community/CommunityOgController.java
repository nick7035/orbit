package com.orbit.community;

import java.time.Duration;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;

/**
 * 링크 미리보기(카톡·디스코드 등)용 HTML. nginx 가 링크 읽는 프로그램의 요청만 여기로 넘겨요.
 * 로그인 없음. 숨김 · 삭제 · 없는 글은 모두 같은 "없는 글" 미리보기예요.
 */
@Hidden
@RestController
@RequestMapping("/api/community/og")
public class CommunityOgController {

    private static final MediaType HTML = new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8);

    private final RecipeRepository recipes;
    private final OgPage page;

    public CommunityOgController(RecipeRepository recipes, OgPage page) {
        this.recipes = recipes;
        this.page = page;
    }

    @GetMapping
    public ResponseEntity<String> home(HttpServletRequest request) {
        return respond(page.home(page.origin(request)), true);
    }

    /** id 는 문자열로 받아요. 숫자가 아니거나 0 이하이면 400 이 아니라 "없는 글" 이에요 */
    @GetMapping("/recipes/{id}")
    public ResponseEntity<String> recipe(@PathVariable String id, HttpServletRequest request) {
        String origin = page.origin(request);
        Optional<RecipeRepository.OgRow> row = parse(id).flatMap(recipes::findOg);
        return row.map(r -> respond(page.recipe(origin, r), true))
                .orElseGet(() -> respond(page.missing(origin), false));
    }

    private static Optional<Long> parse(String id) {
        try {
            long value = Long.parseLong(id);
            return value > 0 ? Optional.of(value) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static ResponseEntity<String> respond(String body, boolean cacheable) {
        return ResponseEntity.ok()
                .contentType(HTML)
                .header("Content-Security-Policy",
                        "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.VARY, "User-Agent")
                .cacheControl(cacheable ? CacheControl.maxAge(Duration.ofSeconds(300)).cachePublic()
                        : CacheControl.noStore())
                .body(body);
    }
}
