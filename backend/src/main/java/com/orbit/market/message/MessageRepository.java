package com.orbit.market.message;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MilestonePlan;
import com.orbit.market.message.MessageDtos.Attachment;
import com.orbit.market.message.MessageDtos.MessageView;
import com.orbit.market.message.MessageDtos.QuoteView;
import com.orbit.market.message.MessageDtos.ThreadSummary;

/** market_threads · market_messages · quotes 읽고 쓰기 (V27) */
@Repository
public class MessageRepository {

    public record ThreadRow(long id, long clientId, long profileId, Long requestId, Long serviceId, Long contractId) {
    }

    /** 메시지에 붙인 사진·영상 (V46) */
    public record FileRow(long messageId, long threadId, String storageKey, String name, String mime, long size) {
    }

    public record QuoteRow(long id, Long threadId, long profileId, Long clientId, Long serviceId, String title,
                           int price, int days, int revisions, String milestonesJson, String status,
                           OffsetDateTime expiresAt, Long createdBy) {
    }

    private static final RowMapper<ThreadRow> THREAD = (rs, i) -> new ThreadRow(
            rs.getLong("id"), rs.getLong("client_id"), rs.getLong("profile_id"),
            rs.getObject("request_id", Long.class), rs.getObject("service_id", Long.class),
            rs.getObject("contract_id", Long.class));

    private static final RowMapper<QuoteRow> QUOTE_ROW = (rs, i) -> new QuoteRow(
            rs.getLong("id"), rs.getObject("thread_id", Long.class), rs.getLong("profile_id"),
            rs.getObject("client_id", Long.class), rs.getObject("service_id", Long.class), rs.getString("title"),
            rs.getInt("price"), rs.getInt("days"), rs.getInt("revisions"), rs.getString("milestones"),
            rs.getString("status"), rs.getObject("expires_at", OffsetDateTime.class),
            rs.getObject("created_by", Long.class));

    private static final String MESSAGE_SELECT = """
            select m.id, m.thread_id, m.sender_id, coalesce(nullif(su.nickname, ''), su.name) as sender_name, m.body, m.created_at, m.read_at,
                   (m.sender_id = t.client_id) as from_client, m.file_kind, m.file_name, m.file_mime, m.file_size
              from market_messages m
              join market_threads t on t.id = m.thread_id
              left join users su on su.id = m.sender_id
            """;

    private final JdbcTemplate jdbc;
    private final MilestonePlan plan;
    private final MessageFileSigner signer;

    /** 사진·영상이 붙어 있으면 참여자만 열 수 있게 서명한 보기 주소를 같이 줘요 */
    private final RowMapper<MessageView> messageRow;

    public MessageRepository(JdbcTemplate jdbc, MilestonePlan plan, MessageFileSigner signer) {
        this.jdbc = jdbc;
        this.plan = plan;
        this.signer = signer;
        this.messageRow = (rs, i) -> {
            long id = rs.getLong("id");
            String kind = rs.getString("file_kind");
            Attachment file = kind == null ? null : new Attachment(kind, rs.getString("file_name"),
                    rs.getString("file_mime"), rs.getLong("file_size"),
                    "/api/market/message-files/" + id + "?token=" + this.signer.sign(id));
            return new MessageView(id, rs.getLong("thread_id"), rs.getObject("sender_id", Long.class),
                    rs.getString("sender_name"), rs.getBoolean("from_client"), rs.getString("body"),
                    rs.getObject("created_at", OffsetDateTime.class), rs.getObject("read_at", OffsetDateTime.class), file);
        };
    }

    // ── 대화방 ───────────────────────────────────────────

    public Optional<ThreadRow> find(long threadId) {
        return jdbc.query("select * from market_threads where id = ?", THREAD, threadId).stream().findFirst();
    }

    /** 같은 의뢰인·프로필·의뢰·서비스의 방. 외주에 이어진 방은 빼되, 의뢰는 외주가 하나뿐이라 이어진 뒤에도 그 방을 써요 */
    public Optional<ThreadRow> findSame(long clientId, long profileId, Long requestId, Long serviceId) {
        return jdbc.query("""
                select * from market_threads
                 where client_id = ? and profile_id = ? and (contract_id is null or request_id is not null)
                   and request_id is not distinct from ? and service_id is not distinct from ?
                 order by id limit 1
                """, THREAD, clientId, profileId, requestId, serviceId).stream().findFirst();
    }

    public long insertThread(long clientId, long profileId, Long requestId, Long serviceId) {
        return jdbc.queryForObject("""
                insert into market_threads (client_id, profile_id, request_id, service_id)
                values (?, ?, ?, ?) returning id
                """, Long.class, clientId, profileId, requestId, serviceId);
    }

    private static final String SUMMARY_SELECT = "select t.*, coalesce(nullif(cu.nickname, ''), cu.name) as client_name, r.title as request_title,"
            + " r.id as about_request_id, s.id as about_service_id, s.title as service_title, ct.title as contract_title, ct.status as contract_status, " + MarketAccess.PROFILE_SELECT + """
            , (select case when m.body <> '' then m.body
                         when m.file_kind = 'VIDEO' then '🎬 영상'
                         when m.file_kind = 'IMAGE' then '📷 사진'
                         else m.body end
                 from market_messages m where m.thread_id = t.id order by m.id desc limit 1) as last_body
            , (select count(*) from market_messages m
                where m.thread_id = t.id and m.read_at is null
                  and (case when t.client_id = ? then m.sender_id is distinct from t.client_id
                            else m.sender_id = t.client_id end))::int as unread
              from market_threads t
              join market_profiles p on p.id = t.profile_id
            """ + MarketAccess.PROFILE_JOIN + """
              left join users cu on cu.id = t.client_id
              left join contracts ct on ct.id = t.contract_id
              -- 외주 대화방은 그 외주가 시작된 의뢰·서비스로 (목록을 상품별로 묶어요)
              left join client_requests r on r.id = coalesce(t.request_id, ct.request_id)
              left join services s on s.id = coalesce(t.service_id,
                    (select sp.service_id from service_packages sp where sp.id = ct.package_id),
                    (select sq.service_id from quotes sq where sq.id = ct.quote_id))
            """;

    private RowMapper<ThreadSummary> summaryMapper(long viewerId) {
        return (rs, i) -> {
            boolean client = rs.getLong("client_id") == viewerId;
            var profile = MarketAccess.PROFILE_MAPPER.mapRow(rs, i);
            String clientName = rs.getString("client_name");
            return new ThreadSummary(rs.getLong("id"), client ? "CLIENT" : "WORKER",
                    client ? profile.name() : clientName, profile, rs.getLong("client_id"), clientName,
                    rs.getObject("about_request_id", Long.class), rs.getString("request_title"),
                    rs.getObject("about_service_id", Long.class), rs.getString("service_title"),
                    rs.getObject("contract_id", Long.class), rs.getString("contract_title"), rs.getString("last_body"),
                    rs.getObject("last_at", OffsetDateTime.class), rs.getInt("unread"),
                    rs.getString("contract_status"));
        };
    }

    /**
     * 내 대화방: 내가 의뢰인이거나, 내가 활동하는 프로필의 방 (최근 순).
     * 내가 지운(숨긴) 방은 빼요. 숨긴 뒤 새 메시지가 왔으면(last_at 이 더 늦으면) 다시 보여요.
     */
    public List<ThreadSummary> listMine(long userId) {
        return listMine(userId, 200, 0);
    }

    /** 취소된 외주의 대화방은 목록(과 안 읽은 수)에서 빼요. 같은 사람과 다시 이야기하면 새 대화방이 생겨요 */
    private static final String NOT_CANCELLED = " and not exists (select 1 from contracts cc where cc.id = t.contract_id"
            + " and cc.status = 'CANCELLED')";

    /** 내 대화방 한 묶음 (스크롤로 더 불러오기) */
    public List<ThreadSummary> listMine(long userId, int limit, int offset) {
        return jdbc.query(SUMMARY_SELECT + " where (t.client_id = ? or " + MarketAccess.MEMBER_OF_PROFILE + ")"
                + NOT_CANCELLED
                + " and not exists (select 1 from market_thread_hidden h"
                + " where h.thread_id = t.id and h.user_id = ? and h.hidden_at >= t.last_at)"
                + " order by t.last_at desc, t.id desc limit ? offset ?", summaryMapper(userId),
                userId, userId, userId, userId, userId, limit, offset);
    }

    /** 대화방 삭제 = 내 목록에서만 숨기기 (상대에게는 그대로) */
    public void hide(long threadId, long userId) {
        jdbc.update("insert into market_thread_hidden (thread_id, user_id) values (?, ?)"
                + " on conflict (thread_id, user_id) do update set hidden_at = now()", threadId, userId);
    }

    public Optional<ThreadSummary> summary(long threadId, long viewerId) {
        return jdbc.query(SUMMARY_SELECT + " where t.id = ?", summaryMapper(viewerId), viewerId, threadId)
                .stream().findFirst();
    }

    /** 내 대화방 전체에서 상대가 보낸 안 읽은 메시지 수 (마켓 메뉴의 메시지 옆 숫자) */
    public int unreadTotal(long userId) {
        Integer n = jdbc.queryForObject("""
                select count(*) from market_messages m
                  join market_threads t on t.id = m.thread_id
                  join market_profiles p on p.id = t.profile_id
                 where m.read_at is null
                   and not exists (select 1 from contracts cc where cc.id = t.contract_id and cc.status = 'CANCELLED')
                   and not exists (select 1 from market_thread_hidden h
                                    where h.thread_id = t.id and h.user_id = ? and h.hidden_at >= m.created_at)
                   and ((t.client_id = ? and m.sender_id is distinct from t.client_id)
                        or (t.client_id <> ? and m.sender_id = t.client_id and """ + MarketAccess.MEMBER_OF_PROFILE + "))",
                Integer.class, userId, userId, userId, userId, userId);
        return n == null ? 0 : n;
    }

    public void touch(long threadId) {
        jdbc.update("update market_threads set last_at = now() where id = ?", threadId);
    }

    // ── 메시지 ───────────────────────────────────────────

    public long insertMessage(long threadId, long senderId, String body) {
        return jdbc.queryForObject("""
                insert into market_messages (thread_id, sender_id, body) values (?, ?, ?) returning id
                """, Long.class, threadId, senderId, body);
    }

    /** 사진·영상을 붙인 메시지 (body 는 빈 글이어도 돼요) */
    public long insertFileMessage(long threadId, long senderId, String body, String storageKey, String name,
                                  String mime, long size, String kind) {
        return jdbc.queryForObject("""
                insert into market_messages (thread_id, sender_id, body, file_key, file_name, file_mime, file_size, file_kind)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id
                """, Long.class, threadId, senderId, body, storageKey, name, mime, size, kind);
    }

    public Optional<FileRow> file(long messageId) {
        return jdbc.query("""
                select id, thread_id, file_key, file_name, file_mime, file_size
                  from market_messages where id = ? and file_key is not null
                """, (rs, i) -> new FileRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getLong(6)), messageId).stream().findFirst();
    }

    public MessageView message(long messageId) {
        return jdbc.queryForObject(MESSAGE_SELECT + " where m.id = ?", messageRow, messageId);
    }

    /** 오래된 것 → 새것. before 를 주면 그보다 앞의 것 */
    public List<MessageView> messages(long threadId, Long beforeId, int limit) {
        List<MessageView> list = jdbc.query(MESSAGE_SELECT
                        + " where m.thread_id = ? and (?::bigint is null or m.id < ?) order by m.id desc limit ?",
                messageRow, threadId, beforeId, beforeId, limit);
        return list.reversed();
    }

    /** 상대가 보낸 것 중 안 읽은 것을 읽음으로. 바뀐 개수 */
    public int markRead(long threadId, boolean readerIsClient) {
        return jdbc.update("""
                update market_messages m set read_at = now()
                  from market_threads t
                 where t.id = m.thread_id and m.thread_id = ? and m.read_at is null
                   and (case when ?::boolean then m.sender_id is distinct from t.client_id else m.sender_id = t.client_id end)
                """, threadId, readerIsClient);
    }

    // ── 견적 ─────────────────────────────────────────────

    public long insertQuote(Long threadId, long profileId, Long clientId, Long serviceId, String title, int price,
                            int days, int revisions, String milestonesJson, String message,
                            OffsetDateTime expiresAt, long createdBy) {
        return jdbc.queryForObject("""
                insert into quotes (thread_id, profile_id, client_id, service_id, title, price, days, revisions,
                                    milestones, message, status, expires_at, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, 'SENT', ?, ?) returning id
                """, Long.class, threadId, profileId, clientId, serviceId, title, price, days, revisions,
                milestonesJson, message, expiresAt, createdBy);
    }

    public Optional<QuoteRow> findQuote(long quoteId) {
        return jdbc.query("select * from quotes where id = ?", QUOTE_ROW, quoteId).stream().findFirst();
    }

    public Optional<QuoteRow> findQuoteForUpdate(long quoteId) {
        return jdbc.query("select * from quotes where id = ? for update", QUOTE_ROW, quoteId).stream().findFirst();
    }

    /** 같은 대화방에 견적이 동시에 두 번 들어오지 않게 대화방을 잠가요 (보내는 동안 다른 요청은 기다려요) */
    public void lockThread(long threadId) {
        jdbc.query("select id from market_threads where id = ? for update", (rs, i) -> rs.getLong(1), threadId);
    }

    /** 이 대화방에 의뢰인의 답을 기다리는 견적(보냄 + 유효 기간 안)이 있는지 */
    public boolean hasPendingQuote(long threadId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from quotes where thread_id = ? and status = 'SENT'
                               and (expires_at is null or expires_at > now()))
                """, Boolean.class, threadId));
    }

    public boolean isProfilePublic(long profileId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from market_profiles where id = ? and is_public)", Boolean.class, profileId));
    }

    /** 아직 작업자를 고르는 중인 의뢰인지 (마감·결정·삭제된 의뢰면 false) */
    public boolean isRequestOpen(long requestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from client_requests where id = ? and status = 'OPEN' and deleted_at is null)",
                Boolean.class, requestId));
    }

    public void setQuoteStatus(long quoteId, String status) {
        jdbc.update("update quotes set status = ? where id = ?", status, quoteId);
    }

    public List<QuoteView> quotesOf(long threadId) {
        return jdbc.query("""
                select q.*, (select c.id from contracts c where c.quote_id = q.id and c.status <> 'CANCELLED' order by c.id desc limit 1) as contract_id
                  from quotes q where q.thread_id = ? order by q.id
                """, (rs, i) -> quoteView(rs), threadId);
    }

    public Optional<QuoteView> quoteView(long quoteId) {
        return jdbc.query("""
                select q.*, (select c.id from contracts c where c.quote_id = q.id and c.status <> 'CANCELLED' order by c.id desc limit 1) as contract_id
                  from quotes q where q.id = ?
                """, (rs, i) -> quoteView(rs), quoteId).stream().findFirst();
    }

    /** 유효 기간이 지난 SENT 견적은 EXPIRED 로 보여 줘요 (DB 는 그대로 SENT 여도 돼요) */
    private static String quoteStatus(String status, OffsetDateTime expiresAt) {
        return "SENT".equals(status) && expiresAt != null && expiresAt.isBefore(OffsetDateTime.now()) ? "EXPIRED" : status;
    }

    private QuoteView quoteView(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new QuoteView(rs.getLong("id"), rs.getObject("thread_id", Long.class), rs.getLong("profile_id"),
                rs.getObject("client_id", Long.class), rs.getString("title"), rs.getInt("price"), rs.getInt("days"),
                rs.getInt("revisions"), plan.fromJson(rs.getString("milestones")), rs.getString("message"),
                quoteStatus(rs.getString("status"), rs.getObject("expires_at", OffsetDateTime.class)),
                rs.getObject("expires_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("contract_id", Long.class));
    }

    /** 서비스 판매 프로필 (서비스 문의용). 판매 중인 서비스만 */
    public Optional<Long> serviceProfile(long serviceId) {
        return jdbc.queryForList("select profile_id from services where id = ? and status = 'PUBLISHED'", Long.class, serviceId)
                .stream().findFirst();
    }

    /** 누구나 볼 수 있는 의뢰인지 (모집 중 + 초대한 팀만이 아님). 아니면 지원·초대받은 팀만 문의할 수 있어요 */
    public boolean requestOpenToAll(long requestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from client_requests where id = ? and status = 'OPEN' and scope <> 'INVITED_ONLY' and deleted_at is null)
                """, Boolean.class, requestId));
    }

    /** 의뢰를 올린 사람 */
    public Optional<Long> requestClient(long requestId) {
        return jdbc.queryForList("select client_id from client_requests where id = ? and deleted_at is null", Long.class, requestId)
                .stream().findFirst();
    }

    /** 이 프로필이 이 의뢰에 지원했거나 초대받았는지 (의뢰인이 먼저 문의할 수 있는 상대) */
    public boolean profileInvolved(long requestId, long profileId) {
        Boolean ok = jdbc.queryForObject("""
                select exists (select 1 from request_applications where request_id = ? and profile_id = ?)
                    or exists (select 1 from request_invites where request_id = ? and profile_id = ?)
                """, Boolean.class, requestId, profileId, requestId, profileId);
        return Boolean.TRUE.equals(ok);
    }
}
