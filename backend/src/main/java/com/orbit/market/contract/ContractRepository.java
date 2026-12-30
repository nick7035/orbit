package com.orbit.market.contract;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.market.contract.ContractDtos.ContractDraft;
import com.orbit.market.contract.ContractDtos.ContractListItem;
import com.orbit.market.contract.ContractDtos.DisputeView;
import com.orbit.market.contract.ContractDtos.MilestoneDraft;
import com.orbit.market.contract.ContractDtos.ReviewView;
import com.orbit.market.contract.ContractDtos.Role;
import com.orbit.market.contract.ContractDtos.SubmissionView;

/**
 * 외주 진행 읽고 쓰기 (V27·V33: contracts · milestones · milestone_submissions · payments · settlements ·
 * revenue_shares · reviews · disputes · market_threads).
 *
 * <p>돈은 의뢰인이 작업자에게 직접 보내요. payments 는 계약금, settlements 는 계약금(DEPOSIT)·단계 잔금(MILESTONE)의
 * "보냈어요(SENT) / 받았어요(PAID)" 기록이에요.
 *
 * <p>이름 보여 주기 규칙: 사람은 닉네임이 있으면 닉네임, 없으면 이름. 작업자는 팀 프로필이면 팀 이름.
 */
@Repository
public class ContractRepository {

    private static final String PERSON_NAME = "coalesce(nullif(%s.nickname, ''), %s.name)";

    private final JdbcTemplate jdbc;

    public ContractRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 내부에서 쓰는 한 줄 모양 ─────────────────────────────────

    record ProfileRow(long id, Long userId, Long teamId, boolean available) {
    }

    record ContractRow(long id, long clientId, long profileId, Long teamId, Long profileUserId, String source,
                       String title, String status, int totalAmount, int revisions, int revisionsUsed, int feePct,
                       int autoApproveDays, int depositPct, String transferGuide, String payMode, OffsetDateTime createdAt,
                       OffsetDateTime startedAt, OffsetDateTime completedAt, String clientName, String workerName) {
    }

    record MilestoneRow(long id, long contractId, int sortOrder, String title, int ratioPct, LocalDate dueDate,
                        String status, int revisionCount, OffsetDateTime submittedAt, OffsetDateTime approvedAt,
                        OffsetDateTime autoApproveAt) {
    }

    record PaymentRow(long id, long contractId, String orderId, int amount, String status, String provider,
                      OffsetDateTime sentAt, OffsetDateTime paidAt, OffsetDateTime createdAt, int refundedAmount) {
    }

    record SettlementRow(long id, long milestoneId, int gross, int fee, int amount, String status,
                         OffsetDateTime sentAt, OffsetDateTime paidAt) {
    }

    // ── 프로필 · 팀 ───────────────────────────────────────────

    public Optional<ProfileRow> findProfile(long profileId) {
        return one(jdbc.query("select id, user_id, team_id, available from market_profiles where id = ?",
                (rs, i) -> new ProfileRow(rs.getLong("id"), rs.getObject("user_id", Long.class),
                        rs.getObject("team_id", Long.class), rs.getBoolean("available")), profileId));
    }

    public boolean isTeamMember(Long teamId, long userId) {
        if (teamId == null) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from team_members where team_id = ? and user_id = ?)",
                Boolean.class, teamId, userId));
    }

    /** 팀장·관리자인지 (마켓 프로필 관리와 같은 기준) */
    public boolean isTeamManager(Long teamId, long userId) {
        if (teamId == null) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from team_members where team_id = ? and user_id = ? and role in ('LEADER', 'MANAGER'))",
                Boolean.class, teamId, userId));
    }

    /** 돈을 받는 사람: 개인 프로필은 본인, 팀 프로필은 팀장 */
    public Long defaultEarner(long contractId) {
        List<Long> rows = jdbc.queryForList("""
                select coalesce(p.user_id, (select tm.user_id from team_members tm
                                             where tm.team_id = p.team_id and tm.role = 'LEADER' order by tm.joined_at limit 1))
                  from contracts c join market_profiles p on p.id = c.profile_id where c.id = ?
                """, Long.class, contractId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Long> teamMemberIds(long teamId) {
        return jdbc.queryForList("select user_id from team_members where team_id = ?", Long.class, teamId);
    }

    // ── 계약 만들기 ──────────────────────────────────────────

    public long insertContract(ContractDraft d, Long teamId, String optionsJson, int depositPct, String transferGuide,
                               String payMode, int feePct) {
        return jdbc.queryForObject("""
                insert into contracts (client_id, profile_id, team_id, source, request_id, package_id,
                                       application_id, quote_id, title, total_amount, revisions, options,
                                       deposit_pct, transfer_guide, fee_pct, pay_mode)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                returning id
                """, Long.class,
                d.clientId(), d.profileId(), teamId, d.source().name(), d.requestId(), d.packageId(),
                d.applicationId(), d.quoteId(), d.title().strip(), d.totalAmount(), d.revisions(), optionsJson,
                depositPct, transferGuide, feePct, payMode);
    }

    /** 같은 의뢰인·같은 패키지 구매를 한 줄로 세워요 (두 번 눌러도 대기 계약이 하나만 생기게, 트랜잭션 끝나면 풀려요) */
    public void lockPurchase(long clientId, long packageId) {
        jdbc.query("select pg_advisory_xact_lock(hashtext('orbit.market.buy'), hashtext(? || ':' || ?))",
                rs -> null, clientId, packageId);
    }

    /** 같은 의뢰인·패키지·금액·옵션으로 만든, 아직 계약금을 안 보낸 대기 계약 (있으면 그대로 써요) */
    public Optional<long[]> findSamePendingPurchase(long clientId, long packageId, int totalAmount, String optionsJson) {
        return one(jdbc.query("""
                select c.id, p.id as payment_id from contracts c join payments p on p.contract_id = c.id
                 where c.client_id = ? and c.package_id = ? and c.status = 'PENDING_PAYMENT' and p.status = 'READY'
                   and c.total_amount = ? and c.options = ?::jsonb
                 order by c.id desc limit 1
                """, (rs, i) -> new long[] {rs.getLong("id"), rs.getLong("payment_id")},
                clientId, packageId, totalAmount, optionsJson));
    }

    /**
     * 같은 의뢰인이 같은 서비스(어느 패키지든)로 이미 결제해서 진행 중인 외주 (완료·취소 전).
     * 있으면 또 사지 못하게 막아요 — 같은 주문이 여러 번 결제돼 외주·대화방이 겹치지 않게.
     */
    public Optional<Long> findLivePurchase(long clientId, long packageId) {
        return jdbc.queryForList("""
                select c.id from contracts c
                 where c.client_id = ? and c.status = 'IN_PROGRESS'
                   and c.package_id in (select k2.id from service_packages k2
                                         where k2.service_id = (select k.service_id from service_packages k where k.id = ?))
                 order by c.id desc limit 1
                """, Long.class, clientId, packageId).stream().findFirst();
    }

    /** 같은 의뢰인·패키지로 만든, 아직 계약금을 안 보낸 대기 계약들 (다시 골라서 새로 만들 때 취소해요) */
    public List<Long> findPendingPurchases(long clientId, long packageId) {
        return jdbc.queryForList("""
                select c.id from contracts c join payments p on p.contract_id = c.id
                 where c.client_id = ? and c.package_id = ? and c.status = 'PENDING_PAYMENT' and p.status = 'READY'
                """, Long.class, clientId, packageId);
    }

    public String orderIdOf(long paymentId) {
        return jdbc.queryForObject("select order_id from payments where id = ?", String.class, paymentId);
    }

    /** 이 작업자가 마지막으로 적은 송금 안내 (새 계약에 미리 채워 줘요) */
    public String latestTransferGuide(long profileId) {
        return one(jdbc.queryForList("""
                select transfer_guide from contracts
                 where profile_id = ? and transfer_guide is not null
                 order by updated_at desc, id desc limit 1
                """, String.class, profileId)).orElse(null);
    }

    public void updateTransferGuide(long contractId, String guide) {
        jdbc.update("update contracts set transfer_guide = ?, updated_at = now() where id = ?", guide, contractId);
    }

    /** 계약금 비율 바꾸기 (보내기 전 READY 일 때만). 바뀐 줄 수 */
    public int updateDeposit(long contractId, int depositPct, int amount) {
        int n = jdbc.update("""
                update payments set amount = ? where contract_id = ? and status = 'READY'
                """, amount, contractId);
        if (n > 0) {
            jdbc.update("update contracts set deposit_pct = ?, updated_at = now() where id = ?", depositPct, contractId);
        }
        return n;
    }

    /** 단계 저장. 순서(sort_order)는 목록 순서대로 1, 2, 3… */
    public void insertMilestones(long contractId, List<MilestoneDraft> milestones) {
        int order = 1;
        for (MilestoneDraft m : milestones) {
            jdbc.update("""
                    insert into milestones (contract_id, title, ratio_pct, due_date, sort_order)
                    values (?, ?, ?, ?, ?)
                    """, contractId, m.title().strip(), m.ratioPct(),
                    m.dueDate() == null ? null : Date.valueOf(m.dueDate()), order++);
        }
    }

    /** 계약금 기록 준비 (READY). provider = DIRECT (직접 송금) */
    public void insertPayment(long contractId, int amount, String orderId) {
        jdbc.update("""
                insert into payments (contract_id, amount, provider, order_id, status)
                values (?, ?, 'DIRECT', ?, 'READY')
                """, contractId, amount, orderId);
    }

    /**
     * 이 외주(c)로 이어진 문의 대화방: 의뢰로 시작했으면 그 의뢰의 방, 견적이면 견적을 받은 방, 서비스 구매면 그 서비스에 문의하던 방.
     * 이미 다른 외주에 이어진 방은 빼요.
     */
    private static final String INQUIRY_THREAD = """
            (select it.id from market_threads it
              where it.client_id = c.client_id and it.profile_id = c.profile_id and it.contract_id is null
                and case when c.request_id is not null then it.request_id = c.request_id
                         when c.quote_id is not null then it.id = (select iq.thread_id from quotes iq where iq.id = c.quote_id)
                         else it.service_id = (select ip.service_id from service_packages ip where ip.id = c.package_id) end
              order by it.last_at desc, it.id desc limit 1)""";

    /** 외주(c)의 대화방. 결제 전이면 문의하던 방 */
    private static final String THREAD_OF_CONTRACT =
            "coalesce((select ct.id from market_threads ct where ct.contract_id = c.id), " + INQUIRY_THREAD + ")";

    /** 외주를 만들 때: 문의하던 방이 있으면 그 방을 계속 쓰고, 없을 때만 새 대화방을 만들어요 */
    public void ensureThread(long contractId) {
        jdbc.update("insert into market_threads (client_id, profile_id, contract_id)"
                + " select c.client_id, c.profile_id, c.id from contracts c where c.id = ? and " + THREAD_OF_CONTRACT + " is null"
                + " on conflict do nothing", contractId);
    }

    /**
     * 외주가 시작될 때(결제·계약금 확인): 문의하던 방을 이 외주의 대화방으로 이어요 (계약당 하나).
     * 결제 전에 잇지 않는 건, 결제하지 않고 그만두거나 조건을 바꿔 다시 견적을 주고받을 수 있어서예요.
     */
    public void linkThread(long contractId) {
        jdbc.update("update market_threads t set contract_id = c.id, last_at = now() from contracts c"
                + " where c.id = ? and t.contract_id is null and t.id = " + INQUIRY_THREAD
                + " and not exists (select 1 from market_threads x where x.contract_id = c.id)", contractId);
        ensureThread(contractId);
    }

    /** 외주가 취소되면 문의하던 방은 다시 문의 방으로 돌려놔요 (취소된 외주의 방은 목록에서 빠지니까, 나눈 이야기가 사라지지 않게) */
    private void unlinkThread(long contractId) {
        jdbc.update("""
                update market_threads t set contract_id = null from contracts c
                 where c.id = ? and t.contract_id = c.id and t.created_at < c.created_at
                """, contractId);
    }

    // ── 계약 읽기 ───────────────────────────────────────────

    private static final String CONTRACT_SELECT = """
            select c.id, c.client_id, c.profile_id, c.team_id, p.user_id as profile_user_id, c.source,
                   coalesce(c.title, '외주 #' || c.id) as title, c.status, c.total_amount, c.revisions,
                   c.revisions_used, c.fee_pct, c.auto_approve_days, c.deposit_pct, c.transfer_guide, c.pay_mode,
                   c.created_at, c.started_at, c.completed_at,
                   %s as client_name,
                   coalesce(t.name, %s) as worker_name
              from contracts c
              join market_profiles p on p.id = c.profile_id
              join users cu on cu.id = c.client_id
              left join teams t on t.id = p.team_id
              left join users pu on pu.id = p.user_id
            """.formatted(PERSON_NAME.formatted("cu", "cu"), PERSON_NAME.formatted("pu", "pu"));

    public Optional<ContractRow> findContract(long contractId) {
        return one(jdbc.query(CONTRACT_SELECT + " where c.id = ?", (rs, i) -> contractRow(rs), contractId));
    }

    /** 같은 계약을 동시에 바꾸지 못하게 잠가요 (트랜잭션 안에서) */
    public void lockContract(long contractId) {
        jdbc.query("select id from contracts where id = ? for update", rs -> null, contractId);
    }

    // ── 서비스 주문 수락 (V62) ───────────────────────────────

    /** 수락됐다고 표시 (이미 수락됐으면 그대로). 바뀌었으면 1 */
    public int markAccepted(long contractId) {
        return jdbc.update("update contracts set accepted_at = now(), updated_at = now() where id = ? and accepted_at is null",
                contractId);
    }

    /** 작업자 수락을 기다리는지: 결제(또는 계약금 확인)까지 끝났는데 아직 수락하지 않은 외주 */
    public boolean awaitingAcceptance(long contractId) {
        Boolean b = jdbc.queryForObject(
                "select status = 'IN_PROGRESS' and accepted_at is null from contracts where id = ?", Boolean.class, contractId);
        return Boolean.TRUE.equals(b);
    }

    /** 이 외주의 대화방 id. 결제 전이면 문의하던 방 */
    public Optional<Long> threadOf(long contractId) {
        return jdbc.queryForList("select " + THREAD_OF_CONTRACT + " from contracts c where c.id = ?", Long.class, contractId)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public List<MilestoneRow> findMilestones(long contractId) {
        return jdbc.query("""
                select id, contract_id, sort_order, title, ratio_pct, due_date, status, revision_count,
                       submitted_at, approved_at, auto_approve_at
                  from milestones where contract_id = ? order by sort_order, id
                """, (rs, i) -> milestoneRow(rs), contractId);
    }

    public Optional<MilestoneRow> findMilestone(long milestoneId) {
        return one(jdbc.query("""
                select id, contract_id, sort_order, title, ratio_pct, due_date, status, revision_count,
                       submitted_at, approved_at, auto_approve_at
                  from milestones where id = ?
                """, (rs, i) -> milestoneRow(rs), milestoneId));
    }

    public Map<Long, List<SubmissionView>> findSubmissions(long contractId) {
        Map<Long, List<SubmissionView>> out = new LinkedHashMap<>();
        jdbc.query("""
                select s.id, s.milestone_id, s.note, %s as submitted_by, s.submitted_at,
                       s.response, s.response_note, s.responded_at
                  from milestone_submissions s
                  join milestones m on m.id = s.milestone_id
                  left join users u on u.id = s.submitted_by
                 where m.contract_id = ?
                 order by s.submitted_at, s.id
                """.formatted(PERSON_NAME.formatted("u", "u")), rs -> {
            out.computeIfAbsent(rs.getLong("milestone_id"), k -> new ArrayList<>()).add(new SubmissionView(
                    rs.getLong("id"), rs.getString("note"), rs.getString("submitted_by"),
                    rs.getObject("submitted_at", OffsetDateTime.class), rs.getString("response"),
                    rs.getString("response_note"), rs.getObject("responded_at", OffsetDateTime.class)));
        }, contractId);
        return out;
    }

    /** 단계 잔금 기록 (단계 id → 기록). 계약금(DEPOSIT)은 빼요 */
    public Map<Long, SettlementRow> findSettlements(long contractId) {
        Map<Long, SettlementRow> out = new LinkedHashMap<>();
        jdbc.query("""
                select s.id, s.milestone_id, coalesce(s.gross, s.amount + s.fee) as gross, s.fee, s.amount, s.status,
                       s.sent_at, s.paid_at
                  from settlements s
                 where s.contract_id = ? and s.kind = 'MILESTONE'
                """, rs -> {
            out.put(rs.getLong("milestone_id"), settlementRow(rs));
        }, contractId);
        return out;
    }

    public Optional<SettlementRow> findMilestoneSettlement(long milestoneId) {
        return one(jdbc.query("""
                select s.id, s.milestone_id, coalesce(s.gross, s.amount + s.fee) as gross, s.fee, s.amount, s.status,
                       s.sent_at, s.paid_at
                  from settlements s where s.milestone_id = ?
                """, (rs, i) -> settlementRow(rs), milestoneId));
    }

    /** 아직 받았다고 확인하지 않은 잔금이 있는지 */
    public boolean unpaidSettlementExists(long contractId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from settlements where contract_id = ? and status in ('PENDING', 'SENT'))",
                Boolean.class, contractId));
    }

    /** 의뢰인이 보낸 돈 합계 (작업자가 받았다고 확인한 것만: 계약금 + 잔금) */
    public int receivedTotal(long contractId) {
        Integer n = jdbc.queryForObject(
                "select coalesce(sum(gross), 0) from settlements where contract_id = ? and status = 'PAID'",
                Integer.class, contractId);
        return n == null ? 0 : n;
    }

    // ── 결제 ────────────────────────────────────────────────

    private static final String PAYMENT_SELECT =
            "select id, contract_id, order_id, amount, status, provider, sent_at, paid_at, created_at, refunded_amount from payments ";

    public Optional<PaymentRow> findPaymentByOrder(String orderId) {
        return one(jdbc.query(PAYMENT_SELECT + "where order_id = ?", (rs, i) -> paymentRow(rs), orderId));
    }

    /** 계약의 결제 (가장 최근 것) */
    public Optional<PaymentRow> findPayment(long contractId) {
        return one(jdbc.query(PAYMENT_SELECT + "where contract_id = ? order by id desc limit 1",
                (rs, i) -> paymentRow(rs), contractId));
    }

    /** 의뢰인: 계약금 보냈어요. READY → SENT. 바뀐 줄 수 */
    public int markDepositSent(String orderId) {
        return jdbc.update("""
                update payments set status = 'SENT', sent_at = now(), reminded_at = null
                 where order_id = ? and status = 'READY'
                """, orderId);
    }

    /** 작업자: 계약금 받았어요. READY·SENT → PAID. 바뀐 줄 수 */
    public int markDepositReceived(long paymentId) {
        return jdbc.update("""
                update payments set status = 'PAID', paid_at = now(), method = 'TRANSFER'
                 where id = ? and status in ('READY', 'SENT')
                """, paymentId);
    }

    /** 안전결제: 모의 결제 완료. READY/SENT → PAID (이미 결제됐으면 0) */
    public int markEscrowPaid(long paymentId, String method) {
        return jdbc.update("""
                update payments set status = 'PAID', paid_at = now(), method = ?, provider = 'MOCK'
                 where id = ? and status in ('READY', 'SENT')
                """, method, paymentId);
    }

    // ── 결제 뒤 취소 (안전결제) ─────────────────────────────────

    record CancelRow(long id, String requestedRole, String reason, int refundAmount, String status,
                     OffsetDateTime createdAt) {
    }

    /** 보관 중인 돈 = 결제액 − 환불 − 이미 지급된 단계 금액. 결제 전이면 0 */
    public int heldAmount(long contractId) {
        List<Integer> rows = jdbc.queryForList("""
                select p.amount - p.refunded_amount
                       - coalesce((select sum(s.gross) from settlements s where s.contract_id = p.contract_id and s.status = 'PAID'), 0)
                  from payments p where p.contract_id = ? and p.status = 'PAID'
                """, Integer.class, contractId);
        return rows.isEmpty() || rows.get(0) == null ? 0 : Math.max(0, rows.get(0));
    }

    /** 납품이 한 번이라도 있었는지 */
    public boolean hasSubmissions(long contractId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from milestone_submissions s join milestones m on m.id = s.milestone_id
                                where m.contract_id = ?)
                """, Boolean.class, contractId));
    }

    /** 환불 기록: 환불액을 적고 상태를 REFUNDED(전액) / PARTIAL_REFUNDED 로 */
    public void refundPayment(long contractId, int refund) {
        jdbc.update("""
                update payments set refunded_amount = ?, refunded_at = now(),
                       status = case when ? >= amount then 'REFUNDED' else 'PARTIAL_REFUNDED' end
                 where contract_id = ? and status = 'PAID'
                """, refund, refund, contractId);
    }

    /** 진행 중인 계약 취소 (결제 뒤). 바뀐 줄 수. 팀 공간은 보관해요 (V61) */
    public int cancelInProgress(long contractId) {
        int n = jdbc.update("""
                update contracts set status = 'CANCELLED', cancelled_at = now(), updated_at = now()
                 where id = ? and status = 'IN_PROGRESS'
                """, contractId);
        unlinkThread(contractId);
        archiveWorkspace(contractId);
        return n;
    }

    /** 외주가 끝나면 그 팀 공간을 보관해요 (지우지 않아요. 팀 목록에서 "지난 외주" 로) */
    public void archiveWorkspace(long contractId) {
        jdbc.update("""
                update teams set archived_at = now()
                 where id = (select workspace_team_id from contracts where id = ?) and archived_at is null
                """, contractId);
    }

    public Optional<CancelRow> findOpenCancel(long contractId) {
        return one(jdbc.query(CANCEL_SELECT + " where contract_id = ? and status = 'OPEN'", (rs, i) -> cancelRow(rs), contractId));
    }

    public Optional<CancelRow> latestCancel(long contractId) {
        return one(jdbc.query(CANCEL_SELECT + " where contract_id = ? order by id desc limit 1", (rs, i) -> cancelRow(rs), contractId));
    }

    public void insertCancel(long contractId, long userId, String role, String reason, int refund) {
        jdbc.update("""
                insert into contract_cancel_requests (contract_id, requested_by, requested_role, reason, refund_amount)
                values (?, ?, ?, ?, ?)
                """, contractId, userId, role, reason, refund);
    }

    /** OPEN 인 제안을 끝내요 (ACCEPTED·DECLINED·WITHDRAWN). 바뀐 줄 수 */
    public int closeCancel(long contractId, String status) {
        return jdbc.update("""
                update contract_cancel_requests set status = ?, responded_at = now()
                 where contract_id = ? and status = 'OPEN'
                """, status, contractId);
    }

    /** 답이 없는 채 hours 시간이 지난 취소 요청의 외주 */
    public List<Long> dueCancelRequests(long hours) {
        return jdbc.queryForList("""
                select r.contract_id from contract_cancel_requests r
                 where r.status = 'OPEN' and r.created_at <= now() - make_interval(hours => ?)
                   -- 분쟁이 열려 있으면 자동 취소도 멈춰요 (자동 승인과 같아요)
                   and not exists (select 1 from disputes d where d.contract_id = r.contract_id and d.status = 'OPEN')
                """, Long.class, (int) hours);
    }

    private static final String CANCEL_SELECT =
            "select id, requested_role, reason, refund_amount, status, created_at from contract_cancel_requests";

    private static CancelRow cancelRow(ResultSet rs) throws SQLException {
        return new CancelRow(rs.getLong("id"), rs.getString("requested_role"), rs.getString("reason"),
                rs.getInt("refund_amount"), rs.getString("status"), rs.getObject("created_at", OffsetDateTime.class));
    }

    public void cancelPayment(long contractId) {
        jdbc.update("""
                update payments set status = 'CANCELLED' where contract_id = ? and status in ('READY', 'SENT')
                """, contractId);
    }

    // ── 계약 상태 ────────────────────────────────────────────

    public void startContract(long contractId) {
        jdbc.update("""
                update contracts set status = 'IN_PROGRESS', started_at = now(), updated_at = now()
                 where id = ? and status = 'PENDING_PAYMENT'
                """, contractId);
        linkThread(contractId);
    }

    public void cancelContract(long contractId) {
        jdbc.update("""
                update contracts set status = 'CANCELLED', cancelled_at = now(), updated_at = now()
                 where id = ? and status = 'PENDING_PAYMENT'
                """, contractId);
        unlinkThread(contractId);
    }

    /**
     * 의뢰(B)로 시작한 계약이 계약금 전에 취소되면, 의뢰인이 다시 고를 수 있게 의뢰를 되돌려요.
     * 의뢰 AWARDED → CLOSED(모집 마감, 결정은 가능), 고른 지원 → REJECTED, 결정 때 미선정된 지원 → PENDING.
     * 의뢰로 시작한 계약이 아니면 아무것도 안 해요. 되돌렸으면 true
     */
    public boolean reopenRequestOf(long contractId) {
        // 견적으로 시작했으면 (마켓 의뢰 대화방 견적 포함) 견적을 다시 "보냄" 으로 (유효 기간 안이면 다시 수락할 수 있어요)
        jdbc.update("""
                update quotes q set status = 'SENT' from contracts c
                 where c.id = ? and q.id = c.quote_id and q.status = 'ACCEPTED'
                """, contractId);
        List<long[]> rows = jdbc.query("""
                select request_id, application_id from contracts
                 where id = ? and source = 'REQUEST' and request_id is not null and application_id is not null
                """, (rs, i) -> new long[] {rs.getLong(1), rs.getLong(2)}, contractId);
        if (rows.isEmpty()) {
            return false;
        }
        long requestId = rows.getFirst()[0];
        long applicationId = rows.getFirst()[1];
        int n = jdbc.update("""
                update client_requests set status = 'CLOSED', updated_at = now() where id = ? and status = 'AWARDED'
                """, requestId);
        if (n == 0) {
            return false;
        }
        jdbc.update("""
                update request_applications set status = 'REJECTED', updated_at = now() where id = ? and status = 'ACCEPTED'
                """, applicationId);
        jdbc.update("""
                update request_applications set status = 'PENDING', updated_at = now()
                 where request_id = ? and id <> ? and status = 'REJECTED'
                   -- 이 계약을 맺으면서 함께 떨어진 팀만 되살려요 (그 전에 의뢰인이 직접 거절한 팀은 그대로)
                   and updated_at >= (select created_at from contracts where id = ?)
                """, requestId, applicationId, contractId);
        // 의뢰함도 맞춰요: 다시 검토 중인 팀은 보관 → 새 의뢰로, 취소된 팀은 보관으로
        jdbc.update("""
                update studio_inbox i set status = 'NEW', seen_at = null, updated_at = now()
                  from request_applications a
                 where a.request_id = ? and a.status = 'PENDING' and i.request_id = a.request_id
                   and i.profile_id = a.profile_id and i.source = 'MARKET' and i.status = 'ARCHIVED'
                """, requestId);
        jdbc.update("""
                update studio_inbox i set status = 'ARCHIVED', updated_at = now()
                  from request_applications a
                 where a.id = ? and i.request_id = a.request_id and i.profile_id = a.profile_id
                   and i.source = 'MARKET' and i.status = 'ACCEPTED'
                """, applicationId);
        return true;
    }

    public void completeContract(long contractId) {
        jdbc.update("""
                update contracts set status = 'COMPLETED', completed_at = now(), updated_at = now()
                 where id = ? and status = 'IN_PROGRESS'
                """, contractId);
        archiveWorkspace(contractId);
    }

    public void addRevisionUsed(long contractId) {
        jdbc.update("update contracts set revisions_used = revisions_used + 1, updated_at = now() where id = ?",
                contractId);
    }

    /** 무료 수정 1회 늘리기. 예전에 횟수를 넘겨 쓴 외주도 꼭 1회가 남게, 쓴 횟수에서 이어 세요 */
    public void addRevisionAllowed(long contractId) {
        jdbc.update("update contracts set revisions = greatest(revisions, revisions_used) + 1, updated_at = now() where id = ?",
                contractId);
    }

    // ── 납품 · 승인 · 수정 요청 ─────────────────────────────────

    public void insertSubmission(long milestoneId, long userId, String note) {
        jdbc.update("insert into milestone_submissions (milestone_id, submitted_by, note) values (?, ?, ?)",
                milestoneId, userId, note);
    }

    /** 단계 납품됨. 자동 승인 시각 = 지금 + 계약의 auto_approve_days */
    public void markSubmitted(long milestoneId) {
        jdbc.update("""
                update milestones m
                   set status = 'SUBMITTED', submitted_at = now(),
                       auto_approve_at = now() + make_interval(days => c.auto_approve_days)
                  from contracts c
                 where m.id = ? and c.id = m.contract_id
                """, milestoneId);
    }

    /** 가장 최근 납품에 의뢰인 응답 기록 */
    public void respondLatest(long milestoneId, String response, String note, Long userId) {
        jdbc.update("""
                update milestone_submissions
                   set response = ?, response_note = ?, responded_by = ?, responded_at = now()
                 where id = (select id from milestone_submissions
                              where milestone_id = ? and response is null
                              order by submitted_at desc, id desc limit 1)
                """, response, note, userId, milestoneId);
    }

    public void markApproved(long milestoneId) {
        jdbc.update("""
                update milestones set status = 'APPROVED', approved_at = now(), auto_approve_at = null
                 where id = ?
                """, milestoneId);
    }

    public void markRevision(long milestoneId) {
        jdbc.update("""
                update milestones set status = 'REVISION', revision_count = revision_count + 1, auto_approve_at = null
                 where id = ?
                """, milestoneId);
    }

    /** 자동 승인할 단계: 납품됐고 기한이 지났고 계약이 진행 중. 열린 분쟁이 있는 외주는 멈춰요 */
    public List<Long> dueAutoApprovals() {
        return jdbc.queryForList("""
                select m.id from milestones m join contracts c on c.id = m.contract_id
                 where m.status = 'SUBMITTED' and m.auto_approve_at <= now() and c.status = 'IN_PROGRESS'
                   and not exists (select 1 from disputes d where d.contract_id = c.id and d.status = 'OPEN')
                   and not exists (select 1 from contract_cancel_requests r where r.contract_id = c.id and r.status = 'OPEN')
                 order by m.auto_approve_at
                """, Long.class);
    }

    // ── 기다리는 돈: 자동 취소 · 알림 (스케줄러) ─────────────────────

    /** 계약금을 보내지 않은 채(READY) seconds 초가 지난 대기 계약 */
    public List<Long> dueDepositExpiry(long seconds) {
        return jdbc.queryForList("""
                select c.id from contracts c join payments p on p.contract_id = c.id
                 where c.status = 'PENDING_PAYMENT' and p.status = 'READY'
                   and p.created_at <= now() - make_interval(secs => ?)
                """, Long.class, (double) seconds);
    }

    /**
     * 알림 보낼 계약금: status 상태로 seconds 초가 지났고 아직 알림을 안 보낸 것 (계약 id 목록).
     * READY 는 만든 시각, SENT 는 보냈다고 한 시각부터 재요.
     */
    public List<Long> dueDepositReminders(String status, long seconds) {
        return jdbc.queryForList("""
                select c.id from contracts c join payments p on p.contract_id = c.id
                 where c.status = 'PENDING_PAYMENT' and p.status = ? and p.reminded_at is null
                   and coalesce(p.sent_at, p.created_at) <= now() - make_interval(secs => ?)
                """, Long.class, status, (double) seconds);
    }

    /** 알림 보낼 잔금: status 상태로 seconds 초가 지났고 아직 알림을 안 보낸 것 (settlements.id 목록). PENDING 은 승인한 시각부터 */
    public List<Long> dueBalanceReminders(String status, long seconds) {
        return jdbc.queryForList("""
                select s.id from settlements s
                  join milestones m on m.id = s.milestone_id
                  join contracts c on c.id = s.contract_id
                 where s.kind = 'MILESTONE' and s.status = ? and s.reminded_at is null and c.status = 'IN_PROGRESS'
                   and coalesce(s.sent_at, m.approved_at) <= now() - make_interval(secs => ?)
                """, Long.class, status, (double) seconds);
    }

    /** 알림 보냈다고 표시. 그사이 상태가 바뀌었거나 이미 보냈으면 0 */
    public int markDepositReminded(long contractId, String status) {
        return jdbc.update("""
                update payments set reminded_at = now()
                 where contract_id = ? and status = ? and reminded_at is null
                """, contractId, status);
    }

    public int markBalanceReminded(long settlementId, String status) {
        return jdbc.update("""
                update settlements set reminded_at = now() where id = ? and status = ? and reminded_at is null
                """, settlementId, status);
    }

    /** 잔금 기록 한 줄 (알림용: 계약 id, 단계 이름, 금액, 상태) */
    public Optional<Object[]> balanceInfo(long settlementId) {
        return one(jdbc.query("""
                select s.contract_id, m.title, s.gross, s.status from settlements s join milestones m on m.id = s.milestone_id
                 where s.id = ?
                """, (rs, i) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4)}, settlementId));
    }

    // ── 정산 · 받은 돈 ───────────────────────────────────────

    /**
     * 돈 기록 만들기. milestoneId 가 null 이면 계약금(DEPOSIT).
     * paid = true 면 바로 받음(PAID), 아니면 보내기 전(PENDING). 새 id
     */
    public long insertSettlement(long contractId, Long milestoneId, long profileId, int gross, int fee, boolean paid) {
        return jdbc.queryForObject("""
                insert into settlements (contract_id, milestone_id, kind, profile_id, gross, fee, amount, status,
                                         settled_at, paid_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, case when ? then now() end, case when ? then now() end)
                returning id
                """, Long.class, contractId, milestoneId, milestoneId == null ? "DEPOSIT" : "MILESTONE", profileId,
                gross, fee, gross - fee, paid ? "PAID" : "PENDING", paid, paid);
    }

    /** 의뢰인: 단계 잔금 보냈어요. PENDING → SENT. 바뀐 줄 수 */
    public int markSettlementSent(long settlementId) {
        return jdbc.update("""
                update settlements set status = 'SENT', sent_at = now(), reminded_at = null
                 where id = ? and status = 'PENDING'
                """, settlementId);
    }

    /** 작업자: 단계 잔금 받았어요. PENDING·SENT → PAID. 바뀐 줄 수 */
    public int markSettlementReceived(long settlementId) {
        return jdbc.update("""
                update settlements set status = 'PAID', paid_at = now(), settled_at = now()
                 where id = ? and status in ('PENDING', 'SENT')
                """, settlementId);
    }

    public void insertRevenueShare(long settlementId, long userId, int amount) {
        jdbc.update("insert into revenue_shares (settlement_id, user_id, amount) values (?, ?, ?)",
                settlementId, userId, amount);
    }

    // ── 후기 · 분쟁 ──────────────────────────────────────────

    public Optional<ReviewView> findReview(long contractId) {
        return one(jdbc.query("""
                select rating, content, created_at, reply, replied_at from reviews
                 where contract_id = ? and not hidden
                """, (rs, i) -> new ReviewView(rs.getInt("rating"), rs.getString("content"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("reply"),
                rs.getObject("replied_at", OffsetDateTime.class)), contractId));
    }

    public boolean reviewExists(long contractId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from reviews where contract_id = ?)", Boolean.class, contractId));
    }

    public void insertReview(long contractId, long clientId, long profileId, int rating, String content) {
        jdbc.update("""
                insert into reviews (contract_id, client_id, profile_id, rating, content) values (?, ?, ?, ?, ?)
                """, contractId, clientId, profileId, rating, content);
    }

    public int replyReview(long contractId, String reply) {
        return jdbc.update("update reviews set reply = ?, replied_at = now() where contract_id = ?", reply, contractId);
    }

    /** 관리자가 숨긴 리뷰는 고치거나 지울 수 없어요 (지우고 다시 써서 숨김을 피하지 못하게). 아래 둘도 같아요 */
    public boolean updateReview(long contractId, int rating, String content) {
        return jdbc.update("update reviews set rating = ?, content = ? where contract_id = ? and not hidden",
                rating, content, contractId) == 1;
    }

    public boolean deleteReview(long contractId) {
        return jdbc.update("delete from reviews where contract_id = ? and not hidden", contractId) == 1;
    }

    public boolean deleteReply(long contractId) {
        return jdbc.update("update reviews set reply = null, replied_at = null"
                + " where contract_id = ? and not hidden and reply is not null", contractId) == 1;
    }

    public List<DisputeView> findDisputes(long contractId) {
        return jdbc.query("""
                select d.id, d.reason, d.detail, d.status, d.resolution, %s as opened_by, d.created_at,
                       case when d.opened_by = c.client_id then 'CLIENT' else 'WORKER' end as opened_role
                  from disputes d left join users u on u.id = d.opened_by
                  join contracts c on c.id = d.contract_id
                 where d.contract_id = ? order by d.created_at desc
                """.formatted(PERSON_NAME.formatted("u", "u")),
                (rs, i) -> new DisputeView(rs.getLong("id"), rs.getString("reason"), rs.getString("detail"),
                        rs.getString("status"), rs.getString("opened_by"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getString("opened_role"),
                        rs.getString("resolution")), contractId);
    }

    /** 다시 열린 의뢰에서 검토 중으로 돌아온 지원 팀의 사람들 (알림용) */
    public List<Long> revivedApplicantUsers(long contractId) {
        return jdbc.queryForList("""
                select p.user_id from request_applications a join contracts c on c.request_id = a.request_id
                  join market_profiles p on p.id = a.profile_id
                 where c.id = ? and a.status = 'PENDING' and a.id <> c.application_id and p.user_id is not null
                union
                select tm.user_id from request_applications a join contracts c on c.request_id = a.request_id
                  join market_profiles p on p.id = a.profile_id join team_members tm on tm.team_id = p.team_id
                 where c.id = ? and a.status = 'PENDING' and a.id <> c.application_id
                """, Long.class, contractId, contractId);
    }

    /** 멈춘 사이 확정 기한이 지났어도 풀자마자 돈이 나가지 않게, 적어도 하루는 확인할 시간을 줘요 */
    public static final String KEEP_A_DAY = "update market.milestones set auto_approve_at = greatest(auto_approve_at, now() + interval '1 day')"
            + " where contract_id = ? and status = 'SUBMITTED' and auto_approve_at is not null";

    /** 자동 확정을 멈춘 쪽 (CLIENT / WORKER) */
    public java.util.Optional<String> openDisputeRole(long contractId) {
        return jdbc.queryForList("""
                select case when d.opened_by = c.client_id then 'CLIENT' else 'WORKER' end
                  from disputes d join contracts c on c.id = d.contract_id
                 where d.contract_id = ? and d.status = 'OPEN'
                """, String.class, contractId).stream().findFirst();
    }

    public void resolveDispute(long contractId) {
        jdbc.update("update disputes set status = 'RESOLVED', resolved_at = now() where contract_id = ? and status = 'OPEN'", contractId);
        jdbc.update(KEEP_A_DAY, contractId);
    }

    public boolean openDisputeExists(long contractId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from disputes where contract_id = ? and status = 'OPEN')",
                Boolean.class, contractId));
    }

    public long insertDispute(long contractId, Long milestoneId, long userId, String reason) {
        return jdbc.queryForObject("""
                insert into disputes (contract_id, milestone_id, opened_by, reason) values (?, ?, ?, ?) returning id
                """, Long.class, contractId, milestoneId, userId, reason);
    }

    // ── 내 외주 목록 ─────────────────────────────────────────

    public List<ContractListItem> findMine(long userId) {
        return jdbc.query("""
                select c.id, coalesce(c.title, '외주 #' || c.id) as title, c.status, c.total_amount, c.created_at,
                       (c.client_id = ?) as is_client,
                       """ + THREAD_OF_CONTRACT + """
                        as thread_id,
                       %s as client_name,
                       coalesce(t.name, %s) as worker_name,
                       (select count(*) from milestones m where m.contract_id = c.id) as total,
                       (select count(*) from milestones m where m.contract_id = c.id and m.status = 'APPROVED') as approved,
                       exists (select 1 from milestones m where m.contract_id = c.id and m.status = 'SUBMITTED') as has_submitted,
                       exists (select 1 from milestones m where m.contract_id = c.id and m.status in ('WAITING', 'REVISION')) as has_todo,
                       coalesce((select p2.status from payments p2 where p2.contract_id = c.id order by p2.id desc limit 1), '') as deposit_status,
                       exists (select 1 from settlements st where st.contract_id = c.id and st.status = 'PENDING') as balance_to_send,
                       exists (select 1 from settlements st where st.contract_id = c.id and st.status = 'SENT') as balance_sent,
                       (select count(*) from milestones m where m.contract_id = c.id and m.status = 'SUBMITTED') as submitted,
                       (select m.status from milestones m where m.contract_id = c.id
                         order by m.sort_order desc, m.id desc limit 1) as last_status,
                       (select count(*) from tasks tk where tk.team_id = c.workspace_team_id) as task_total,
                       (select count(*) from tasks tk join task_columns tc on tc.id = tk.column_id
                         where tk.team_id = c.workspace_team_id and tc.is_done) as task_done,
                       (select coalesce(sum(case when tc.is_done then 1.0
                                                 when tc.stage = 'REVIEW' then 0.7
                                                 when tc.stage = 'IN_PROGRESS' then 0.3
                                                 else 0 end), 0)
                          from tasks tk join task_columns tc on tc.id = tk.column_id
                         where tk.team_id = c.workspace_team_id) as task_score,
                       (c.status = 'IN_PROGRESS' and c.accepted_at is null) as awaiting_accept,
                       c.profile_id, (c.status in ('PENDING_PAYMENT', 'IN_PROGRESS') and c.accepted_at is null) as undecided,
                       case when c.client_id = ? then (select count(*) from market.devlogs d where d.contract_id = c.id
                                                         and d.status = 'SHARED' and d.read_at is null) else 0 end as unread_logs,
                       late.title as overdue_step,
                       coalesce((now() at time zone 'Asia/Seoul')::date - late.due_date, 0) as overdue_days
                  from contracts c
                  left join lateral (
                      -- 차례가 온 단계(앞 단계 모두 승인)의 마감이 지났는데 납품이 없으면 (12/17 마감 지연 표시)
                      select m.title, m.due_date from milestones m
                       where m.contract_id = c.id and c.status = 'IN_PROGRESS' and c.accepted_at is not null
                         and m.status in ('WAITING', 'REVISION')
                         and m.due_date < (now() at time zone 'Asia/Seoul')::date
                         and not exists (select 1 from milestones m2 where m2.contract_id = m.contract_id
                                           and m2.sort_order < m.sort_order and m2.status <> 'APPROVED')
                       order by m.sort_order limit 1) late on true
                  join market_profiles p on p.id = c.profile_id
                  join users cu on cu.id = c.client_id
                  left join teams t on t.id = p.team_id
                  left join users pu on pu.id = p.user_id
                 where (c.client_id = ? or p.user_id = ?
                        or exists (select 1 from team_members tm where tm.team_id = c.team_id and tm.user_id = ?))
                   and not exists (select 1 from market_contract_hidden h where h.contract_id = c.id and h.user_id = ?)
                 order by c.created_at desc, c.id desc
                """.formatted(PERSON_NAME.formatted("cu", "cu"), PERSON_NAME.formatted("pu", "pu")), (rs, i) -> {
            boolean client = rs.getBoolean("is_client");
            String status = rs.getString("status");
            String deposit = rs.getString("deposit_status");
            boolean running = "IN_PROGRESS".equals(status);
            boolean awaitingAccept = rs.getBoolean("awaiting_accept");
            // 내 차례: 의뢰인 = 계약금 보내기·납품 확인·잔금 보내기, 작업자 = 주문 수락·계약금·잔금 받았는지 확인·다음 단계 납품
            boolean waiting = client
                    ? ("PENDING_PAYMENT".equals(status) && "READY".equals(deposit))
                            || (running && (rs.getBoolean("has_submitted") || rs.getBoolean("balance_to_send")))
                    : awaitingAccept
                            || ("PENDING_PAYMENT".equals(status) && "SENT".equals(deposit))
                            || (running && rs.getBoolean("balance_sent"))
                            || (running && !rs.getBoolean("has_submitted") && rs.getBoolean("has_todo"));
            int total = rs.getInt("total");
            int approved = rs.getInt("approved");
            int submitted = rs.getInt("submitted");
            int taskTotal = rs.getInt("task_total");
            int taskDone = rs.getInt("task_done");
            return new ContractListItem(rs.getLong("id"), rs.getString("title"), status,
                    client ? Role.CLIENT : Role.WORKER,
                    client ? rs.getString("worker_name") : rs.getString("client_name"),
                    rs.getInt("total_amount"), approved, total, waiting,
                    rs.getObject("created_at", OffsetDateTime.class),
                    submitted, taskDone, taskTotal, progressPct(status, awaitingAccept, approved, submitted, total, rs.getString("last_status"),
                            rs.getDouble("task_score"), taskTotal),
                    awaitingAccept, rs.getInt("overdue_days"), rs.getString("overdue_step"),
                    rs.getInt("unread_logs"), rs.getObject("thread_id", Long.class),
                    rs.getLong("profile_id"), rs.getBoolean("undecided"));
        }, userId, userId, userId, userId, userId, userId);
    }

    /**
     * 실제 진행률 (0~100). 승인한 단계는 1, 납품해서 확인을 기다리는 단계는 0.8 로 세고,
     * 외주 팀 공간의 할 일 완료 비율과 견줘 더 앞선 쪽을 보여 줘요 (의뢰인 승인 전에도 실제 작업이 막대에 보이게).
     * 완료된 외주만 100 이고, 그 전에는 99 까지예요.
     */
    /**
     * 맡은 외주 게이지: 외주 화면 위의 6단계(의뢰·문의 → 견적·결정 → 결제 → 작업 → 납품·승인 → 완료)와 같은 자리를 가리켜요.
     * 단계 하나가 20%. 결제 대기 40%, 수락 대기·작업 시작 60%, 마지막 단계 납품부터 80%, 완료 100%.
     * 작업 중에는 납품·승인한 단계와 할 일 점수(완료 1, 검토 중 0.7, 진행 중 0.3) 중 앞선 쪽만큼 60→80 사이를 채워요.
     *
     * @param lastStatus 마지막 단계(sort_order 가 가장 큰 단계)의 상태. 단계가 없으면 null
     */
    static int progressPct(String status, boolean awaitingAccept, int approved, int submitted, int milestones,
                           String lastStatus, double taskScore, int totalTasks) {
        if ("COMPLETED".equals(status)) {
            return 100;
        }
        if (!"IN_PROGRESS".equals(status)) {
            return "PENDING_PAYMENT".equals(status) ? 40 : 0;
        }
        if (awaitingAccept) {
            return 60;
        }
        boolean lastApproved = "APPROVED".equals(lastStatus);
        int approvedBeforeLast = approved - (lastApproved ? 1 : 0);
        boolean finalStage = milestones > 0 && approvedBeforeLast >= milestones - 1
                && ("SUBMITTED".equals(lastStatus) || "REVISION".equals(lastStatus) || lastApproved);
        if (finalStage) {
            // 마지막 납품을 확인하는 중 80%, 승인까지 끝나고 잔금·마무리만 남았으면 95%
            return lastApproved ? 95 : 80;
        }
        double byMilestone = milestones == 0 ? 0 : (approved + submitted * 0.8) / milestones;
        double byTasks = totalTasks == 0 ? 0 : taskScore / totalTasks;
        double work = Math.max(0, Math.min(1, Math.max(byMilestone, byTasks)));
        return Math.min(79, 60 + (int) Math.round(work * 20));
    }

    /** 취소된 외주를 내 목록에서만 숨기기 (V40). 상대의 기록은 그대로 */
    public void hideForUser(long contractId, long userId) {
        jdbc.update("insert into market_contract_hidden (contract_id, user_id) values (?, ?) on conflict do nothing",
                contractId, userId);
    }

    // ── 외주 팀 공간 ────────────────────────────────────────

    /** 이 계약의 팀 공간 (없으면 empty) */
    public Optional<Long> workspaceTeamOf(long contractId) {
        return jdbc.queryForList("select workspace_team_id from contracts where id = ? and workspace_team_id is not null",
                Long.class, contractId).stream().findFirst();
    }

    /** 팀 공간을 붙여요. 이미 붙어 있으면 0 */
    public int setWorkspaceTeam(long contractId, long teamId) {
        return jdbc.update("update contracts set workspace_team_id = ? where id = ? and workspace_team_id is null",
                teamId, contractId);
    }

    /** 이 팀 공간이 어느 외주 것인지 (팀원만 볼 수 있게 서비스에서 확인) */
    public Optional<Long> contractOfWorkspace(long teamId) {
        return jdbc.queryForList("select id from contracts where workspace_team_id = ?", Long.class, teamId)
                .stream().findFirst();
    }

    /** 팀 공간 할 일에 넣을 내용: 의뢰 원문 · 서비스 설명 · 패키지 포함 내용 · 받은 의뢰 AI 분석 */
    record WorkspaceBrief(Long requestId, String requestDescription, String serviceDescription, List<String> includes,
                          String aiAnalysis) {
    }

    public WorkspaceBrief workspaceBrief(long contractId) {
        return jdbc.queryForObject("""
                select c.request_id, r.description as request_description, s.description as service_description,
                       k.includes,
                       coalesce((select i.ai_analysis::text from studio_inbox i
                                  where i.profile_id = c.profile_id and i.request_id = c.request_id and i.ai_analysis is not null
                                  order by i.updated_at desc limit 1),
                                (select x.result::text from request_ai_analyses x
                                  where x.request_id = c.request_id and x.profile_id = c.profile_id)) as ai_analysis
                  from contracts c
                  left join client_requests r on r.id = c.request_id
                  left join service_packages k on k.id = c.package_id
                  left join services s on s.id = k.service_id
                 where c.id = ?
                """, (rs, i) -> {
            java.sql.Array inc = rs.getArray("includes");
            List<String> includes = inc == null ? List.of()
                    : java.util.Arrays.stream((Object[]) inc.getArray()).map(String::valueOf).toList();
            return new WorkspaceBrief(rs.getObject("request_id", Long.class), rs.getString("request_description"),
                    rs.getString("service_description"), includes, rs.getString("ai_analysis"));
        }, contractId);
    }

    /** 단계마다 "이 단계에서 낼 것" */
    public java.util.Map<Long, String> milestoneDescriptions(long contractId) {
        java.util.Map<Long, String> out = new java.util.HashMap<>();
        jdbc.query("select id, description from milestones where contract_id = ? and description is not null",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getLong("id"), rs.getString("description")),
                contractId);
        return out;
    }

    /** 계약 분야: 의뢰면 의뢰 분야, 서비스 구매면 서비스 분야 */
    public Optional<String> categoryOf(long contractId) {
        return jdbc.queryForList("""
                select coalesce(r.category, s.category)
                  from contracts c
                  left join client_requests r on r.id = c.request_id
                  left join service_packages k on k.id = c.package_id
                  left join services s on s.id = k.service_id
                 where c.id = ?
                """, String.class, contractId).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    // ── 도우미 ──────────────────────────────────────────────

    private static ContractRow contractRow(ResultSet rs) throws SQLException {
        return new ContractRow(rs.getLong("id"), rs.getLong("client_id"), rs.getLong("profile_id"),
                rs.getObject("team_id", Long.class), rs.getObject("profile_user_id", Long.class),
                rs.getString("source"), rs.getString("title"), rs.getString("status"), rs.getInt("total_amount"),
                rs.getInt("revisions"), rs.getInt("revisions_used"), rs.getInt("fee_pct"),
                rs.getInt("auto_approve_days"), rs.getInt("deposit_pct"), rs.getString("transfer_guide"), rs.getString("pay_mode"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("completed_at", OffsetDateTime.class),
                rs.getString("client_name"), rs.getString("worker_name"));
    }

    private static MilestoneRow milestoneRow(ResultSet rs) throws SQLException {
        return new MilestoneRow(rs.getLong("id"), rs.getLong("contract_id"), rs.getInt("sort_order"),
                rs.getString("title"), rs.getInt("ratio_pct"), rs.getObject("due_date", LocalDate.class),
                rs.getString("status"), rs.getInt("revision_count"),
                rs.getObject("submitted_at", OffsetDateTime.class), rs.getObject("approved_at", OffsetDateTime.class),
                rs.getObject("auto_approve_at", OffsetDateTime.class));
    }

    private static PaymentRow paymentRow(ResultSet rs) throws SQLException {
        return new PaymentRow(rs.getLong("id"), rs.getLong("contract_id"), rs.getString("order_id"),
                rs.getInt("amount"), rs.getString("status"), rs.getString("provider"),
                rs.getObject("sent_at", OffsetDateTime.class), rs.getObject("paid_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class), rs.getInt("refunded_amount"));
    }

    private static SettlementRow settlementRow(ResultSet rs) throws SQLException {
        return new SettlementRow(rs.getLong("id"), rs.getLong("milestone_id"), rs.getInt("gross"), rs.getInt("fee"),
                rs.getInt("amount"), rs.getString("status"), rs.getObject("sent_at", OffsetDateTime.class),
                rs.getObject("paid_at", OffsetDateTime.class));
    }

    private static <T> Optional<T> one(List<T> rows) {
        return rows.stream().findFirst();
    }

    /** 이 사람이 이 계약에서 누구인지 (없으면 empty = 볼 수 없음) */
    Optional<Role> roleOf(ContractRow c, long userId) {
        if (c.clientId() == userId) {
            return Optional.of(Role.CLIENT);
        }
        if ((c.profileUserId() != null && c.profileUserId() == userId) || isTeamMember(c.teamId(), userId)) {
            return Optional.of(Role.WORKER);
        }
        return Optional.empty();
    }
}
