package com.orbit.market.contract;

import java.security.SecureRandom;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.contract.ContractDtos.ContractDraft;
import com.orbit.market.contract.ContractDtos.ContractListItem;
import com.orbit.market.contract.ContractDtos.ContractStarted;
import com.orbit.market.contract.ContractDtos.ContractView;
import com.orbit.market.contract.ContractDtos.HelpContext;
import com.orbit.market.contract.ContractDtos.MilestoneDraft;
import com.orbit.market.contract.ContractDtos.MilestoneView;
import com.orbit.market.contract.ContractDtos.PaymentInfo;
import com.orbit.market.contract.ContractDtos.PaymentView;
import com.orbit.market.contract.ContractDtos.Person;
import com.orbit.market.contract.ContractDtos.Role;
import com.orbit.market.contract.ContractDtos.SettlementView;
import com.orbit.market.contract.ContractDtos.Source;
import com.orbit.market.contract.ContractDtos.SubmissionView;
import com.orbit.market.contract.ContractDtos.Worker;
import com.orbit.market.contract.ContractDtos.CancelRequestView;
import com.orbit.market.contract.ContractRepository.CancelRow;
import com.orbit.market.contract.ContractRepository.ContractRow;
import com.orbit.market.contract.ContractRepository.MilestoneRow;
import com.orbit.market.contract.ContractRepository.PaymentRow;
import com.orbit.market.contract.ContractRepository.ProfileRow;
import com.orbit.market.contract.ContractRepository.SettlementRow;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

import tools.jackson.databind.json.JsonMapper;

/**
 * 외주 진행 (마켓 C). 거래가 성사된 뒤부터 끝날 때까지.
 *
 * <pre>
 * 계약  PENDING_PAYMENT ──계약금 받음──▶ IN_PROGRESS ──모든 단계 승인 + 잔금 다 받음──▶ COMPLETED
 *     (계약금 대기)   └──취소──▶ CANCELLED
 * 단계  WAITING ──납품──▶ SUBMITTED ──승인 / 자동 승인──▶ APPROVED (그 단계 잔금이 생겨요)
 *                            └──수정 요청──▶ REVISION ──다시 납품──▶ SUBMITTED
 * 돈    READY/PENDING ──의뢰인 "보냈어요"──▶ SENT ──작업자 "받았어요"──▶ PAID
 *       (의뢰인이 안 눌러도 작업자가 "받았어요" 를 누를 수 있어요)
 * </pre>
 *
 * <ul>
 *   <li><b>돈은 의뢰인이 작업자에게 직접 보내요.</b> Orbit 은 돈을 받거나 보관하지 않고 "보냈어요 / 받았어요" 기록만 남겨요
 *       (플랫폼이 대금을 받아 나눠 주려면 PG 등록이나 PG 지급대행이 필요해서요)</li>
 *   <li>계약금 = 총액 × 계약금%(기본 30%, 작업자가 보내기 전에 10~50% 로 바꿀 수 있어요). 잔금은 단계 비율대로 나눠요</li>
 *   <li>수수료는 받지 않아요 (fee_pct = 0). 예전 계약의 수수료 기록은 그대로 보여요</li>
 *   <li>단계는 순서대로 납품해요 (앞 단계가 승인돼야 다음 단계)</li>
 *   <li>무료 수정 횟수를 다 쓰면 수정 요청을 막아요. 더 고치려면 메시지로 합의해요</li>
 *   <li>의뢰인에게는 팀 내부 정보(수수료·받을 돈)를 보내지 않아요</li>
 *   <li>분쟁은 절차를 아직 안 정해서 신청 기록만 남겨요 (계약·정산은 그대로)</li>
 * </ul>
 */
@Service
public class ContractService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_MILESTONES = 20; // B 의 단계 나누기(MilestonePlan)와 같게
    private static final int NOTE_MAX = 2000;
    private static final int GUIDE_MAX = 500;
    /** 외주 금액 범위 (A 서비스 가격·B 지원·견적 금액도 같은 범위) */
    public static final int MIN_AMOUNT = 1_000;
    public static final int MAX_AMOUNT = 1_000_000_000;
    static final int DEFAULT_DEPOSIT_PCT = 30;
    static final int MIN_DEPOSIT_PCT = 10;
    static final int MAX_DEPOSIT_PCT = 50;
    /** 의뢰인이 이 이유로 도움을 청하면 답이 날 때까지 자동 확정을 멈춰요 */
    private static final Set<String> HOLD_REASONS = Set.of("QUALITY", "NO_RESPONSE");

    private final ContractRepository contracts;
    private final NotificationService notifications;
    private final JsonMapper json;

    private final long depositExpireHours;
    /** 새 계약을 안전결제(에스크로)로 만들지. false 면 예전처럼 직접 송금 기록 */
    private final boolean escrow;
    /** 안전결제 수수료 (%). 단계 금액에서 빼고 작업자에게 지급해요 */
    private final int escrowFeePct;
    private final long cancelAutoHours;

    private final ContractWorkspace workspace;
    private final WorkspacePlanner planner;
    private final com.orbit.ai.AiRateLimiter aiLimiter;

    public ContractService(ContractRepository contracts, NotificationService notifications, JsonMapper json,
                           @org.springframework.beans.factory.annotation.Value("${orbit.market.deposit-expire-hours:72}")
                           long depositExpireHours, ContractWorkspace workspace, WorkspacePlanner planner,
                           @org.springframework.beans.factory.annotation.Value("${orbit.market.escrow:true}") boolean escrow,
                           @org.springframework.beans.factory.annotation.Value("${orbit.market.fee-pct:10}") int escrowFeePct,
                           @org.springframework.beans.factory.annotation.Value("${orbit.market.cancel-auto-hours:24}") long cancelAutoHours,
                           com.orbit.ai.AiRateLimiter aiLimiter) {
        this.aiLimiter = aiLimiter;
        this.escrow = escrow;
        this.escrowFeePct = Math.max(0, Math.min(50, escrowFeePct));
        this.cancelAutoHours = Math.max(1, cancelAutoHours);
        this.workspace = workspace;
        this.planner = planner;
        this.contracts = contracts;
        this.notifications = notifications;
        this.json = json;
        this.depositExpireHours = depositExpireHours;
    }

    /** READY 계약금의 자동 취소 시각 (아니면 null) */
    private java.time.OffsetDateTime dueAt(PaymentRow p) {
        return "READY".equals(p.status()) && p.createdAt() != null ? p.createdAt().plusHours(depositExpireHours) : null;
    }

    // ── 계약 만들기 (A·B 가 불러요) ─────────────────────────────

    /**
     * 계약 만들기. A(서비스 구매)·B(이 팀으로 결정, 견적 수락)가 불러요.
     * 계약(계약금 대기) + 단계 + 계약금 기록 + 문의 대화방을 한 번에 저장하고, 계약금 보내기 화면에 쓸 주문 번호를 돌려줘요.
     * 계약금은 기본 30%, 송금 안내는 이 작업자가 마지막으로 적은 것을 미리 채워요.
     *
     * <p>부르는 쪽 트랜잭션 안에서 불리면 같이 묶여요 (B 의 "결정" 이 중간에 실패하면 계약도 되돌려져요).
     */
    @Transactional
    public ContractStarted start(ContractDraft draft) {
        validate(draft);
        ProfileRow profile = contracts.findProfile(draft.profileId())
                .orElseThrow(() -> new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND));
        boolean self = (profile.userId() != null && profile.userId() == draft.clientId())
                || contracts.isTeamMember(profile.teamId(), draft.clientId());
        if (self) {
            throw new BusinessException(ErrorCode.CONTRACT_SELF);
        }
        if (draft.source() == Source.PACKAGE && !profile.available()) {
            throw new BusinessException(ErrorCode.MARKET_NOT_AVAILABLE);
        }

        String optionsJson = toJson(draft.options());
        if (draft.source() == Source.PACKAGE) {
            // 같은 서비스를 또 누르면: 똑같은 주문이면 그 대기 계약을 그대로, 옵션·금액을 바꿨으면 예전 대기 계약은 취소
            contracts.lockPurchase(draft.clientId(), draft.packageId());
            if (contracts.findLivePurchase(draft.clientId(), draft.packageId()).isPresent()) {
                throw new BusinessException(ErrorCode.CONTRACT_STATE,
                        "이 서비스로 이미 결제해서 진행 중인 외주가 있어요. 맡긴 외주에서 확인해 주세요");
            }
            var same = contracts.findSamePendingPurchase(draft.clientId(), draft.packageId(), draft.totalAmount(), optionsJson);
            if (same.isPresent()) {
                return new ContractStarted(same.get()[0], contracts.orderIdOf(same.get()[1]));
            }
            for (Long old : contracts.findPendingPurchases(draft.clientId(), draft.packageId())) {
                contracts.lockContract(old);
                contracts.cancelContract(old);
                contracts.cancelPayment(old);
            }
        }
        // 안전결제: 총액 전부를 먼저 결제(= 계약금 100%)하고 Orbit 이 보관해요. 직접 송금: 계약금 30%
        int depositPct = escrow ? 100 : DEFAULT_DEPOSIT_PCT;
        int deposit = SettlementMath.deposit(draft.totalAmount(), depositPct);
        long contractId = contracts.insertContract(draft, profile.teamId(), optionsJson, depositPct,
                escrow ? null : contracts.latestTransferGuide(draft.profileId()),
                escrow ? "ESCROW" : "DIRECT", escrow ? escrowFeePct : 0);
        contracts.insertMilestones(contractId, draft.milestones());
        String orderId = newOrderId();
        contracts.insertPayment(contractId, deposit, orderId);
        contracts.ensureThread(contractId);
        if (draft.source() != Source.PACKAGE) {
            // 의뢰(지원 결정)·견적 수락은 이미 서로 합의했어요. 서비스 주문만 결제 뒤 작업자가 수락해요 (V62)
            contracts.markAccepted(contractId);
        }
        return new ContractStarted(contractId, orderId);
    }

    private static void validate(ContractDraft d) {
        if (d == null || d.source() == null) {
            throw invalid("시작 경로(source)가 없어요");
        }
        if (d.title() == null || d.title().isBlank() || d.title().strip().length() > 200) {
            throw invalid("외주 이름은 1~200자로 적어 주세요");
        }
        if (d.totalAmount() < MIN_AMOUNT) {
            throw invalid("금액은 " + won(MIN_AMOUNT) + " 이상이어야 해요");
        }
        if (d.totalAmount() > MAX_AMOUNT) {
            throw invalid("금액은 " + won(MAX_AMOUNT) + "까지예요");
        }
        if (d.revisions() < 0) {
            throw invalid("무료 수정 횟수는 0 이상이에요");
        }
        List<MilestoneDraft> ms = d.milestones();
        if (ms == null || ms.isEmpty() || ms.size() > MAX_MILESTONES) {
            throw invalid("단계는 1~" + MAX_MILESTONES + "개예요");
        }
        for (MilestoneDraft m : ms) {
            if (m == null || m.title() == null || m.title().isBlank() || m.title().strip().length() > 200) {
                throw invalid("단계 이름을 적어 주세요");
            }
        }
        if (!SettlementMath.validRatios(ms.stream().map(MilestoneDraft::ratioPct).toList())) {
            throw invalid("단계 비율은 각각 1~100%, 모두 더해서 100%여야 해요");
        }
        boolean refOk = switch (d.source()) {
            case PACKAGE -> d.packageId() != null;
            case REQUEST -> d.requestId() != null && d.applicationId() != null;
            case QUOTE -> d.quoteId() != null;
        };
        if (!refOk) {
            throw invalid(d.source() + " 로 시작하면 " + switch (d.source()) {
                case PACKAGE -> "packageId";
                case REQUEST -> "requestId·applicationId";
                case QUOTE -> "quoteId";
            } + " 가 있어야 해요");
        }
    }

    // ── 보기 ────────────────────────────────────────────────

    /** 외주 진행 화면. 의뢰인·작업자(팀원)만, 남에게는 없는 계약처럼 */
    @Transactional(readOnly = true)
    public ContractView get(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        return view(c, role);
    }

    @Transactional(readOnly = true)
    public List<ContractListItem> mine(long userId) {
        return contracts.findMine(userId);
    }

    /** 취소된 외주를 내 목록에서 지우기 (나에게서만 숨겨요. 상대의 기록·인증 지표는 그대로) */
    @Transactional
    public void hide(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        roleOrHide(c, userId);
        if (!"CANCELLED".equals(c.status())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "취소된 외주만 목록에서 지울 수 있어요");
        }
        contracts.hideForUser(contractId, userId);
    }

    /** 계약금 보내기 화면 (의뢰인만) */
    @Transactional(readOnly = true)
    public PaymentInfo paymentInfo(String orderId, long userId) {
        PaymentRow p = contracts.findPaymentByOrder(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        ContractRow c = findContract(p.contractId());
        if (c.clientId() != userId) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND); // 남의 주문은 없는 것처럼
        }
        return new PaymentInfo(p.orderId(), c.id(), c.title(), c.workerName(), c.totalAmount(), c.payMode(), c.feePct(), c.depositPct(),
                p.amount(), p.status(), c.transferGuide(), p.sentAt(),
                "PENDING_PAYMENT".equals(c.status()) ? dueAt(p) : null, c.autoApproveDays(),
                milestoneViews(c, Role.CLIENT));
    }

    // ── 계약금 · 취소 ─────────────────────────────────────────

    /**
     * 의뢰인: 계약금 보냈어요. READY → SENT 로 표시하고 작업자에게 확인해 달라고 알려요.
     * 두 번 눌러도 한 번만 처리하고, 두 번째도 성공으로 돌려줘요.
     */
    @Transactional
    public ContractView markDepositSent(String orderId, long userId) {
        PaymentRow p = contracts.findPaymentByOrder(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        ContractRow c = findContract(p.contractId());
        if (c.clientId() != userId) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        requireDirect(c);
        contracts.lockContract(c.id());
        if (contracts.markDepositSent(orderId) == 1) {
            // 잠그기 전에 작업자가 계약금 비율을 바꿨을 수 있어서 금액은 다시 읽어요
            int amount = contracts.findPaymentByOrder(orderId).map(PaymentRow::amount).orElse(p.amount());
            notifyWorker(c, userId, "의뢰인이 계약금을 보냈다고 했어요. 받았는지 확인해 주세요",
                    "'" + c.title() + "' 계약금 " + won(amount));
        } else {
            PaymentRow now = contracts.findPaymentByOrder(orderId).orElseThrow();
            if (!"SENT".equals(now.status()) && !"PAID".equals(now.status())) {
                throw new BusinessException(ErrorCode.CONTRACT_STATE,
                        "CANCELLED".equals(now.status()) ? "취소된 외주예요" : "지금은 표시할 수 없어요 (" + now.status() + ")");
            }
        }
        return view(findContract(c.id()), Role.CLIENT);
    }

    /**
     * 작업자: 계약금 받았어요. 계약금 기록 → PAID, 계약 → IN_PROGRESS (작업 시작).
     * 의뢰인이 "보냈어요" 를 누르지 않았어도 확인할 수 있어요. 이미 받았으면 그대로 돌려줘요.
     */
    @Transactional
    public ContractView confirmDeposit(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        requireWorkerLead(c, userId);
        requireDirect(c);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        PaymentRow p = contracts.findPayment(contractId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        if ("PAID".equals(p.status()) && !"PENDING_PAYMENT".equals(c.status())) {
            return view(c, Role.WORKER);
        }
        if (!"PENDING_PAYMENT".equals(c.status()) || contracts.markDepositReceived(p.id()) != 1) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "CANCELLED".equals(c.status()) ? "취소된 외주예요" : "지금은 확인할 수 없어요");
        }
        contracts.startContract(contractId);
        contracts.markAccepted(contractId); // 직접 송금은 작업자가 계약금을 확인하는 게 곧 수락이에요
        long settlementId = contracts.insertSettlement(contractId, null, c.profileId(), p.amount(),
                SettlementMath.fee(p.amount(), c.feePct()), true);
        recordEarning(settlementId, contractId, p.amount() - SettlementMath.fee(p.amount(), c.feePct()));
        notifyClient(c, userId, "전문가가 계약금을 받았어요. 작업을 시작해요", "'" + c.title() + "' 계약금 " + won(p.amount()));
        openWorkspace(c, userId);
        return view(findContract(contractId), Role.WORKER);
    }

    /**
     * 안전결제: 의뢰인이 결제해요 (지금은 모의 결제 — 누르면 결제된 것으로 처리). 총액이 Orbit 에 보관되고 작업이 시작돼요.
     * 결제 → PAID, 계약 → IN_PROGRESS, 팀 공간 만들기. 두 번 눌러도 한 번만 처리하고 두 번째도 성공으로 돌려줘요.
     */
    @Transactional
    public ContractView payEscrow(String orderId, long userId, String method) {
        PaymentRow p = contracts.findPaymentByOrder(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        ContractRow c = findContract(p.contractId());
        if (c.clientId() != userId) {
            throw new BusinessException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        if (!isEscrow(c)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "이 외주는 직접 송금으로 진행해요");
        }
        contracts.lockContract(c.id());
        c = findContract(c.id());
        PaymentRow now = contracts.findPayment(c.id()).orElseThrow(() -> new BusinessException(ErrorCode.PAYMENT_NOT_FOUND));
        if ("PAID".equals(now.status()) && !"PENDING_PAYMENT".equals(c.status())) {
            return view(c, Role.CLIENT);
        }
        String how = "TRANSFER".equals(method) ? "TRANSFER" : "CARD";
        if (!"PENDING_PAYMENT".equals(c.status()) || contracts.markEscrowPaid(now.id(), how) != 1) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "CANCELLED".equals(c.status()) ? "취소된 외주예요" : "지금은 결제할 수 없어요");
        }
        contracts.startContract(c.id());
        if (contracts.awaitingAcceptance(c.id())) {
            // 서비스 주문: 결제는 Orbit 이 보관하고, 작업자가 수락해야 작업(팀 공간)이 시작돼요
            notifyWorker(c, userId, "새 외주가 들어왔어요. 수락하거나 거절해 주세요",
                    "'" + c.title() + "' " + won(now.amount()) + " · 수락하면 작업이 시작되고, 거절하면 전액 환불돼요");
            return view(findContract(c.id()), Role.CLIENT);
        }
        notifyWorker(c, userId, "의뢰인이 결제를 마쳤어요. 작업을 시작해 주세요",
                "'" + c.title() + "' " + won(now.amount()) + " · 단계를 확정받을 때마다 수수료 " + c.feePct() + "%를 뺀 금액이 지급돼요");
        openWorkspace(c, userId);
        return view(findContract(c.id()), Role.CLIENT);
    }

    // ── 서비스 주문 수락·거절 (작업자, V62) ────────────────────────

    /**
     * 작업자: 서비스 주문 수락. 수락하면 작업이 시작되고 팀 공간이 생겨요. 이미 수락했으면 그대로 돌려줘요.
     * (대화방 안내 메시지는 {@code OrderDecisionService} 가 보내요)
     */
    @Transactional
    public ContractView acceptOrder(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        if (!contracts.awaitingAcceptance(contractId)) {
            if ("IN_PROGRESS".equals(c.status()) || "COMPLETED".equals(c.status())) {
                return view(c, Role.WORKER);
            }
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "CANCELLED".equals(c.status()) ? "취소된 외주예요" : "의뢰인이 결제한 뒤에 수락할 수 있어요");
        }
        contracts.markAccepted(contractId);
        notifyClient(c, userId, "전문가가 외주를 수락했어요. 작업을 시작해요", "'" + c.title() + "' · 메시지로 전문가와 이야기해 보세요");
        openWorkspace(c, userId);
        return view(findContract(contractId), Role.WORKER);
    }

    /**
     * 작업자: 서비스 주문 거절. 사유를 꼭 적어요. 보관 중인 돈을 전액 의뢰인에게 환불하고 외주를 취소해요.
     * (사유는 {@code OrderDecisionService} 가 대화방 메시지로 의뢰인에게 보내요)
     */
    @Transactional
    public ContractView declineOrder(long contractId, long userId, String reason) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        requireWorkerLead(c, userId);
        String why = clean(reason);
        if (why == null || why.isBlank()) {
            throw invalid("거절하는 이유를 적어 주세요");
        }
        if (why.length() > 1000) {
            throw invalid("거절 사유는 1000자까지예요");
        }
        contracts.lockContract(contractId);
        c = findContract(contractId);
        if (!contracts.awaitingAcceptance(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "CANCELLED".equals(c.status()) ? "이미 취소된 외주예요" : "수락을 기다리는 외주만 거절할 수 있어요");
        }
        int held = contracts.heldAmount(contractId);
        if (held > 0) {
            contracts.refundPayment(contractId, held);
        }
        contracts.cancelInProgress(contractId);
        notifyClient(c, userId, "전문가가 외주를 거절했어요",
                "'" + c.title() + "' " + won(held) + " 전액 환불 · 사유: " + why);
        return view(findContract(contractId), Role.WORKER);
    }

    /** 이 외주의 대화방 (문의하던 방이 있으면 그 방) */
    @Transactional(readOnly = true)
    public Long threadOf(long contractId) {
        return contracts.threadOf(contractId).orElse(null);
    }

    /**
     * 작업자: 이 외주의 팀 공간 만들기 (계약금 확인 때 저절로 만들어져요. 예전 계약용).
     * 이미 있으면 그대로 돌려줘요.
     */
    @Transactional
    public ContractView openWorkspace(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        if (!"IN_PROGRESS".equals(c.status()) && !"COMPLETED".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, isEscrow(c) ? "결제가 끝난 뒤에 팀 공간을 만들 수 있어요" : "계약금을 받은 뒤에 팀 공간을 만들 수 있어요");
        }
        openWorkspace(c, userId);
        return view(findContract(contractId), Role.WORKER);
    }

    /**
     * 작업자: AI 로 할 일 다시 뽑기. 팀 공간에 AI 할 일 카드를 더 넣어요 (기다렸다가 몇 개 넣었는지 돌려줘요).
     * 처음 팀 공간을 만들 때 AI 서버가 꺼져 있었으면 이걸로 넣어요.
     */
    public Map<String, Integer> planWorkspace(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        long teamId = contracts.workspaceTeamOf(contractId).orElseThrow(() ->
                new BusinessException(ErrorCode.CONTRACT_STATE, "팀 공간을 먼저 만들어 주세요"));
        if (!contracts.isTeamMember(teamId, userId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "이 외주 팀 공간의 팀원만 할 일을 넣을 수 있어요");
        }
        if (!"IN_PROGRESS".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "진행 중인 외주에서만 할 일을 만들 수 있어요");
        }
        aiLimiter.check("market", userId, 20); // AI 를 부르니까 다른 마켓 AI 와 같이 한 시간 20번까지
        return Map.of("added", planner.run(contractId, teamId, userId, false));
    }

    /** 팀 공간을 만들고(없을 때만) 작업자들에게 알려요 */
    private void openWorkspace(ContractRow c, long userId) {
        if (contracts.workspaceTeamOf(c.id()).isPresent()) {
            return;
        }
        // 팀장은 일을 맡은 쪽 (개인 프로필은 본인, 팀 프로필은 그 팀의 팀장). 안전결제는 결제한 의뢰인이 부르지만
        // 의뢰인은 팀 공간에 들어가지 않아요
        Long worker = contracts.defaultEarner(c.id());
        long leader = worker != null ? worker : userId;
        if (leader == c.clientId()) {
            return;
        }
        long teamId = workspace.ensure(c, leader);
        List<Long> to = c.teamId() != null ? contracts.teamMemberIds(c.teamId())
                : c.profileUserId() != null ? List.of(c.profileUserId()) : List.of();
        send(Notice.of(NotificationType.TEAM, teamId, "외주 팀 공간이 열렸어요")
                .body("'" + c.title() + "' 단계가 할 일로 들어가 있어요").link("/teams/" + teamId + "/board").from(userId),
                to.stream().filter(id -> id != userId).toList());
    }

    /**
     * 작업자: 계약금 비율·송금 안내 바꾸기.
     * 비율은 의뢰인이 보내기 전(READY)에만 10~50%. 송금 안내는 끝나거나 취소되기 전까지 바꿀 수 있고, 바꾸면 의뢰인에게 알려요.
     */
    @Transactional
    public ContractView updateDeposit(long contractId, long userId, Integer depositPct, String transferGuide) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        requireWorkerLead(c, userId);
        requireDirect(c);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        if ("CANCELLED".equals(c.status()) || "COMPLETED".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "끝나거나 취소된 외주예요");
        }
        if (depositPct == null && transferGuide == null) {
            throw invalid("바꿀 내용이 없어요");
        }
        List<String> changed = new ArrayList<>();
        if (depositPct != null && depositPct != c.depositPct()) {
            if (depositPct < MIN_DEPOSIT_PCT || depositPct > MAX_DEPOSIT_PCT) {
                throw invalid("계약금은 " + MIN_DEPOSIT_PCT + "~" + MAX_DEPOSIT_PCT + "% 사이로 정해 주세요");
            }
            int amount = SettlementMath.deposit(c.totalAmount(), depositPct);
            if (!"PENDING_PAYMENT".equals(c.status()) || amount < 1
                    || contracts.updateDeposit(contractId, depositPct, amount) == 0) {
                throw new BusinessException(ErrorCode.CONTRACT_STATE, "의뢰인이 계약금을 보낸 뒤에는 비율을 바꿀 수 없어요");
            }
            changed.add("계약금 " + depositPct + "% (" + won(amount) + ")");
        }
        if (transferGuide != null) {
            String guide = transferGuide.isBlank() ? null : transferGuide.strip();
            if (guide != null && guide.length() > GUIDE_MAX) {
                throw invalid("송금 안내는 " + GUIDE_MAX + "자까지 적을 수 있어요");
            }
            if (!java.util.Objects.equals(guide, c.transferGuide())) {
                contracts.updateTransferGuide(contractId, guide);
                changed.add("송금 안내");
            }
        }
        if (!changed.isEmpty()) {
            notifyClient(c, userId, "전문가가 " + String.join(", ", changed) + "을(를) 바꿨어요",
                    "'" + c.title() + "' 보내기 전에 한 번 더 확인해 주세요");
        }
        return view(findContract(contractId), Role.WORKER);
    }

    /**
     * 계약금 받기 전 취소. 작업자는 언제든, 의뢰인은 "보냈어요" 를 누르기 전에만
     * (보냈다고 표시한 뒤에는 돈이 오갔을 수 있어서 작업자가 확인하고 취소해요. 돌려받는 건 둘이 직접 이야기해요).
     */
    @Transactional
    public ContractView cancel(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        if (role == Role.WORKER) {
            requireWorkerLead(c, userId);
        }
        contracts.lockContract(contractId);
        c = findContract(contractId);
        if (contracts.openDisputeExists(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "관리자가 문의를 확인하고 있어서 지금은 취소할 수 없어요. 해결된 뒤에 해 주세요");
        }
        if ("IN_PROGRESS".equals(c.status()) && isEscrow(c)) {
            return cancelBeforeWork(c, role, userId);
        }
        if (!"PENDING_PAYMENT".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    isEscrow(c) ? "이미 끝났거나 취소된 외주예요" : "계약금을 받기 전에만 취소할 수 있어요");
        }
        if (role == Role.CLIENT && contracts.findPayment(contractId).map(p -> "SENT".equals(p.status())).orElse(false)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "계약금을 보냈다고 표시해서 전문가만 취소할 수 있어요. 메시지로 전문가에게 말해 주세요");
        }
        contracts.cancelContract(contractId);
        contracts.cancelPayment(contractId);
        boolean reopened = reopenRequest(contractId);
        if (role == Role.CLIENT) {
            notifyWorker(c, userId, "의뢰인이 외주를 취소했어요", c.title());
        } else {
            notifyClient(c, userId, "전문가가 외주를 취소했어요",
                    reopened ? c.title() + " · 의뢰에 온 다른 견적 중에서 다시 고를 수 있어요" : c.title());
        }
        return view(findContract(contractId), role);
    }

    // ── 결제 뒤 취소 (안전결제) ─────────────────────────────────

    /**
     * 작업 시작 전 취소: 납품이 하나도 없으면 의뢰인·작업자 누구나 바로 취소하고, 보관금 전액을 의뢰인에게 환불해요.
     * (납품이 생기면 상대와 합의해야 해요 → requestCancel)
     */
    private ContractView cancelBeforeWork(ContractRow c, Role role, long userId) {
        if (contracts.hasSubmissions(c.id())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "이미 작업물이 있어서 바로 취소할 수 없어요. 상대에게 취소를 요청해 주세요");
        }
        int held = contracts.heldAmount(c.id());
        if (held > 0) {
            contracts.refundPayment(c.id(), held);
        }
        contracts.cancelInProgress(c.id());
        contracts.closeCancel(c.id(), "WITHDRAWN");
        boolean reopened = reopenRequest(c.id());
        String body = "'" + c.title() + "' 보관 중이던 " + won(held) + "을 의뢰인에게 환불해요";
        if (role == Role.CLIENT) {
            notifyWorker(c, userId, "의뢰인이 작업 시작 전에 외주를 취소했어요", body);
        } else {
            notifyClient(c, userId, "전문가가 작업 시작 전에 외주를 취소했어요",
                    reopened ? body + ". 의뢰에 온 다른 견적 중에서 다시 고를 수 있어요" : body);
        }
        return view(findContract(c.id()), role);
    }

    /**
     * 취소 요청 (납품이 있는 뒤, 크몽처럼). 환불은 보관 중인 돈 전액이고 이미 승인된 단계는 그대로예요.
     * 상대가 수락하거나 {@code cancelAutoHours} 시간 동안 답이 없으면 취소가 끝나요.
     */
    @Transactional
    public ContractView requestCancel(long contractId, long userId, String reason) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        if (role == Role.WORKER) {
            requireWorkerLead(c, userId);
        }
        contracts.lockContract(contractId);
        c = findContract(contractId);
        requireEscrowInProgress(c);
        if (!contracts.hasSubmissions(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "작업물을 보내기 전에는 요청 없이 바로 취소할 수 있어요");
        }
        if (contracts.findOpenCancel(contractId).isPresent()) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "이미 답을 기다리는 취소 요청이 있어요");
        }
        int held = contracts.heldAmount(contractId);
        if (held < 1) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "환불할 보관금이 남아 있지 않아요");
        }
        String why = clean(reason);
        if (why == null || why.isBlank()) {
            throw invalid("취소하려는 이유를 적어 주세요");
        }
        contracts.insertCancel(contractId, userId, role.name(), why, held);
        String body = "'" + c.title() + "' 환불 " + won(held) + " · " + why + " · " + span(cancelAutoHours) + " 안에 답이 없으면 취소돼요";
        if (role == Role.CLIENT) {
            notifyWorker(c, userId, "의뢰인이 외주 취소를 요청했어요. 답해 주세요", body);
        } else {
            notifyClient(c, userId, "전문가가 외주 취소를 요청했어요. 답해 주세요", body);
        }
        return view(findContract(contractId), role);
    }

    /** 취소 요청에 답하기 (요청하지 않은 쪽). 수락하면 보관금을 환불하고 계약이 취소돼요 */
    @Transactional
    public ContractView respondCancel(long contractId, long userId, boolean accept) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        if (role == Role.WORKER) {
            requireWorkerLead(c, userId);
        }
        contracts.lockContract(contractId);
        c = findContract(contractId);
        CancelRow req = contracts.findOpenCancel(contractId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_STATE, "답을 기다리는 취소 요청이 없어요"));
        if (req.requestedRole().equals(role.name())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "내가 한 요청에는 내가 답할 수 없어요. 거두기를 눌러 주세요");
        }
        requireEscrowInProgress(c);
        if (!accept) {
            contracts.closeCancel(contractId, "DECLINED");
            notifyRequester(c, req, userId, "취소 요청을 거절했어요", "'" + c.title() + "' 계속 진행해요");
            return view(findContract(contractId), role);
        }
        if (contracts.openDisputeExists(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "관리자가 문의를 확인하고 있어서 지금은 취소할 수 없어요. 해결된 뒤에 답해 주세요");
        }
        completeCancel(c, userId, "합의해서 외주가 취소됐어요");
        return view(findContract(contractId), role);
    }

    /** 24시간 동안 답이 없는 취소 요청을 자동으로 끝내요 (스케줄러). 그사이 바뀌었으면 false */
    @Transactional
    public boolean autoCancel(long contractId) {
        contracts.lockContract(contractId);
        ContractRow c = findContract(contractId);
        CancelRow open = contracts.findOpenCancel(contractId).orElse(null);
        if (open == null || !isEscrow(c) || !"IN_PROGRESS".equals(c.status())) {
            return false;
        }
        // 잠그는 사이 분쟁이 열렸거나, 기다리던 것과 다른(방금 새로 낸) 요청이면 아직 끝내지 않아요
        if (contracts.openDisputeExists(contractId)
                || open.createdAt().isAfter(java.time.OffsetDateTime.now().minusHours(cancelAutoHours))) {
            return false;
        }
        completeCancel(c, null, "답이 없어서 취소 요청대로 외주가 취소됐어요");
        return true;
    }

    private void completeCancel(ContractRow c, Long actorId, String title) {
        int held = contracts.heldAmount(c.id());
        if (held > 0) {
            contracts.refundPayment(c.id(), held);
        }
        contracts.cancelInProgress(c.id());
        contracts.closeCancel(c.id(), "ACCEPTED");
        boolean reopened = reopenRequest(c.id());
        String body = "'" + c.title() + "' 보관 중이던 " + won(held) + "을 의뢰인에게 환불해요. 이미 확정된 단계의 지급은 그대로예요"
                + (reopened ? ". 의뢰에 온 다른 견적 중에서 다시 고를 수 있어요" : "");
        notifyClient(c, actorId, title, body);
        notifyWorker(c, actorId, title, body);
    }

    /** 내 제안 거두기 */
    @Transactional
    public ContractView withdrawCancel(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        contracts.lockContract(contractId);
        CancelRow req = contracts.findOpenCancel(contractId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_STATE, "답을 기다리는 취소 요청이 없어요"));
        if (!req.requestedRole().equals(role.name())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "요청한 사람만 거둘 수 있어요");
        }
        contracts.closeCancel(contractId, "WITHDRAWN");
        return view(findContract(contractId), role);
    }

    /**
     * 돈·계약을 바꾸는 작업자 쪽 일(계약금·잔금 확인, 송금 안내, 취소)은 팀 외주면 팀장·관리자만.
     * 팀원 아무나 계좌를 바꾸거나 혼자 취소하지 못하게요. 개인 외주는 본인이라 그대로예요
     */
    private void requireWorkerLead(ContractRow c, long userId) {
        if (c.teamId() != null && !contracts.isTeamManager(c.teamId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "팀 외주의 돈·계약 관련 일은 팀장·관리자만 할 수 있어요");
        }
    }

    private void requireNoOpenCancel(long contractId) {
        if (contracts.findOpenCancel(contractId).isPresent()) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "취소 요청에 답이 나기 전에는 작업물을 보내거나 확정할 수 없어요");
        }
    }

    private static void requireEscrowInProgress(ContractRow c) {
        if (!isEscrow(c) || !"IN_PROGRESS".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "진행 중인 안전결제 외주만 취소를 요청할 수 있어요");
        }
    }

    private void notifyRequester(ContractRow c, CancelRow req, long actorId, String title, String body) {
        if ("CLIENT".equals(req.requestedRole())) {
            notifyClient(c, actorId, title, body);
        } else {
            notifyWorker(c, actorId, title, body);
        }
    }

    // ── 기다리는 돈: 자동 취소 · 알림 (스케줄러가 불러요) ───────────────

    /** 계약금을 기한까지 보내지 않은(READY) 대기 계약을 취소해요. 그사이 보냈거나 바뀌었으면 false */
    @Transactional
    public boolean expireDeposit(long contractId, long hours) {
        contracts.lockContract(contractId);
        ContractRow c = findContract(contractId);
        PaymentRow p = contracts.findPayment(contractId).orElse(null);
        if (!"PENDING_PAYMENT".equals(c.status()) || p == null || !"READY".equals(p.status())) {
            return false;
        }
        contracts.cancelContract(contractId);
        contracts.cancelPayment(contractId);
        boolean reopened = reopenRequest(contractId);
        String body = "'" + c.title() + "' " + (isEscrow(c) ? "결제가" : "계약금이") + " " + span(hours) + " 동안 오지 않아서 자동으로 취소됐어요";
        notifyClient(c, null, "외주가 자동으로 취소됐어요",
                reopened ? body + ". 의뢰에 온 다른 견적 중에서 다시 고를 수 있어요" : body);
        notifyWorker(c, null, "외주가 자동으로 취소됐어요", body);
        return true;
    }

    /** 계약금 알림. READY → 의뢰인에게 곧 취소된다고, SENT → 작업자에게 받았는지 확인해 달라고 (한 번만) */
    @Transactional
    public boolean remindDeposit(long contractId, String status, long expireHours, long remindHours) {
        contracts.lockContract(contractId);
        ContractRow c = findContract(contractId);
        if (!"PENDING_PAYMENT".equals(c.status()) || contracts.markDepositReminded(contractId, status) != 1) {
            return false;
        }
        int amount = contracts.findPayment(contractId).map(PaymentRow::amount).orElse(0);
        if ("READY".equals(status)) {
            notifyClient(c, null, isEscrow(c) ? "결제를 아직 하지 않았어요" : "계약금을 아직 보내지 않았어요",
                    "'" + c.title() + "' " + (isEscrow(c) ? "결제 금액 " : "계약금 ") + won(amount) + "을 " + span(expireHours - remindHours)
                            + " 안에 " + (isEscrow(c) ? "결제하지" : "보내지") + " 않으면 자동으로 취소돼요");
        } else {
            notifyWorker(c, null, "의뢰인이 보낸 계약금을 확인해 주세요",
                    "'" + c.title() + "' 계약금 " + won(amount) + " · 받았으면 '받았어요' 를 눌러야 작업이 시작돼요");
        }
        return true;
    }

    /** 잔금 알림. PENDING → 의뢰인에게 보내 달라고, SENT → 작업자에게 받았는지 확인해 달라고 (한 번만) */
    @Transactional
    public boolean remindBalance(long settlementId, String status) {
        Object[] info = contracts.balanceInfo(settlementId).orElse(null);
        if (info == null) {
            return false;
        }
        long contractId = (Long) info[0];
        contracts.lockContract(contractId);
        ContractRow c = findContract(contractId);
        if (!"IN_PROGRESS".equals(c.status()) || contracts.markBalanceReminded(settlementId, status) != 1) {
            return false;
        }
        String what = "'" + info[1] + "' 잔금 " + won((Integer) info[2]);
        if ("PENDING".equals(status)) {
            notifyClient(c, null, "확정한 단계의 잔금을 보내 주세요", "'" + c.title() + "' " + what);
        } else {
            notifyWorker(c, null, "의뢰인이 보낸 잔금을 확인해 주세요", "'" + c.title() + "' " + what);
        }
        return true;
    }

    private static String span(long hours) {
        return hours % 24 == 0 ? (hours / 24) + "일" : hours + "시간";
    }

    // ── 납품 · 승인 · 수정 요청 ─────────────────────────────────

    /** 납품 (작업자). 단계는 순서대로, WAITING 이나 REVISION 일 때만 */
    @Transactional
    public ContractView submit(long contractId, long milestoneId, long userId, String note) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        requireInProgress(c);
        if (contracts.awaitingAcceptance(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "외주를 먼저 수락해 주세요");
        }
        requireNoOpenCancel(contractId);
        MilestoneRow m = milestoneOf(c, milestoneId);
        if (!"WAITING".equals(m.status()) && !"REVISION".equals(m.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE,
                    "SUBMITTED".equals(m.status()) ? "이미 작업물을 보내서 의뢰인 확인을 기다리고 있어요" : "이미 확정된 단계예요");
        }
        boolean earlierOpen = contracts.findMilestones(contractId).stream()
                .anyMatch(o -> o.sortOrder() < m.sortOrder() && !"APPROVED".equals(o.status()));
        if (earlierOpen) {
            throw new BusinessException(ErrorCode.MILESTONE_ORDER);
        }
        contracts.insertSubmission(milestoneId, userId, clean(note));
        contracts.markSubmitted(milestoneId);
        notifyClient(c, userId, "'" + m.title() + "' 단계 작업물이 왔어요. 확인해 주세요",
                c.autoApproveDays() + "일 안에 응답이 없으면 자동으로 확정돼요");
        return view(findContract(contractId), Role.WORKER);
    }

    /** 승인 (의뢰인). 그 단계 금액을 정산하고, 모든 단계가 끝나면 계약 완료 */
    @Transactional
    public ContractView approve(long contractId, long milestoneId, long userId, String note) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        contracts.lockContract(contractId);
        if (contracts.openDisputeExists(contractId)) { // 자동 확정과 같은 기준: 문제가 풀린 뒤에 돈이 나가요
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "문의가 해결되기 전에는 확정할 수 없어요");
        }
        approveInternal(c, milestoneId, userId, clean(note), false);
        return view(findContract(contractId), Role.CLIENT);
    }

    /**
     * 자동 승인 (스케줄러). 납품 후 auto_approve_days 동안 응답이 없으면 승인한 것으로 봐요.
     * 그사이 의뢰인이 응답했으면 아무것도 하지 않아요. 승인했으면 true.
     */
    @Transactional
    public boolean autoApprove(long milestoneId) {
        MilestoneRow m = contracts.findMilestone(milestoneId).orElse(null);
        if (m == null) {
            return false;
        }
        ContractRow c = findContract(m.contractId());
        contracts.lockContract(c.id());
        MilestoneRow now = contracts.findMilestone(milestoneId).orElseThrow();
        if (contracts.findOpenCancel(c.id()).isPresent()) {
            return false; // 취소 요청에 답이 나기 전에는 정산하지 않아요 (환불액이 어긋나요)
        }
        if (!"SUBMITTED".equals(now.status()) || now.autoApproveAt() == null
                || now.autoApproveAt().isAfter(java.time.OffsetDateTime.now())) {
            return false;
        }
        // 대상을 고른 뒤에 취소 요청·분쟁이 들어왔을 수 있어요. 잠근 뒤에 한 번 더 확인해요
        if (contracts.findOpenCancel(c.id()).isPresent() || contracts.openDisputeExists(c.id())) {
            return false;
        }
        approveInternal(findContract(c.id()), milestoneId, null, null, true);
        int gross = contracts.findMilestoneSettlement(milestoneId).map(SettlementRow::gross).orElse(0);
        notifyClient(c, null, "'" + m.title() + "' 단계가 자동으로 확정됐어요",
                c.autoApproveDays() + "일 동안 응답이 없어서 확정했어요"
                        + (gross > 0 && !isEscrow(c) ? ". 잔금 " + won(gross) + "을 전문가에게 보내 주세요" : ""));
        return true;
    }

    private void approveInternal(ContractRow c, long milestoneId, Long userId, String note, boolean auto) {
        contracts.lockContract(c.id());
        ContractRow fresh = findContract(c.id());
        requireInProgress(fresh);
        requireNoOpenCancel(c.id());
        MilestoneRow m = milestoneOf(fresh, milestoneId);
        if (!"SUBMITTED".equals(m.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "작업물이 온 단계만 확정할 수 있어요");
        }
        contracts.respondLatest(milestoneId, auto ? "AUTO_APPROVED" : "APPROVED", note, userId);
        contracts.markApproved(milestoneId);
        int gross = settle(fresh, m);

        if (!maybeComplete(fresh, userId)) {
            String body = isEscrow(fresh)
                    ? "지급 " + won(gross - SettlementMath.fee(gross, fresh.feePct())) + " (수수료 " + fresh.feePct() + "% 제외). 다음 단계를 진행해 주세요"
                    : gross > 0 ? "의뢰인이 잔금 " + won(gross) + "을 보내면 받았는지 확인해 주세요" : "다음 단계를 진행해 주세요";
            notifyWorker(fresh, userId, "'" + m.title() + "' 단계가 " + (auto ? "자동으로 " : "") + "확정됐어요", body);
        }
    }

    /**
     * 승인한 단계의 잔금 기록 (보내기 전 PENDING). 단계 금액이 0원이면 바로 받음으로 기록해요.
     * 돌려주는 값 = 단계 금액
     */
    private int settle(ContractRow c, MilestoneRow m) {
        List<MilestoneRow> all = contracts.findMilestones(c.id());
        List<Integer> ratios = all.stream().map(MilestoneRow::ratioPct).toList();
        int gross = SettlementMath.milestoneGross(balance(c), ratios, indexOf(all, m.id()),
                fixedGross(all, contracts.findSettlements(c.id())));
        int fee = SettlementMath.fee(gross, c.feePct());
        if (isEscrow(c)) {
            // 안전결제: 보관해 둔 돈에서 이 단계 몫을 바로 지급 (수수료를 뺀 금액)
            long id = contracts.insertSettlement(c.id(), m.id(), c.profileId(), gross, fee, true);
            recordEarning(id, c.id(), gross - fee);
            return gross;
        }
        long settlementId = contracts.insertSettlement(c.id(), m.id(), c.profileId(), gross, fee, gross == 0);
        if (gross == 0) {
            recordEarning(settlementId, c.id(), 0);
        }
        return gross;
    }

    /**
     * 받은 돈을 받는 사람 한 명에게 기록해요 (개인 프로필은 본인, 팀 프로필은 팀장). 이 기록이 수익 출금의 바탕이에요.
     * 팀원끼리 나누는 비율은 12/28 에 없앴어요. 그 전에 나눠 지급한 기록(revenue_shares)은 그대로예요
     */
    private void recordEarning(long settlementId, long contractId, int amount) {
        Long earner = contracts.defaultEarner(contractId);
        if (earner != null) {
            contracts.insertRevenueShare(settlementId, earner, amount);
        }
    }

    /** 모든 단계가 승인되고 잔금도 다 받았으면 외주 완료. 완료했으면 true */
    private boolean maybeComplete(ContractRow c, Long actorId) {
        boolean allApproved = contracts.findMilestones(c.id()).stream().allMatch(o -> "APPROVED".equals(o.status()));
        if (!allApproved || contracts.unpaidSettlementExists(c.id())) {
            return false;
        }
        contracts.completeContract(c.id());
        // 답을 기다리던 취소 요청은 외주가 끝나면 거둔 것으로 정리해요 (남아 있으면 답할 수도 없어요)
        contracts.closeCancel(c.id(), "WITHDRAWN");
        notifyWorker(c, actorId, "외주가 모두 끝났어요 🎉", "'" + c.title() + "' " + (isEscrow(c) ? "모든 단계가 확정되고 지급이 끝났어요. 번 돈에서 출금할 수 있어요" : "모든 단계 확정과 잔금 확인이 끝났어요"));
        notifyClient(c, actorId, "외주가 모두 끝났어요 🎉", "'" + c.title() + "' 리뷰를 남겨 주세요");
        return true;
    }

    // ── 잔금 (단계 승인 뒤) ────────────────────────────────────

    /** 의뢰인: 이 단계 잔금 보냈어요. PENDING → SENT, 작업자에게 확인해 달라고 알려요. 두 번 눌러도 괜찮아요 */
    @Transactional
    public ContractView markBalanceSent(long contractId, long milestoneId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        requireDirect(c);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        MilestoneRow m = milestoneOf(c, milestoneId);
        SettlementRow s = contracts.findMilestoneSettlement(milestoneId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_STATE, "확정한 단계만 잔금을 보낼 수 있어요"));
        if (contracts.markSettlementSent(s.id()) == 1) {
            notifyWorker(c, userId, "의뢰인이 '" + m.title() + "' 잔금을 보냈다고 했어요. 받았는지 확인해 주세요", won(s.gross()));
        }
        return view(findContract(contractId), Role.CLIENT);
    }

    /** 작업자: 이 단계 잔금 받았어요. → PAID, 받은 돈 기록, 다 받았으면 외주 완료. 이미 받았으면 그대로 돌려줘요 */
    @Transactional
    public ContractView confirmBalance(long contractId, long milestoneId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        requireWorkerLead(c, userId);
        requireDirect(c);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        MilestoneRow m = milestoneOf(c, milestoneId);
        SettlementRow s = contracts.findMilestoneSettlement(milestoneId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_STATE, "확정된 단계만 확인할 수 있어요"));
        if (contracts.markSettlementReceived(s.id()) == 1) {
            recordEarning(s.id(), contractId, s.amount());
            notifyClient(c, userId, "전문가가 '" + m.title() + "' 잔금을 받았어요", won(s.gross()));
            maybeComplete(c, userId);
        }
        return view(findContract(contractId), Role.WORKER);
    }

    /** 수정 요청 (의뢰인). 무료 수정 횟수를 다 썼으면 막아요 */
    @Transactional
    public ContractView requestRevision(long contractId, long milestoneId, long userId, String note) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        String reason = clean(note);
        if (reason == null) {
            throw invalid("무엇을 고쳐야 하는지 적어 주세요");
        }
        contracts.lockContract(contractId);
        c = findContract(contractId);
        requireInProgress(c);
        MilestoneRow m = milestoneOf(c, milestoneId);
        if (!"SUBMITTED".equals(m.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "작업물이 온 단계만 수정 요청할 수 있어요");
        }
        if (c.revisionsUsed() >= c.revisions()) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "무료 수정 횟수를 다 썼어요. 추가 수정은 메시지로 합의해 주세요");
        }
        contracts.respondLatest(milestoneId, "REVISION", reason, userId);
        contracts.markRevision(milestoneId);
        contracts.addRevisionUsed(contractId);
        notifyWorker(c, userId, "'" + m.title() + "' 단계에 수정 요청이 왔어요", reason);
        return view(findContract(contractId), Role.CLIENT);
    }

    /** 메시지로 합의한 뒤 무료 수정 1회 늘리기 (작업자). 남은 횟수가 있으면 막아서, 두 번 눌러도 한 번만 늘어요 */
    @Transactional
    public ContractView addRevision(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        requireWorkerLead(c, userId);
        contracts.lockContract(contractId);
        c = findContract(contractId);
        requireInProgress(c);
        if (c.revisionsUsed() < c.revisions()) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "아직 무료 수정이 남아 있어요. 다 쓴 뒤에 늘릴 수 있어요");
        }
        contracts.addRevisionAllowed(contractId);
        notifyClient(c, userId, "전문가가 무료 수정 횟수를 1회 늘렸어요", "고칠 곳이 있으면 외주 화면에서 수정을 요청해 주세요");
        return view(findContract(contractId), Role.WORKER);
    }

    // ── 후기 ────────────────────────────────────────────────

    /** 후기 (의뢰인, 계약당 1개). 외주가 모두 끝난 뒤에. 도중에 취소된 외주는 승인한 단계가 있을 때만 */
    @Transactional
    public ContractView review(long contractId, long userId, int rating, String content) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        requireRating(rating);
        boolean anyApproved = contracts.findMilestones(contractId).stream().anyMatch(m -> "APPROVED".equals(m.status()));
        boolean ended = "COMPLETED".equals(c.status()) || ("CANCELLED".equals(c.status()) && anyApproved);
        if (!ended) {
            throw new BusinessException(ErrorCode.REVIEW_NOT_YET);
        }
        contracts.lockContract(contractId); // 두 번 눌러도 중복 저장 오류(500) 대신 "이미 남겼어요"
        if (contracts.reviewExists(contractId)) {
            throw new BusinessException(ErrorCode.REVIEW_EXISTS);
        }
        contracts.insertReview(contractId, c.clientId(), c.profileId(), rating, clean(content));
        notifyWorker(c, userId, "리뷰가 달렸어요 (" + "★".repeat(rating) + ")", c.title());
        return view(findContract(contractId), Role.CLIENT);
    }

    private static void requireRating(int rating) {
        if (rating < 1 || rating > 5) {
            throw invalid("별점은 1~5점이에요");
        }
    }

    /** 내가 쓴 후기 고치기 (의뢰인). 전문가 답글은 그대로 둬요 */
    @Transactional
    public ContractView updateReview(long contractId, long userId, int rating, String content) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        requireRating(rating);
        if (!contracts.updateReview(contractId, rating, clean(content))) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "고칠 리뷰가 없어요");
        }
        notifyWorker(c, userId, "의뢰인이 리뷰를 고쳤어요 (" + "★".repeat(rating) + ")", c.title());
        return view(findContract(contractId), Role.CLIENT);
    }

    /** 내가 쓴 후기 지우기 (의뢰인). 답글도 같이 지워지고, 다시 쓸 수 있어요 */
    @Transactional
    public ContractView deleteReview(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.CLIENT);
        if (!contracts.deleteReview(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "지울 리뷰가 없어요");
        }
        return view(findContract(contractId), Role.CLIENT);
    }

    /** 답글 지우기 (작업자). 고치기는 {@link #reply} 로 다시 써요 */
    @Transactional
    public ContractView deleteReply(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        if (!contracts.deleteReply(contractId)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "지울 답글이 없어요");
        }
        return view(findContract(contractId), Role.WORKER);
    }

    /** 후기 답글 (작업자). 다시 쓰면 바꿔요 */
    @Transactional
    public ContractView reply(long contractId, long userId, String reply) {
        ContractRow c = findContract(contractId);
        requireRole(c, userId, Role.WORKER);
        String text = clean(reply);
        if (text == null) {
            throw invalid("답글을 적어 주세요");
        }
        if (contracts.replyReview(contractId, text) == 0) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "아직 리뷰가 없어요");
        }
        return view(findContract(contractId), Role.WORKER);
    }

    // ── 도움이 필요해요 (글은 문의 사항에 남고, 여기서는 돈만 멈춰요) ─────────

    /** 문의에 붙일 역할·단계를 알려 주고, 의뢰인이 {@link #HOLD_REASONS} 로 물었으면 자동 확정을 멈춰요 (MarketInquiryService.askHelp) */
    @Transactional
    public HelpContext askHelp(long contractId, long userId, String reason) {
        Role role = roleOrHide(findContract(contractId), userId);
        contracts.lockContract(contractId); // 자동 확정과 겹치지 않게 줄을 세워요
        ContractRow c = findContract(contractId);
        List<MilestoneRow> steps = contracts.findMilestones(contractId);
        String step = null;
        for (int i = 0; i < steps.size() && step == null; i++) {
            if (!"APPROVED".equals(steps.get(i).status())) {
                step = (i + 1) + "단계 · " + steps.get(i).title();
            }
        }
        Long hold = null;
        if (role == Role.CLIENT && "IN_PROGRESS".equals(c.status()) && HOLD_REASONS.contains(reason)) {
            String opener = contracts.openDisputeRole(contractId).orElse(null);
            if (Role.WORKER.name().equals(opener)) {
                contracts.resolveDispute(contractId); // 예전에 전문가가 연 것이면 의뢰인 것으로 바꿔요 (전문가가 닫아도 풀리지 않게)
            }
            if (!Role.CLIENT.name().equals(opener)) {
                hold = contracts.insertDispute(contractId, null, userId, reason);
                notifyWorker(c, userId, "의뢰인이 도움을 요청해서 자동 확정을 잠시 멈췄어요",
                        "'" + c.title() + "' 관리자가 확인하고 있어요. 해결되면 알려 드려요");
            }
        }
        return new HelpContext(role, step, hold);
    }

    /** 의뢰로 시작한 외주가 취소되면 의뢰를 다시 열고, 다시 검토 중이 된 지원 팀에게 알려요 */
    private boolean reopenRequest(long contractId) {
        if (!contracts.reopenRequestOf(contractId)) {
            return false;
        }
        List<Long> to = contracts.revivedApplicantUsers(contractId);
        send(Notice.of(NotificationType.MARKET_QUOTE, null, "견적을 보낸 의뢰를 의뢰인이 다시 고르고 있어요")
                .body("정했던 외주가 취소돼서 견적이 다시 검토 중이에요").link("/studio?from=applied"), to);
        return true;
    }

    /** 해결됐어요 (도움을 청한 쪽만). 멈췄던 자동 확정이 다시 돌아요 */
    @Transactional
    public ContractView closeDispute(long contractId, long userId) {
        ContractRow c = findContract(contractId);
        Role role = roleOrHide(c, userId);
        String opener = contracts.openDisputeRole(contractId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_STATE, "멈춰 있는 것이 없어요. 화면을 새로고침해 주세요"));
        if (!opener.equals(role.name())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "도움을 요청한 쪽만 끝낼 수 있어요");
        }
        contracts.resolveDispute(contractId);
        String title = "문제가 해결됐다고 알렸어요. 자동 확정이 다시 시작돼요";
        if (role == Role.CLIENT) {
            notifyWorker(c, userId, "의뢰인이 " + title, c.title());
        } else {
            notifyClient(c, userId, "전문가가 " + title, c.title());
        }
        return view(findContract(contractId), role);
    }

    // ── 화면 한 장 만들기 ─────────────────────────────────────

    private ContractView view(ContractRow c, Role role) {
        boolean worker = role == Role.WORKER;
        PaymentView payment = contracts.findPayment(c.id())
                .map(p -> new PaymentView(p.orderId(), p.amount(), p.status(), p.provider(), p.sentAt(), p.paidAt(),
                        "PENDING_PAYMENT".equals(c.status()) ? dueAt(p) : null))
                .orElse(null);
        int deposit = SettlementMath.deposit(c.totalAmount(), c.depositPct());
        int held = isEscrow(c) && "IN_PROGRESS".equals(c.status()) ? contracts.heldAmount(c.id()) : 0;
        int refunded = contracts.findPayment(c.id()).map(PaymentRow::refundedAmount).orElse(0);
        return new ContractView(c.id(), c.title(), c.source(), c.status(), role, c.payMode(), c.totalAmount(), c.revisions(),
                c.revisionsUsed(), c.feePct(), c.autoApproveDays(), c.depositPct(), deposit, c.totalAmount() - deposit,
                contracts.receivedTotal(c.id()), c.transferGuide(), new Person(c.clientId(), c.clientName()),
                new Worker(c.profileId(), c.workerName(), c.teamId()), c.createdAt(), c.startedAt(), c.completedAt(),
                payment, milestoneViews(c, role), contracts.findReview(c.id()).orElse(null),
                contracts.findDisputes(c.id()).stream().map(d -> d.seenBy(role)).toList(), worker ? contracts.workspaceTeamOf(c.id()).orElse(null) : null,
                held, refunded, isEscrow(c) && contracts.hasSubmissions(c.id()), cancelView(c, held),
                contracts.awaitingAcceptance(c.id()), contracts.threadOf(c.id()).orElse(null));
    }

    private CancelRequestView cancelView(ContractRow c, int held) {
        if (!isEscrow(c)) {
            return null;
        }
        return contracts.latestCancel(c.id()).map(r -> new CancelRequestView(r.id(), Role.valueOf(r.requestedRole()),
                r.reason(), "OPEN".equals(r.status()) ? held : r.refundAmount(), r.createdAt().plusHours(cancelAutoHours),
                r.status(), r.createdAt())).orElse(null);
    }

    private List<MilestoneView> milestoneViews(ContractRow c, Role role) {
        List<MilestoneRow> rows = contracts.findMilestones(c.id());
        List<Integer> ratios = rows.stream().map(MilestoneRow::ratioPct).toList();
        Map<Long, List<SubmissionView>> subs = contracts.findSubmissions(c.id());
        Map<Long, SettlementRow> settled = contracts.findSettlements(c.id());
        Map<Integer, Integer> fixed = fixedGross(rows, settled);
        List<MilestoneView> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            MilestoneRow m = rows.get(i);
            SettlementRow s = settled.get(m.id());
            SettlementView sv = s == null ? null : role == Role.WORKER
                    ? new SettlementView(s.gross(), s.fee(), s.amount(), s.status(), s.sentAt(), s.paidAt())
                    : new SettlementView(s.gross(), null, null, s.status(), s.sentAt(), s.paidAt());
            out.add(new MilestoneView(m.id(), m.sortOrder(), m.title(), m.ratioPct(),
                    s != null ? s.gross() : SettlementMath.milestoneGross(balance(c), ratios, i, fixed), m.dueDate(), m.status(),
                    m.revisionCount(), m.submittedAt(), m.approvedAt(), m.autoApproveAt(),
                    subs.getOrDefault(m.id(), List.of()), sv));
        }
        return out;
    }

    // ── 도우미 ──────────────────────────────────────────────

    private ContractRow findContract(long contractId) {
        return contracts.findContract(contractId).orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
    }

    /** 의뢰인·작업자가 아니면 계약이 없는 것처럼 (있는지도 알려 주지 않아요) */
    private Role roleOrHide(ContractRow c, long userId) {
        return contracts.roleOf(c, userId).orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
    }

    private void requireRole(ContractRow c, long userId, Role need) {
        Role role = roleOrHide(c, userId);
        if (role != need) {
            throw new BusinessException(need == Role.CLIENT ? ErrorCode.CONTRACT_CLIENT_ONLY : ErrorCode.CONTRACT_WORKER_ONLY);
        }
    }

    private static void requireInProgress(ContractRow c) {
        if (!"IN_PROGRESS".equals(c.status())) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, switch (c.status()) {
                case "PENDING_PAYMENT" -> "전문가가 계약금을 받은 뒤에 진행할 수 있어요";
                case "COMPLETED" -> "이미 끝난 외주예요";
                case "CANCELLED" -> "취소된 외주예요";
                default -> "지금 상태에서는 할 수 없어요 (" + c.status() + ")";
            });
        }
    }

    private MilestoneRow milestoneOf(ContractRow c, long milestoneId) {
        MilestoneRow m = contracts.findMilestone(milestoneId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MILESTONE_NOT_FOUND));
        if (m.contractId() != c.id()) {
            throw new BusinessException(ErrorCode.MILESTONE_NOT_FOUND);
        }
        return m;
    }

    /** 잔금 = 총액 − 계약금 (단계 비율대로 나눠요) */
    /** 이미 지급 기록이 있는 단계의 금액 (단계 순서 → 금액). 그 단계는 기록된 금액 그대로 보여 주고 계산해요 */
    private static Map<Integer, Integer> fixedGross(List<MilestoneRow> rows, Map<Long, SettlementRow> settled) {
        Map<Integer, Integer> out = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            SettlementRow s = settled.get(rows.get(i).id());
            if (s != null) {
                out.put(i, s.gross());
            }
        }
        return out;
    }

    private static int balance(ContractRow c) {
        if (isEscrow(c)) {
            return c.totalAmount(); // 안전결제는 단계마다 총액의 비율만큼 지급해요
        }
        return c.totalAmount() - SettlementMath.deposit(c.totalAmount(), c.depositPct());
    }

    private static boolean isEscrow(ContractRow c) {
        return "ESCROW".equals(c.payMode());
    }

    /** 직접 송금 전용 동작을 안전결제 계약에서 하려고 하면 막아요 */
    private static void requireDirect(ContractRow c) {
        if (isEscrow(c)) {
            throw new BusinessException(ErrorCode.CONTRACT_STATE, "안전결제 외주는 결제하면 Orbit 이 보관하고, 단계를 확정하면 자동으로 지급돼요");
        }
    }

    private static int indexOf(List<MilestoneRow> rows, long milestoneId) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id() == milestoneId) {
                return i;
            }
        }
        throw new IllegalStateException("단계를 찾지 못했어요: " + milestoneId);
    }

    /** 작업자(팀이면 팀원 모두, 개인이면 본인)에게 */
    private void notifyWorker(ContractRow c, Long actorId, String title, String body) {
        List<Long> to = c.teamId() != null ? contracts.teamMemberIds(c.teamId())
                : c.profileUserId() != null ? List.of(c.profileUserId()) : List.of();
        send(Notice.of(NotificationType.MARKET, c.teamId(), title).body(body).link("/contracts/" + c.id()).from(actorId), to);
    }

    private void notifyClient(ContractRow c, Long actorId, String title, String body) {
        send(Notice.of(NotificationType.MARKET, null, title).body(body).link("/contracts/" + c.id()).from(actorId),
                List.of(c.clientId()));
    }

    /** 같은 트랜잭션 안에서 보내요 (다른 기능의 알림과 같은 방식: 외주가 되돌려지면 알림도 되돌려져요) */
    private void send(Notice notice, List<Long> to) {
        if (!to.isEmpty()) {
            notifications.send(notice, to);
        }
    }

    private String toJson(List<Map<String, Object>> options) {
        return json.writeValueAsString(options == null ? List.of() : options);
    }

    private static String clean(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.strip();
        return t.length() > NOTE_MAX ? t.substring(0, NOTE_MAX) : t;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.CONTRACT_INVALID, message);
    }

    private static String won(int amount) {
        return NumberFormat.getNumberInstance(Locale.KOREA).format(amount) + "원";
    }

    /** 주문 번호: ord_ + 랜덤 24자 (payments.order_id, PG 에 넘길 값) */
    static String newOrderId() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return "ord_" + java.util.HexFormat.of().formatHex(bytes);
    }
}
