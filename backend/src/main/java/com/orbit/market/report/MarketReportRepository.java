package com.orbit.market.report;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.message.MessageFileSigner;
import com.orbit.market.report.MarketReportDtos.Evidence;
import com.orbit.market.report.MarketReportDtos.EvidenceView;
import com.orbit.market.report.MarketReportDtos.MyReport;
import com.orbit.market.report.MarketReportDtos.ReportGroup;
import com.orbit.market.report.MarketReportDtos.ReportItem;
import com.orbit.market.report.MarketReportDtos.Target;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 마켓 신고 읽고 쓰기 (market_reports, V113) */
@Repository
public class MarketReportRepository {

    static final int SIZE = 20;
    private static final String TABLE = "market.market_reports";
    private static final int ITEMS = 10;
    private static final TypeReference<List<Evidence>> EVIDENCE = new TypeReference<>() {
    };
    private static final String NAME = "coalesce(nullif(%1$s.nickname, ''), %1$s.name, '탈퇴한 회원')";

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final MessageFileSigner signer;
    private final TableCheck tables;

    public MarketReportRepository(JdbcTemplate jdbc, JsonMapper json, MessageFileSigner signer) {
        this.jdbc = jdbc;
        this.json = json;
        this.signer = signer;
        this.tables = new TableCheck(TABLE, "마켓 신고", () -> TableCheck.exists(jdbc, TABLE), Clock.systemDefaultZone());
    }

    /** 신고 표가 있는 DB 인지 (V113 전이면 신고를 받을 수 없어요) */
    public boolean ready() {
        return tables.ready();
    }

    // ── 신고할 것 찾기 (지금 볼 수 있는 것만) ─────────────────

    /** 신고할 것. userId·profileId 는 신고당하는 쪽 */
    record Found(String label, Long userId, Long profileId, List<Evidence> evidence) {
    }

    Optional<Found> service(long id) {
        return jdbc.query("""
                select s.title, s.description, s.created_at, p.id as profile_id, p.user_id
                  from market.services s join market.market_profiles p on p.id = s.profile_id
                 where s.id = ? and s.status = 'PUBLISHED'
                """, (rs, i) -> new Found(rs.getString("title"), rs.getObject("user_id", Long.class), rs.getLong("profile_id"),
                List.of(text(rs.getString("title"), rs.getString("description"), rs.getObject("created_at", OffsetDateTime.class)))),
                id).stream().findFirst();
    }

    Optional<Found> request(long id) {
        return jdbc.query("select title, description, client_id, created_at from market.client_requests where id = ? and deleted_at is null",
                (rs, i) -> new Found(rs.getString("title"), rs.getObject("client_id", Long.class), null,
                        List.of(text(rs.getString("title"), rs.getString("description"), rs.getObject("created_at", OffsetDateTime.class)))),
                id).stream().findFirst();
    }

    Optional<Found> profile(long id) {
        return jdbc.query("select " + MarketAccess.PROFILE_SELECT + ", p.bio from market.market_profiles p " + MarketAccess.PROFILE_JOIN
                        + " where p.id = ? and p.is_public",
                (rs, i) -> new Found(rs.getString("p_name"), rs.getObject("p_user_id", Long.class), id,
                        List.of(text(join(rs.getString("p_name"), rs.getString("p_headline")), rs.getString("bio"), null))),
                id).stream().findFirst();
    }

    Optional<Found> review(long id) {
        return jdbc.query("select v.client_id, v.rating, v.content, v.created_at, " + NAME.formatted("u") + " as name"
                        + " from market.reviews v left join orbit.users u on u.id = v.client_id where v.id = ? and not v.hidden",
                (rs, i) -> new Found(rs.getString("name") + "님의 리뷰", rs.getObject("client_id", Long.class), null,
                        List.of(text("별점 " + rs.getInt("rating") + "점", rs.getString("content"), rs.getObject("created_at", OffsetDateTime.class)))),
                id).stream().findFirst();
    }

    /** 메시지가 있는 대화방과 보낸 사람 */
    record MessageHead(long threadId, Long senderId, boolean fromClient) {
    }

    Optional<MessageHead> message(long id) {
        return jdbc.query("select m.thread_id, m.sender_id, m.sender_id = t.client_id as from_client from market.market_messages m"
                        + " join market.market_threads t on t.id = m.thread_id where m.id = ?",
                (rs, i) -> new MessageHead(rs.getLong(1), rs.getObject(2, Long.class), rs.getBoolean(3)), id).stream().findFirst();
    }

    record ThreadHead(long clientId, long profileId, Long profileUserId, String clientName, String profileName) {
    }

    Optional<ThreadHead> thread(long id) {
        return jdbc.query("select t.client_id, " + NAME.formatted("cu") + " as client_name, " + MarketAccess.PROFILE_SELECT
                        + " from market.market_threads t join market.market_profiles p on p.id = t.profile_id " + MarketAccess.PROFILE_JOIN
                        + " left join orbit.users cu on cu.id = t.client_id where t.id = ?",
                (rs, i) -> new ThreadHead(rs.getLong("client_id"), rs.getLong("p_id"), rs.getObject("p_user_id", Long.class),
                        rs.getString("client_name"), rs.getString("p_name")), id).stream().findFirst();
    }

    /** 대화방의 마지막 메시지들, 또는 그 메시지 하나 (오래된 것부터) */
    List<Evidence> messages(long threadId, Long onlyId, int limit) {
        return jdbc.query("select m.id, m.body, m.created_at, m.file_kind, m.file_name, " + NAME.formatted("u") + " as name"
                        + " from market.market_messages m left join orbit.users u on u.id = m.sender_id"
                        + " where m.thread_id = ? and (?::bigint is null or m.id = ?) order by m.id desc limit ?",
                (rs, i) -> new Evidence(rs.getString("name"), cut(rs.getString("body")), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getLong("id"), rs.getString("file_kind"), rs.getString("file_name")), threadId, onlyId, onlyId, limit).reversed();
    }

    // ── 신고 넣기 · 내 신고 ────────────────────────────────

    int countToday(long reporterId) {
        return jdbc.queryForObject("select count(*)::int from " + TABLE + " where reporter_id = ? and created_at > now() - interval '1 day'",
                Integer.class, reporterId);
    }

    /** 처리 전 같은 신고가 있으면 false */
    boolean insert(long reporterId, Target type, long targetId, Found f, String reason, String detail) {
        String label = f.label().length() > 200 ? f.label().substring(0, 199) + "…" : f.label();
        return jdbc.update("insert into " + TABLE + " (reporter_id, target_type, target_id, target_label, target_user_id,"
                        + " target_profile_id, reason, detail, evidence) values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb) on conflict do nothing",
                reporterId, type.name(), targetId, label, f.userId(), f.profileId(), reason, detail, json.writeValueAsString(f.evidence())) > 0;
    }

    List<MyReport> mine(long reporterId) {
        return jdbc.query("select id, target_type, target_label, reason, detail, status, created_at, handled_at from " + TABLE
                        + " where reporter_id = ? order by id desc limit 100",
                (rs, i) -> new MyReport(rs.getLong("id"), rs.getString("target_type"), rs.getString("target_label"), rs.getString("reason"),
                        rs.getString("detail"), rs.getString("status"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("handled_at", OffsetDateTime.class)), reporterId);
    }

    /** 신고 묶음의 신고당한 사람 (팀 프로필이면 null) */
    Long accusedUser(long reportId) {
        return jdbc.queryForObject("select target_user_id from " + TABLE + " where id = ?", Long.class, reportId);
    }

    // ── 관리자 ───────────────────────────────────────────

    private static final String GROUPS = " from " + TABLE + " where (?::text is null or status = ?) group by target_type, target_id, status, handled_at";

    long countGroups(String status) {
        return jdbc.queryForObject("select count(*) from (select 1" + GROUPS + ") g", Long.class, status, status);
    }

    /** 처리 전이 먼저, 그 안에서는 많이 신고된 것 먼저 */
    List<ReportGroup> groups(String status, int page) {
        return jdbc.query("""
                select g.*, coalesce(nullif(u.nickname, ''), u.name, pt.name, '탈퇴한 회원') as accused,
                       (select count(distinct (x.target_type, x.target_id, x.handled_at)) from market.market_reports x
                         where x.status = 'ACTIONED' and (x.target_user_id = g.uid or x.target_profile_id = g.pid))::int as strikes
                  from (select max(id) as id, target_type, target_id, (array_agg(target_label order by id desc))[1] as label,
                               max(target_user_id) as uid, max(target_profile_id) as pid, count(*)::int as n, status, max(result) as result,
                               max(created_at) as last_at, handled_at
                """ + GROUPS + """
                       ) g
                  left join orbit.users u on u.id = g.uid
                  left join market.market_profiles p on p.id = g.pid
                  left join orbit.teams pt on pt.id = p.team_id
                 order by (g.status = 'OPEN') desc, case when g.status = 'OPEN' then g.n end desc, g.id desc
                 limit ? offset ?
                """, (rs, i) -> {
            String type = rs.getString("target_type");
            long id = rs.getLong("target_id");
            String st = rs.getString("status");
            OffsetDateTime handled = rs.getObject("handled_at", OffsetDateTime.class);
            return new ReportGroup(rs.getLong("id"), type, id, rs.getString("label"), rs.getString("accused"),
                    rs.getObject("pid", Long.class), rs.getInt("n"), rs.getInt("strikes"), st, rs.getString("result"),
                    rs.getObject("last_at", OffsetDateTime.class), handled,
                    false, items(type, id, handled));
        }, status, status, SIZE, (page - 1L) * SIZE);
    }

    private List<ReportItem> items(String type, long targetId, OffsetDateTime handledAt) {
        return jdbc.query("select r.id, " + NAME.formatted("u") + " as reporter, r.reason, r.detail, r.created_at, r.evidence::text as evidence"
                        + " from " + TABLE + " r left join orbit.users u on u.id = r.reporter_id where r.target_type = ? and r.target_id = ?"
                        + " and r.handled_at is not distinct from ?::timestamptz order by r.id desc limit " + ITEMS,
                (rs, i) -> new ReportItem(rs.getLong("id"), rs.getString("reporter"), rs.getString("reason"), rs.getString("detail"),
                        rs.getObject("created_at", OffsetDateTime.class), views(rs.getString("evidence"))), type, targetId, handledAt);
    }

    private List<EvidenceView> views(String raw) {
        List<EvidenceView> out = new ArrayList<>();
        for (Evidence e : json.readValue(raw, EVIDENCE)) {
            String url = e.messageId() == null || e.fileKind() == null ? null
                    : "/api/market/message-files/" + e.messageId() + "?token=" + signer.sign(e.messageId());
            out.add(new EvidenceView(e.who(), e.text(), e.at(), e.fileKind(), e.fileName(), url));
        }
        return out;
    }

    record Row(long id, long reporterId, Target type, long targetId, String label, Long userId, Long profileId) {
    }

    /** 이 신고와 같은 대상의 처리 전 신고를 모두 잠그고 가져와요. 이미 처리했으면 비어 있어요 */
    List<Row> lockOpen(long reportId) {
        return jdbc.query("select r.* from " + TABLE + " r join " + TABLE + " a on a.target_type = r.target_type and a.target_id = r.target_id"
                        + " where a.id = ? and a.status = 'OPEN' and r.status = 'OPEN' order by r.id for update of r",
                (rs, i) -> new Row(rs.getLong("id"), rs.getLong("reporter_id"), Target.valueOf(rs.getString("target_type")),
                        rs.getLong("target_id"), rs.getString("target_label"), rs.getObject("target_user_id", Long.class),
                        rs.getObject("target_profile_id", Long.class)), reportId);
    }

    void close(List<Row> rows, long adminId, String result) {
        String status = "DISMISS".equals(result) ? "DISMISSED" : "ACTIONED";
        for (Row r : rows) {
            jdbc.update("update " + TABLE + " set status = ?, result = ?, handled_by = ?, handled_at = now() where id = ?",
                    status, result, adminId, r.id());
        }
    }

    private static Evidence text(String title, String body, OffsetDateTime at) {
        return new Evidence(null, cut(join(title, body)), at, null, null, null);
    }

    private static String join(String a, String b) {
        return b == null || b.isBlank() ? a : a + "\n" + b;
    }

    private static String cut(String s) {
        return s != null && s.length() > 3000 ? s.substring(0, 3000) + "…" : s;
    }
}
