package com.orbit.market.request;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import com.orbit.market.request.RequestRepository.RequestRow;
import com.orbit.market.request.StudioDtos.InboxItem;

/** studio_inbox 읽고 쓰기 (V27) */
@Repository
public class StudioRepository {

    private static final String SELECT = """
            select i.*, coalesce(nullif(cu.nickname, ''), cu.name) as client_user_name, r.status as request_status,
                   r.recruit_until, coalesce(r.recruit_auto, false) as recruit_auto, coalesce(r.work_days, i.work_days) as want_days,
                   -- V27 에서 외부 사이트 칸(external_site·external_url)을 뺐어요. 화면 모양은 그대로 두고 비워서 보내요
                   null::text as external_site, null::text as external_url,
                   (select t.id from market_threads t
                     where t.profile_id = i.profile_id and t.request_id = i.request_id and t.client_id = i.client_id
                     order by t.id limit 1) as thread_id,
                   (select a.status from request_applications a
                     where a.request_id = i.request_id and a.profile_id = i.profile_id) as application_status,
                   ic.id as contract_id, ic.status as contract_status,
                   (select q.status from quotes q where q.id = i.quote_id) as quote_status
              from studio_inbox i
              left join users cu on cu.id = i.client_id
              left join client_requests r on r.id = i.request_id
              -- 이 의뢰함 항목으로 만든 외주 (의뢰 지원 또는 견적 수락). 의뢰함 안내를 외주 상태에 맞춰요
              left join lateral (select c.id, c.status from contracts c
                                  where c.profile_id = i.profile_id
                                    and ((i.request_id is not null and c.request_id = i.request_id)
                                         or (i.quote_id is not null and c.quote_id = i.quote_id))
                                  order by c.id desc limit 1) ic on true
            """;

    private static final RowMapper<InboxItem> ITEM = (rs, n) -> new InboxItem(
            rs.getLong("id"), rs.getLong("profile_id"), rs.getString("source"),
            rs.getObject("request_id", Long.class), rs.getString("request_status"),
            rs.getObject("client_id", Long.class),
            rs.getString("client_user_name") != null ? rs.getString("client_user_name") : rs.getString("client_name"),
            rs.getString("client_contact"), rs.getString("external_site"), rs.getString("external_url"),
            rs.getString("title"), rs.getString("body"), rs.getString("category"),
            rs.getObject("budget_min", Integer.class), rs.getObject("budget_max", Integer.class),
            rs.getObject("recruit_until", LocalDate.class), rs.getBoolean("recruit_auto"), rs.getObject("want_days", Integer.class),
            List.of(RequestRepository.strings(rs, "deliverables")),
            rs.getString("status"), rs.getObject("quote_id", Long.class), rs.getObject("thread_id", Long.class),
            rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
            rs.getString("application_status"), rs.getObject("contract_id", Long.class), rs.getString("contract_status"),
            rs.getString("quote_status"));

    private final JdbcTemplate jdbc;

    public StudioRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 마켓에서 온 의뢰(지원·초대)를 그 프로필의 의뢰함에 하나만 넣어요. 이미 있으면 그대로 */
    public void ensureMarketItem(long profileId, RequestRow r) {
        jdbc.update("""
                insert into studio_inbox (profile_id, source, request_id, client_id, title, body, category,
                                          budget_min, budget_max, work_days, deliverables)
                select ?, 'MARKET', ?, ?, ?, ?, ?, ?, ?, ?, ?::text[]
                 where not exists (select 1 from studio_inbox where profile_id = ? and request_id = ? and source = 'MARKET')
                """, profileId, r.id(), r.clientId(), r.title(), r.description(), r.category(), r.budgetMin(),
                r.budgetMax(), r.workDays(), r.deliverables(),
                profileId, r.id());
    }

    public List<InboxItem> list(long profileId, String category, String status) {
        return jdbc.query(SELECT + """
                 where i.profile_id = ?
                   and (?::varchar is null or i.category = ?)
                   and (?::varchar is null or i.status = ?)
                   and (?::varchar is not null or i.status <> 'ARCHIVED')
                   -- 선정돼서 외주가 된 의뢰는 판매 관리(내 외주 목록)로 옮겨 가요
                   and i.status <> 'ACCEPTED' and (ic.id is null or ic.status = 'CANCELLED')
                   -- 내가(또는 이 프로필 멤버가) 올린 의뢰는 내 의뢰함에 들어오지 않아요 (의뢰인 ≠ 작업자)
                   and not exists (select 1 from market_profiles op where op.id = i.profile_id and i.client_id is not null
                                     and (op.user_id = i.client_id or exists (select 1 from team_members otm
                                          where otm.team_id = op.team_id and otm.user_id = i.client_id)))
                 order by i.created_at desc, i.id desc
                """, ITEM, profileId, category, category, status, status, status);
    }

    /** 이 프로필 의뢰함의 마켓 의뢰 항목 (보관했으면 다시 꺼내요) */
    public Optional<InboxItem> findMarketItem(long profileId, long requestId) {
        jdbc.update("""
                update studio_inbox set status = 'NEW', seen_at = null, updated_at = now()
                 where profile_id = ? and request_id = ? and source = 'MARKET' and status = 'ARCHIVED'
                """, profileId, requestId);
        return jdbc.query(SELECT + " where i.profile_id = ? and i.request_id = ? and i.source = 'MARKET'", ITEM,
                profileId, requestId).stream().findFirst();
    }

    /** 열어 봤어요: 메뉴 "의뢰함" 숫자에서 빠져요 */
    public void markSeen(long id) {
        jdbc.update("update studio_inbox set seen_at = now() where id = ? and seen_at is null", id);
    }

    /** 내가 지원한 의뢰처럼 내가 넣은 항목은 처음부터 본 것으로 */
    public void markSeenForRequest(long profileId, long requestId) {
        jdbc.update("""
                update studio_inbox set seen_at = now()
                 where profile_id = ? and request_id = ? and source = 'MARKET' and seen_at is null
                """, profileId, requestId);
    }

    public Optional<InboxItem> find(long id) {
        return jdbc.query(SELECT + " where i.id = ?", ITEM, id).stream().findFirst();
    }

    public void setStatus(long id, String status) {
        jdbc.update("update studio_inbox set status = ?, updated_at = now() where id = ?", status, id);
    }

    public void setQuoted(long id, long quoteId) {
        jdbc.update("update studio_inbox set status = 'QUOTED', quote_id = ?, updated_at = now() where id = ?", quoteId, id);
    }

    /** 이 프로필의 이 의뢰 항목 상태 바꾸기 (결정·거절 때) */
    public void markForRequest(long profileId, long requestId, String status) {
        jdbc.update("""
                update studio_inbox set status = ?, updated_at = now()
                 where profile_id = ? and request_id = ? and source = 'MARKET'
                """, status, profileId, requestId);
    }

    /** 대화방에서 견적을 보냈을 때, 같은 의뢰의 의뢰함 항목을 QUOTED 로 (있으면) */
    public void markQuotedForRequest(long profileId, long requestId, long quoteId) {
        jdbc.update("""
                update studio_inbox set status = 'QUOTED', quote_id = ?, updated_at = now()
                 where profile_id = ? and request_id = ? and status in ('NEW', 'QUESTION', 'QUOTED')
                """, quoteId, profileId, requestId);
    }

    /** 질문을 보냈을 때 (NEW 일 때만 QUESTION 으로) */
    public void markQuestionForRequest(long profileId, long requestId) {
        jdbc.update("""
                update studio_inbox set status = 'QUESTION', updated_at = now()
                 where profile_id = ? and request_id = ? and status = 'NEW'
                """, profileId, requestId);
    }

    /** 견적이 수락·거절되면 그 견적을 보낸 의뢰함 항목도 */
    public void markByQuote(long quoteId, String status) {
        jdbc.update("update studio_inbox set status = ?, updated_at = now() where quote_id = ?", status, quoteId);
    }
}
