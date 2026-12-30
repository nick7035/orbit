package com.orbit.overview.layout;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.team.TeamAccess;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 팀원마다의 대시보드 배치 저장. 서버는 위젯 내용을 해석하지 않아요.
 * 바로가기 주소 정리와, DB(jsonb)가 못 받는 글자 정리만 해요.
 */
@Service
public class DashboardLayoutService {

    private static final int MAX_BODY_BYTES = 70_000;
    private static final int MAX_LAYOUT_BYTES = 65_536;
    private static final int MAX_WIDGETS = 40;
    private static final int MAX_LINKS = 20;
    private static final int MAX_URL = 500;
    private static final int MAX_LABEL = 40;
    private static final String TOO_BIG = "대시보드에 담긴 내용이 너무 많아요. 메모나 바로가기를 줄여 주세요";
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1F\\x7F-\\x9F\u202A-\u202E\u2066-\u2069]");
    private static final Pattern SPACE = Pattern.compile("(?U)\\s");
    private static final Pattern WEB_URL = Pattern.compile("(?i)^https?://[^/\\s?#]+");

    private final DashboardLayoutRepository repository;
    private final TeamAccess teamAccess;
    private final JsonMapper json;

    public DashboardLayoutService(DashboardLayoutRepository repository, TeamAccess teamAccess, JsonMapper json) {
        this.repository = repository;
        this.teamAccess = teamAccess;
        this.json = json;
    }

    public DashboardLayoutDtos.Loaded load(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        if (!repository.ready()) {
            return new DashboardLayoutDtos.Loaded(false, null, 0);
        }
        DashboardLayoutRepository.Stored stored = require(teamId, userId);
        return new DashboardLayoutDtos.Loaded(true, tree(stored.layoutJson()), stored.version());
    }

    public DashboardLayoutDtos.Saved save(long teamId, long userId, String raw) {
        teamAccess.requireMember(teamId, userId);
        if (!repository.ready()) {
            return new DashboardLayoutDtos.Saved(false, false, null, 0);
        }
        // 파싱하기 전에 크기부터
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw invalid(TOO_BIG);
        }
        JsonNode body;
        try {
            body = json.readTree(raw);
        } catch (JacksonException e) {
            throw invalid("보낸 내용을 읽을 수 없어요");
        }
        JsonNode version = body.path("version");
        JsonNode layout = body.path("layout");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.intValue() < 0
                || !layout.isObject()) {
            throw invalid("대시보드 배치 형식이 올바르지 않아요");
        }
        // 널 문자를 먼저 지워야, 칸 이름에 널 문자를 끼워 검사를 피해 가지 못해요
        JsonNode tidy = clean(layout);
        if (!tidy.path("widgets").isArray() || tidy.path("widgets").size() > MAX_WIDGETS) {
            throw invalid("대시보드 배치 형식이 올바르지 않아요");
        }
        cleanLinks(tidy);
        String cleaned = json.writeValueAsString(tidy);
        if (cleaned.getBytes(StandardCharsets.UTF_8).length > MAX_LAYOUT_BYTES) {
            throw invalid(TOO_BIG);
        }

        var saved = repository.update(teamId, userId, cleaned, version.intValue());
        if (saved.isPresent()) {
            return new DashboardLayoutDtos.Saved(true, false, null, saved.get());
        }
        // 0줄: 그 사이 팀에서 빠졌거나(403), 다른 창에서 먼저 저장했어요
        DashboardLayoutRepository.Stored current = require(teamId, userId);
        return new DashboardLayoutDtos.Saved(true, true, tree(current.layoutJson()), current.version());
    }

    private DashboardLayoutRepository.Stored require(long teamId, long userId) {
        return repository.find(teamId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_TEAM_MEMBER));
    }

    private JsonNode tree(String stored) {
        return stored == null ? null : json.readTree(stored);
    }

    /** 바로가기 위젯의 주소는 http·https 만 남겨요 */
    private static void cleanLinks(JsonNode layout) {
        for (JsonNode widget : layout.path("widgets")) {
            if (!"links".equals(widget.path("type").asString(""))
                    || !(widget.path("cfg") instanceof ObjectNode cfg) || !cfg.has("items")) {
                continue;
            }
            JsonNode items = cfg.get("items");
            ArrayNode kept = cfg.putArray("items");
            if (!items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                JsonNode url = item.path("url");
                if (kept.size() < MAX_LINKS && url.isString() && isWebUrl(url.stringValue())) {
                    JsonNode label = item.path("label");
                    kept.addObject()
                            .put("label", label.isString() ? cut(label.stringValue(), MAX_LABEL) : "")
                            .put("url", url.stringValue());
                }
            }
        }
    }

    private static boolean isWebUrl(String url) {
        return url.length() <= MAX_URL && !CONTROL.matcher(url).find() && !SPACE.matcher(url).find()
                && WEB_URL.matcher(url).find();
    }

    private static String cut(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max));
    }

    /** 모든 글자(칸 이름 포함)에서 널 문자를 지우고, 짝 없는 서로게이트는 거절해요. jsonb 가 받지 못해요 */
    private JsonNode clean(JsonNode node) {
        if (node.isString()) {
            return JsonNodeFactory.instance.stringNode(cleanText(node.stringValue()));
        }
        if (node instanceof ObjectNode object) {
            ObjectNode result = json.createObjectNode();
            for (String name : new ArrayList<>(object.propertyNames())) {
                String key = cleanText(name);
                if (result.has(key)) {
                    throw invalid("대시보드 배치 형식이 올바르지 않아요");
                }
                result.set(key, clean(object.get(name)));
            }
            return result;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode result = json.createArrayNode();
            array.forEach(item -> result.add(clean(item)));
            return result;
        }
        return node;
    }

    private static String cleanText(String s) {
        String text = s.replace("\0", "");
        if (text.codePoints().anyMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            throw invalid("저장할 수 없는 글자가 있어요");
        }
        return text;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
