package com.orbit.community;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.RecipeForm;
import com.orbit.community.CommunityDtos.SetupForm;
import com.orbit.community.SecretScan.Text;

@Service
public class CommunityAiCheckService {
    private static final Logger log = LoggerFactory.getLogger(CommunityAiCheckService.class);
    private static final Result SKIPPED = new Result("SKIPPED", false, List.of());
    private final Set<Long> active = ConcurrentHashMap.newKeySet();
    private final boolean enabled;
    private final CommunityLimits limits;
    private final AiRateLimiter rate;
    private final AiClient client;

    public CommunityAiCheckService(@Value("${orbit.community.ai-check:true}") boolean enabled, CommunityLimits limits,
                                   AiRateLimiter rate, AiClient client) {
        this.enabled = enabled;
        this.limits = limits;
        this.rate = rate;
        this.client = client;
    }

    boolean enabled() {
        return enabled;
    }

    record Item(String field, String text) {}
    record Request(List<Item> items) {}
    record Raw(String field, String kind, String quote, String message) {}
    record Reply(List<Raw> findings, String model) {}
    record Advice(String level, String summary, List<Raw> points) {}
    public record Finding(String field, int line, String kind, String quote, String message) {}
    public record Result(String status, boolean partial, List<Finding> findings) {}
    public record Point(String field, int line, String quote, String message) {}
    public record Opinion(String level, String summary, List<Point> points) {}

    public Result check(long userId, RecipeForm form) {
        if (!enabled) {
            return SKIPPED;
        }
        limits.count(CommunityLimits.Action.AI_CHECK, userId);
        RecipeForms.checkLimits(form);
        var fields = RecipeForms.scanFields(form);
        RecipeService.blockSecrets(fields);
        List<Item> items = new ArrayList<>();
        int room = 60000;
        boolean partial = false;
        for (Text field : fields.stream().sorted(Comparator.comparingInt(t -> priority(t.field()))).toList()) {
            String name = field.field();
            if (PersonalScan.link(name) || name.startsWith("tools[") || name.startsWith("models[")
                    || name.startsWith("stacks[")) {
                continue;
            }
            String text = mask(field.value());
            if (empty(text)) {
                continue;
            }
            if (text.length() > room) {
                partial = true;
                int end = text.lastIndexOf('\n', room);
                if (end > 0 && !empty(text.substring(0, end))) {
                    items.add(new Item(name, text.substring(0, end)));
                }
                break;
            }
            items.add(new Item(name, text));
            room -= text.length();
        }
        if (items.isEmpty()) {
            return new Result("DONE", partial, List.of());
        }
        if (!active.add(userId)) {
            return SKIPPED;
        }
        try {
            rate.check("community-check", userId, 20);
            Reply reply = client.postShort("/community/check", new Request(items), Reply.class);
            if (reply == null || reply.model() == null || reply.model().isBlank() || reply.findings() == null) {
                throw new IllegalArgumentException();
            }
            return new Result("DONE", partial, verify(items, reply.findings(), true));
        } catch (RuntimeException e) {
            log.warn("community-check: {}", reason(e));
            return SKIPPED;
        } finally {
            active.remove(userId);
        }
    }

    Opinion opinion(long adminId, SetupForm setup) {
        var fields = List.of(new Text("name", setup.name()), new Text("note", setup.note()),
                new Text("content", setup.content()), new Text("url", setup.url()), new Text("source", setup.source()));
        RecipeService.blockSecrets(fields);
        try {
            rate.check("community-opinion", adminId, 60);
            var items = fields.stream().filter(t -> t.value() != null)
                    .map(t -> new Item(t.field(), mask(t.value()))).toList();
            Advice reply = client.postShort("/community/setup-opinion", new Request(items), Advice.class);
            if (reply == null || reply.level() == null || !Set.of("LOW", "CAUTION", "HIGH").contains(reply.level())
                    || reply.points() == null || reply.summary() == null) {
                throw new IllegalArgumentException();
            }
            String summary = clean(reply.summary(), 300);
            if (summary.isEmpty()) {
                throw new IllegalArgumentException();
            }
            var points = verify(items, reply.points(), false).stream()
                    .map(f -> new Point(f.field(), f.line(), f.quote(), f.message())).toList();
            return new Opinion(reply.level(), summary, points);
        } catch (RuntimeException e) {
            log.warn("community-opinion: {}", reason(e));
            if (e instanceof BusinessException b && b.getErrorCode() == ErrorCode.AI_RATE_LIMITED) {
                throw b;
            }
            throw new BusinessException(ErrorCode.AI_FAILED, "AI 의견을 불러오지 못했어요. 잠시 후 다시 시도해 주세요");
        }
    }

    private static String reason(RuntimeException e) {
        if (e instanceof BusinessException b) {
            return switch (b.getErrorCode()) {
                case AI_RATE_LIMITED -> "rate_limited";
                case AI_SERVER_UNAVAILABLE -> "unavailable";
                default -> "failed";
            };
        }
        if (e instanceof RestClientResponseException response) {
            return "http_" + response.getStatusCode().value();
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.http.HttpTimeoutException || cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.util.concurrent.TimeoutException) {
                return "timeout";
            }
        }
        if (e instanceof ResourceAccessException) {
            return "unavailable";
        }
        return e instanceof RestClientException || e instanceof IllegalArgumentException ? "bad_reply" : "failed";
    }

    private static int priority(String field) {
        return field.startsWith("prompts[") ? 2 : field.startsWith("setups[") ? 1 : 0;
    }

    private static String mask(String value) {
        String raw = value.replace("\r\n", "\n").replace('\r', '\n');
        String text = PersonalScan.mask(SecretScan.maskLines(HiddenText.strip(raw)));
        // 숨은 글자가 경계였던 값은 지운 뒤에 앞 글자와 붙어 안 잡혀요. 원문에서 찾은 값도 가려요
        for (String found : PersonalScan.values(raw)) {
            String plain = HiddenText.strip(found);
            if (!plain.isBlank()) {
                text = text.replace(plain, "(가림)");
            }
        }
        return text;
    }

    private static boolean empty(String text) {
        return text.replace("(가림)", "").isBlank();
    }

    private static String clean(String value, int max) {
        String text = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").strip();
        return text.substring(0, text.offsetByCodePoints(0, Math.min(max, text.codePointCount(0, text.length()))));
    }

    private static List<Finding> verify(List<Item> items, List<Raw> raw, boolean check) {
        Map<String, String> sent = new HashMap<>();
        items.forEach(i -> sent.put(i.field(), i.text()));
        Set<String> seen = new HashSet<>();
        List<Finding> out = new ArrayList<>();
        for (Raw r : raw) {
            if (r == null || r.field() == null || r.field().isBlank() || r.message() == null) {
                continue;
            }
            String message = clean(r.message(), 200);
            if (message.isEmpty()) {
                continue;
            }
            if (r.quote() == null || check && (r.kind() == null
                    || !Set.of("PERSONAL", "SECRET", "DANGEROUS").contains(r.kind()))) {
                throw new IllegalArgumentException();
            }
            String text = sent.get(r.field());
            String quote = r.quote();
            if (text == null || quote.isBlank() || quote.contains("(가림)")
                    || quote.codePointCount(0, quote.length()) > 100 || !seen.add(r.field() + ":" + quote)) {
                continue;
            }
            int start = text.indexOf(quote);
            if (start >= 0) {
                int line = 1 + (int) text.substring(0, start).chars().filter(c -> c == '\n').count();
                out.add(new Finding(r.field(), line, r.kind(), quote, message));
                if (out.size() == (check ? 20 : 10)) {
                    break;
                }
            }
        }
        return out;
    }
}
