package com.orbit.market.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MarketCodes.Category;
import com.orbit.market.request.RequestDtos.RequestDetail;
import com.orbit.market.request.RequestService;
import com.orbit.market.request.StudioDtos.InboxItem;
import com.orbit.market.request.StudioService;

import tools.jackson.databind.json.JsonMapper;

/**
 * 외주 마켓 AI (AI 서버의 /market/*). 모두 "초안" 이고, 사람이 확인해야 확정돼요.
 *   ① 의뢰 AI 요약: 의뢰를 볼 수 있는 사람 누구나. 의뢰마다 저장해 두고 같이 봐요 (내용이 바뀌면 다시)
 *   ② 받은 의뢰 분석: 의뢰함 주인 프로필 멤버. 요약·기능 설계·할 일·견적 초안. 의뢰함 항목에 저장
 *   ③' 의뢰 글 정리: 질문에 답한 것 → 제목·설명. 저장 안 함
 *   ③ 의뢰 올리기 점검: 올리기 전 의뢰인. 같은 분야에서 끝난 외주 기간을 근거로 줘요. 저장 안 함
 */
@Service
public class MarketAiService {

    static final int PER_HOUR = 20;

    /** AI 서버로 보내는 의뢰 내용 (ai-server/app/market_schemas.py RequestText 와 이름을 맞춰요) */
    public record RequestText(String title, String description, String category, String budgetType,
                              Integer budgetMin, Integer budgetMax, Integer workDays, List<String> deliverables) {
    }

    public record ProfileInfo(String name, List<String> skills, List<String> members) {
    }

    public record AnalysisRequest(RequestText request, ProfileInfo profile) {
    }

    public record PastProject(String title, int days, Integer amount) {
    }

    public record CheckRequest(RequestText request, List<PastProject> history) {
    }

    /** 질문에 답한 것 (ai-server/app/market_schemas.py RequestDraftRequest 와 이름을 맞춰요) */
    public record DraftRequest(String category, String what, List<String> needs) {
    }

    /** 저장된 AI 결과 + 언제 만들었는지 + 의뢰가 그 뒤로 바뀌었는지 */
    public record Saved(Map<String, Object> result, OffsetDateTime at, boolean stale) {
    }

    private final AiClient ai;
    private final AiRateLimiter limiter;
    private final RequestService requests;
    private final StudioService studio;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final MarketAccess access;

    public MarketAiService(AiClient ai, AiRateLimiter limiter, RequestService requests, StudioService studio,
                           JdbcTemplate jdbc, JsonMapper json, MarketAccess access) {
        this.access = access;
        this.ai = ai;
        this.limiter = limiter;
        this.requests = requests;
        this.studio = studio;
        this.jdbc = jdbc;
        this.json = json;
    }

    // ── ① 의뢰 AI 요약 ─────────────────────────────────────────

    /** 저장된 요약 (없으면 null). 의뢰 상세를 볼 수 있는 사람만 */
    @Transactional(readOnly = true)
    public Saved summary(long requestId, long userId) {
        RequestDetail d = requests.detail(requestId, userId);
        return savedSummary(requestId, hash(textOf(d)));
    }

    /**
     * 요약 만들기. 내용이 그대로고 이미 있으면 AI 를 부르지 않고 그대로 돌려줘요.
     * AI 를 기다리는 동안(수 초~) DB 트랜잭션을 잡고 있지 않게 트랜잭션 없이 돌아요.
     */
    public Saved summarize(long requestId, long userId) {
        RequestDetail d = requests.detail(requestId, userId);
        RequestText text = textOf(d);
        String hash = hash(text);
        Saved saved = savedSummary(requestId, hash);
        if (saved != null && !saved.stale()) {
            return saved;
        }
        limiter.check("market", userId, PER_HOUR);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = ai.post("/market/request-summary", text, Map.class);
        OffsetDateTime now = OffsetDateTime.now();
        Map<String, Object> box = new LinkedHashMap<>();
        box.put("hash", hash);
        box.put("result", result);
        box.put("at", now.toString());
        jdbc.update("update client_requests set ai_summary = ?::jsonb where id = ?", json.writeValueAsString(box), requestId);
        return new Saved(result, now, false);
    }

    @SuppressWarnings("unchecked")
    private Saved savedSummary(long requestId, String hash) {
        List<String> rows = jdbc.queryForList("select ai_summary::text from client_requests where id = ?", String.class, requestId);
        String raw = rows.isEmpty() ? null : rows.get(0);
        if (raw == null) {
            return null;
        }
        Map<String, Object> box = json.readValue(raw, Map.class);
        return new Saved((Map<String, Object>) box.get("result"), OffsetDateTime.parse(String.valueOf(box.get("at"))),
                !hash.equals(box.get("hash")));
    }

    private static RequestText textOf(RequestDetail d) {
        var s = d.summary();
        String brief = s.brief().stream().map(b -> "- " + b.label() + ": " + b.value()).collect(java.util.stream.Collectors.joining("\n"));
        String text = brief.isEmpty() ? d.description() : d.description() + "\n\n[의뢰인이 답한 것]\n" + brief;
        return fit(new RequestText(s.title(), text, s.category(), s.budgetType(), s.budgetMin(), s.budgetMax(),
                s.workDays(), s.deliverables()));
    }

    /** AI 서버 상한에 맞춰 잘라요 (넘으면 422): 제목 200자, 설명 20000자, 결과물 30개 */
    private static RequestText fit(RequestText t) {
        return new RequestText(cut(t.title(), 200), t.description() == null ? "" : cut(t.description(), 20000),
                t.category(), t.budgetType(), t.budgetMin(), t.budgetMax(), t.workDays(),
                t.deliverables() == null ? List.of() : t.deliverables().stream().limit(30).toList());
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    // ── ② 받은 의뢰 분석 ──────────────────────────────────────

    /** 저장된 분석 (없으면 null). 의뢰함 주인 프로필 멤버만 */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Saved analysis(long itemId, long userId) {
        studio.get(itemId, userId);
        // 의뢰함에서 만든 분석이 먼저, 없으면 지원 전에 의뢰 상세에서 만든 분석 (같은 의뢰 × 같은 프로필)
        return jdbc.query("""
                select coalesce(i.ai_analysis, r.result)::text as a,
                       case when i.ai_analysis is not null then i.updated_at else r.updated_at end as at
                  from studio_inbox i
                  left join request_ai_analyses r on r.request_id = i.request_id and r.profile_id = i.profile_id
                 where i.id = ? and coalesce(i.ai_analysis, r.result) is not null
                """, (rs, i) -> new Saved(json.readValue(rs.getString("a"), Map.class),
                        rs.getObject("at", OffsetDateTime.class), false), itemId).stream().findFirst().orElse(null);
    }

    /** 분석 만들기 (트랜잭션 없이: AI 를 기다리는 동안 DB 를 잡지 않게) */
    public Saved analyze(long itemId, long userId) {
        InboxItem item = studio.get(itemId, userId);
        limiter.check("market", userId, PER_HOUR);
        RequestText text = fit(new RequestText(item.title(), item.body(), item.category(), null, item.budgetMin(),
                item.budgetMax(), item.workDays(), item.deliverables()));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = ai.post("/market/analysis", new AnalysisRequest(text, profileInfo(item.profileId())),
                Map.class);
        jdbc.update("update studio_inbox set ai_analysis = ?::jsonb, ai_by = 'SERVER', updated_at = now() where id = ?",
                json.writeValueAsString(result), itemId);
        return new Saved(result, OffsetDateTime.now(), false);
    }

    /**
     * 할 일 초안 중 쓸 것만 고르기. 고르지 않은 것(off)은 계약되어 팀 공간이 생길 때 빠져요.
     * off = 빼는 할 일의 순번 (0부터)
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Saved chooseTasks(long itemId, long userId, List<Integer> off) {
        Saved saved = analysis(itemId, userId);
        if (saved == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "먼저 AI 분석을 해 주세요");
        }
        Map<String, Object> result = new LinkedHashMap<>(saved.result());
        List<Object> tasks = (List<Object>) result.getOrDefault("tasks", List.of());
        java.util.Set<Integer> skip = new java.util.HashSet<>(off == null ? List.of() : off);
        List<Object> next = new java.util.ArrayList<>();
        for (int i = 0; i < tasks.size(); i++) {
            if (tasks.get(i) instanceof Map<?, ?> t) {
                Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) t);
                copy.put("off", skip.contains(i));
                next.add(copy);
            }
        }
        result.put("tasks", next);
        jdbc.update("update studio_inbox set ai_analysis = ?::jsonb, updated_at = now() where id = ?",
                json.writeValueAsString(result), itemId);
        return new Saved(result, OffsetDateTime.now(), false);
    }

    // ── ②' 지원 전 분석 (의뢰 상세) ──────────────────────────

    /** 지원 전 분석 보기 (없으면 null). 의뢰를 볼 수 있고, 그 프로필의 멤버여야 해요 */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Saved requestAnalysis(long requestId, long profileId, long userId) {
        requests.detail(requestId, userId);
        requireProfile(profileId, userId);
        return jdbc.query("select result::text as a, updated_at from request_ai_analyses where request_id = ? and profile_id = ?",
                (rs, i) -> new Saved(json.readValue(rs.getString("a"), Map.class),
                        rs.getObject("updated_at", OffsetDateTime.class), false), requestId, profileId)
                .stream().findFirst().orElse(null);
    }

    /** 지원 전 분석 만들기 (트랜잭션 없이: AI 를 기다리는 동안 DB 를 잡지 않게). 다시 누르면 새로 */
    public Saved analyzeRequest(long requestId, long profileId, long userId) {
        RequestDetail d = requests.detail(requestId, userId);
        requireProfile(profileId, userId);
        limiter.check("market", userId, PER_HOUR);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = ai.post("/market/analysis", new AnalysisRequest(textOf(d), profileInfo(profileId)),
                Map.class);
        jdbc.update("""
                insert into request_ai_analyses (request_id, profile_id, result, created_by)
                values (?, ?, ?::jsonb, ?)
                on conflict (request_id, profile_id) do update set result = excluded.result, created_by = excluded.created_by,
                       updated_at = now()
                """, requestId, profileId, json.writeValueAsString(result), userId);
        return new Saved(result, OffsetDateTime.now(), false);
    }

    private void requireProfile(long profileId, long userId) {
        if (!access.isProfileMember(profileId, userId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "내 프로필(또는 내가 속한 팀 프로필)만 고를 수 있어요");
        }
    }

    /** 프로필 이름·기술·팀원 (할 일 담당 추천용) */
    private ProfileInfo profileInfo(long profileId) {
        return jdbc.queryForObject("""
                select coalesce(t.name, nullif(u.nickname, ''), u.name) as name, p.skills,
                       case when p.team_id is null then array[coalesce(nullif(u.nickname, ''), u.name)]
                            else array(select coalesce(nullif(mu.nickname, ''), mu.name) from team_members tm
                                         join users mu on mu.id = tm.user_id where tm.team_id = p.team_id
                                        order by tm.joined_at) end as members
                  from market_profiles p
                  left join users u on u.id = p.user_id
                  left join teams t on t.id = p.team_id
                 where p.id = ?
                """, (rs, i) -> new ProfileInfo(rs.getString("name"), // AI 서버 상한: 기술 50개, 팀원 30명
                strings(rs.getArray("skills")).stream().limit(50).toList(),
                strings(rs.getArray("members")).stream().limit(30).toList()), profileId);
    }

    // ── ③ 의뢰 올리기 점검 ────────────────────────────────────

    @SuppressWarnings("unchecked")
    public Map<String, Object> check(long userId, RequestText form) {
        if (form == null || form.title() == null || form.title().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "제목을 먼저 써 주세요");
        }
        if (form.description() == null || form.description().strip().length() < 10) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "설명을 10자 이상 써 주세요. 점검할 내용이 있어야 해요");
        }
        if (form.title().length() > 200 || form.description().length() > 20000) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "제목은 200자, 설명은 20000자까지예요");
        }
        Category c = MarketCodes.parse(Category.class, form.category(), "분야");
        if (form.workDays() != null && (form.workDays() < 1 || form.workDays() > 365)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "희망 작업 기간은 1 ~ 365일로 적어 주세요");
        }
        limiter.check("market", userId, PER_HOUR);
        List<PastProject> history = c == null ? List.of() : jdbc.query("""
                select coalesce(c.title, '외주') as title, c.total_amount,
                       greatest(1, extract(day from c.completed_at - c.started_at)::int) as days
                  from contracts c
                  left join client_requests r on r.id = c.request_id
                  left join service_packages k on k.id = c.package_id
                  left join services s on s.id = k.service_id
                 where c.status = 'COMPLETED' and c.started_at is not null and c.completed_at is not null
                   and coalesce(r.category, s.category) = ?
                 order by c.completed_at desc limit 20
                """, (rs, i) -> new PastProject(rs.getString("title"), rs.getInt("days"), rs.getInt("total_amount")),
                c.name());
        RequestText clean = new RequestText(form.title().strip(), form.description(), c == null ? null : c.name(),
                form.budgetType(), form.budgetMin(), form.budgetMax(), form.workDays(),
                form.deliverables() == null ? List.of() : form.deliverables().stream().limit(30).toList());
        return ai.post("/market/request-check", new CheckRequest(clean, history), Map.class);
    }

    // ── ③' 의뢰 글 정리 ───────────────────────────────────────

    /** 일 맡기기에서 질문에 답한 것을 제목·설명으로 정리해요. 저장하지 않아요 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> draft(long userId, DraftRequest form) {
        if (form == null || form.what() == null || form.what().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "어떤 일인지 먼저 적어 주세요");
        }
        if (form.what().length() > 3000) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "3000자까지 적을 수 있어요");
        }
        Category c = MarketCodes.parse(Category.class, form.category(), "분야");
        List<String> needs = form.needs() == null ? List.of() : form.needs().stream()
                .filter(n -> n != null && !n.isBlank()).map(n -> cut(n.strip(), 200)).limit(20).toList();
        limiter.check("market", userId, PER_HOUR);
        return ai.postQuick("/market/request-draft", new DraftRequest(c == null ? null : c.name(), form.what().strip(), needs),
                Map.class);
    }

    // ── 도우미 ──────────────────────────────────────────────

    private String hash(RequestText text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> strings(java.sql.Array a) throws java.sql.SQLException {
        if (a == null) {
            return List.of();
        }
        return java.util.Arrays.stream((Object[]) a.getArray()).map(String::valueOf).toList();
    }
}
