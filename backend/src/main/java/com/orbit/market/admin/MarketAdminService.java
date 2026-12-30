package com.orbit.market.admin;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.admin.MarketAdminActions.Action;
import com.orbit.market.admin.MarketAdminActions.ActionRow;
import com.orbit.market.admin.MarketAdminActions.Target;
import com.orbit.market.admin.MarketAdminDtos.ContractRow;
import com.orbit.market.admin.MarketAdminDtos.Me;
import com.orbit.market.admin.MarketAdminDtos.MemberRow;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.admin.MarketAdminDtos.RequestRow;
import com.orbit.market.admin.MarketAdminDtos.ReviewRow;
import com.orbit.market.admin.MarketAdminDtos.ServiceRow;
import com.orbit.market.admin.MarketAdminDtos.Summary;
import com.orbit.market.admin.MarketAdminDtos.WithdrawalRow;
import com.orbit.market.admin.MarketAdminRepository.DisputeItem;
import com.orbit.market.admin.MarketAdminRepository.Item;
import com.orbit.market.admin.MarketAdminRepository.ReviewItem;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.request.RequestService;
import com.orbit.notification.NotificationType;

/**
 * 마켓 관리자 페이지. 모든 메서드가 맨 먼저 관리자인지 확인해요 ({@link #me} 만 빼고).
 * 바꾸는 일은 이유를 받아서 기록(market_admin_actions)하고, 당사자에게 알려요.
 * 돈(환불·지급)과 개인 대화 내용은 다루지 않아요.
 */
@Service
public class MarketAdminService {

    private static final int MAX_REASON = 500;
    private static final int MAX_PAGE = 100_000;

    private final MarketAdmins admins;
    private final MarketAdminRepository repo;
    private final MarketAdminActions actions;
    private final MarketNotifier notifier;
    private final MarketAdminNotices notices;
    private final MarketAccess access;
    private final RequestService requests;

    public MarketAdminService(MarketAdmins admins, MarketAdminRepository repo, MarketAdminActions actions,
                              MarketNotifier notifier, MarketAdminNotices notices, MarketAccess access, RequestService requests) {
        this.admins = admins;
        this.repo = repo;
        this.actions = actions;
        this.notifier = notifier;
        this.notices = notices;
        this.access = access;
        this.requests = requests;
    }

    // ── 보기 ─────────────────────────────────────────────

    /** 관리자인지만 알려 줘요 (화면이 메뉴를 보여 줄지 정해요) */
    public Me me(Long userId) {
        boolean admin = admins.isAdmin(userId);
        return new Me(admin, admin && actions.ready());
    }

    @Transactional(readOnly = true)
    public Summary summary(long userId) {
        admins.requireAdmin(userId);
        return repo.summary();
    }

    @Transactional(readOnly = true)
    public Paged<MemberRow> members(long userId, String q, String role, int page) {
        admins.requireAdmin(userId);
        return repo.members(query(q), oneOf(role, "CLIENT", "WORKER"), page(page));
    }

    @Transactional(readOnly = true)
    public Paged<ServiceRow> services(long userId, String q, String status, int page) {
        admins.requireAdmin(userId);
        return repo.services(query(q), oneOf(status, "PUBLISHED", "PAUSED", "STOPPED"), page(page));
    }

    @Transactional(readOnly = true)
    public Paged<RequestRow> requests(long userId, String q, String status, int page) {
        admins.requireAdmin(userId);
        return repo.requests(query(q), oneOf(status, "OPEN", "CLOSED", "AWARDED", "STOPPED"), page(page));
    }

    @Transactional(readOnly = true)
    public Paged<ContractRow> contracts(long userId, String q, String status, int page) {
        admins.requireAdmin(userId);
        return repo.contracts(query(q), oneOf(status, "PENDING_PAYMENT", "IN_PROGRESS", "COMPLETED", "CANCELLED", "WAITING", "LATE"),
                page(page));
    }

    @Transactional(readOnly = true)
    public Paged<ReviewRow> reviews(long userId, String q, String filter, int page) {
        admins.requireAdmin(userId);
        return repo.reviews(query(q), oneOf(filter, "LOW", "HIDDEN"), page(page));
    }

    @Transactional(readOnly = true)
    public Paged<WithdrawalRow> withdrawals(long userId, int page) {
        admins.requireAdmin(userId);
        return repo.withdrawals(page(page));
    }

    @Transactional(readOnly = true)
    public Paged<ActionRow> actions(long userId, int page) {
        admins.requireAdmin(userId);
        int p = page(page);
        List<ActionRow> rows = actions.list(MarketAdminRepository.SIZE, (p - 1L) * MarketAdminRepository.SIZE);
        return new Paged<>(rows, actions.count(), p, MarketAdminRepository.SIZE);
    }

    // ── 서비스 판매 멈추기 · 풀기 ───────────────────────────

    /** 판매를 멈춰요. 풀기 전에는 주인도 다시 올릴 수 없어요 (ShopService.changeStatus) */
    @Transactional
    public void stopService(long userId, long id, String reason) {
        String why = start(userId, reason);
        Item s = repo.lockService(id).orElseThrow(() -> notFound("서비스를"));
        if (actions.stopped(Target.SERVICE, id)) {
            throw state("이미 멈춘 서비스예요");
        }
        if ("DRAFT".equals(s.status())) {
            throw state("아직 판매하지 않는 서비스예요");
        }
        repo.pauseService(id);
        actions.add(userId, Action.STOP, Target.SERVICE, id, s.title(), why);
        notices.send(Action.STOP, Target.SERVICE, id, s.title(), why, access.profileUserIds(s.ownerId()),
                "관리자가 '" + s.title() + "' 서비스 판매를 멈췄어요", "/market/products");
    }

    /** 다시 팔 수 있게 풀어요. 바로 판매하지는 않고, 주인이 확인하고 올려요 */
    @Transactional
    public void releaseService(long userId, long id, String reason) {
        String why = start(userId, reason);
        Item s = repo.lockService(id).orElseThrow(() -> notFound("서비스를"));
        if (!actions.stopped(Target.SERVICE, id)) {
            throw state("관리자가 멈춘 서비스가 아니에요");
        }
        actions.add(userId, Action.RELEASE, Target.SERVICE, id, s.title(), why);
        notices.settle(Target.SERVICE, id);
        notifier.toProfile(NotificationType.MARKET, s.ownerId(), "'" + s.title() + "' 서비스를 다시 판매할 수 있어요", "내 서비스에서 판매를 다시 시작해 주세요",
                "/market/products", null);
    }

    /** 멈춘 서비스를 지워요. 되돌릴 수 없어요. 이미 시작한 외주는 그대로 이어져요 */
    @Transactional
    public void deleteService(long userId, long id, String reason) {
        String why = startDelete(userId, reason);
        Item s = repo.lockService(id).orElseThrow(() -> notFound("서비스를"));
        if (!actions.stopped(Target.SERVICE, id)) {
            throw state("먼저 판매를 멈춘 서비스만 지울 수 있어요");
        }
        notices.send(Action.DELETE, Target.SERVICE, id, s.title(), why, access.profileUserIds(s.ownerId()),
                "관리자가 '" + s.title() + "' 서비스를 삭제했어요", "/market/products");
        repo.deleteService(id);
        actions.add(userId, Action.DELETE, Target.SERVICE, id, s.title(), why);
    }

    // ── 의뢰 멈추기 · 풀기 ─────────────────────────────────

    /** 견적 받기를 멈춰요. 풀기 전에는 다시 열거나 전문가를 고를 수 없어요 (RequestService) */
    @Transactional
    public void stopRequest(long userId, long id, String reason) {
        String why = start(userId, reason);
        Item r = repo.lockRequest(id).orElseThrow(() -> notFound("의뢰를"));
        if (actions.stopped(Target.REQUEST, id)) {
            throw state("이미 멈춘 의뢰예요");
        }
        if ("AWARDED".equals(r.status())) {
            throw state("이미 전문가를 고른 의뢰는 멈출 수 없어요");
        }
        repo.closeRequest(id);
        actions.add(userId, Action.STOP, Target.REQUEST, id, r.title(), why);
        notices.send(Action.STOP, Target.REQUEST, id, r.title(), why, List.of(r.ownerId()),
                "관리자가 '" + r.title() + "' 의뢰를 멈췄어요", "/market/requests/" + id);
    }

    @Transactional
    public void releaseRequest(long userId, long id, String reason) {
        String why = start(userId, reason);
        Item r = repo.lockRequest(id).orElseThrow(() -> notFound("의뢰를"));
        if (!actions.stopped(Target.REQUEST, id)) {
            throw state("관리자가 멈춘 의뢰가 아니에요");
        }
        actions.add(userId, Action.RELEASE, Target.REQUEST, id, r.title(), why);
        notices.settle(Target.REQUEST, id);
        notifier.toUsers(NotificationType.MARKET, List.of(r.ownerId()), "'" + r.title() + "' 의뢰를 다시 열 수 있어요", "의뢰에서 견적 받기를 다시 시작해 주세요",
                "/market/requests/" + id, null);
    }

    /** 멈춘 의뢰를 지워요. 되돌릴 수 없어요. 결과를 기다리던 전문가에게도 알려요 (RequestService) */
    @Transactional
    public void deleteRequest(long userId, long id, String reason) {
        String why = startDelete(userId, reason);
        Item r = repo.lockRequest(id).orElseThrow(() -> notFound("의뢰를"));
        if (!actions.stopped(Target.REQUEST, id)) {
            throw state("먼저 멈춘 의뢰만 지울 수 있어요");
        }
        notices.send(Action.DELETE, Target.REQUEST, id, r.title(), why, List.of(r.ownerId()),
                "관리자가 '" + r.title() + "' 의뢰를 삭제했어요", "/contracts");
        requests.deleteByAdmin(id);
        actions.add(userId, Action.DELETE, Target.REQUEST, id, r.title(), why);
    }

    // ── 리뷰 · 분쟁 ──────────────────────────────────────

    /** 숨긴 리뷰는 화면과 별점 계산에서 빠져요. 지우지는 않아서 다시 보이게 할 수 있어요 */
    @Transactional
    public void setReviewHidden(long userId, long id, boolean hidden, String reason) {
        String why = start(userId, reason);
        ReviewItem v = lockReview(id);
        if (v.hidden() == hidden) {
            throw state(hidden ? "이미 숨긴 리뷰예요" : "숨기지 않은 리뷰예요");
        }
        repo.setReviewHidden(id, hidden);
        actions.add(userId, hidden ? Action.HIDE : Action.SHOW, Target.REVIEW, id, v.title(), why);
        if (hidden) {
            notices.send(Action.HIDE, Target.REVIEW, id, v.title(), why, List.of(v.clientId()),
                    "'" + v.title() + "' 외주에 쓴 리뷰를 관리자가 숨겼어요", "/contracts");
        } else {
            notices.settle(Target.REVIEW, id);
            notifier.toUsers(NotificationType.MARKET, List.of(v.clientId()), "'" + v.title() + "' 외주에 쓴 리뷰를 관리자가 다시 보이게 했어요", "이유: " + why, "/contracts", null);
        }
    }

    /** 숨긴 리뷰를 지워요. 되돌릴 수 없어요. 같은 외주에 리뷰를 다시 쓸 수 없게 줄은 숨긴 채로 남겨요 */
    @Transactional
    public void deleteReview(long userId, long id, String reason) {
        String why = startDelete(userId, reason);
        ReviewItem v = lockReview(id);
        if (!v.hidden()) {
            throw state("먼저 숨긴 리뷰만 지울 수 있어요");
        }
        notices.send(Action.DELETE, Target.REVIEW, id, v.title(), why, List.of(v.clientId()),
                "'" + v.title() + "' 외주에 쓴 리뷰를 관리자가 삭제했어요", "/contracts");
        actions.add(userId, Action.DELETE, Target.REVIEW, id, v.title(), why);
    }

    private ReviewItem lockReview(long id) {
        return repo.lockReview(id).filter(v -> !actions.deleted(Target.REVIEW, id)).orElseThrow(() -> notFound("리뷰를"));
    }

    /** 멈춘 외주를 풀고 처리 내용을 양쪽에 알려요. 자동 확정이 다시 돌아요. 아직 답변 전인 문의면 이 내용이 답변이 돼요. 환불·지급은 여기서 하지 않아요 */
    @Transactional
    public void resolveDispute(long userId, long id, String resolution) {
        String text = start(userId, resolution);
        DisputeItem d = repo.lockDispute(id).orElseThrow(() -> notFound("문의를"));
        if (!"OPEN".equals(d.status())) {
            throw state("이미 해결된 문의예요");
        }
        repo.resolveDispute(d, userId, text);
        actions.add(userId, Action.RESOLVE, Target.DISPUTE, id, d.title(), text);
        String title = "관리자가 '" + d.title() + "' 외주를 확인했어요. 자동 확정이 다시 시작돼요";
        String link = "/contracts/" + d.contractId();
        notifier.toUsers(NotificationType.MARKET, List.of(d.clientId()), title, text, link, null);
        notifier.toProfile(NotificationType.MARKET, d.profileId(), title, text, link, null);
    }

    // ── 도움 ─────────────────────────────────────────────

    /** 바꾸기 전 공통 확인: 관리자 → 기록할 표 → 이유 */
    private String start(long userId, String reason) {
        admins.requireAdmin(userId);
        actions.requireReady();
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이유를 적어 주세요");
        }
        if (why.length() > MAX_REASON) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이유는 " + MAX_REASON + "자까지 적을 수 있어요");
        }
        return why;
    }

    /** 지우기 전 확인. 안내 창 표(V115)가 있어야 지울 수 있어요 */
    private String startDelete(long userId, String reason) {
        String why = start(userId, reason);
        if (!notices.ready()) {
            throw new BusinessException(ErrorCode.MARKET_ADMIN_NOT_READY, "삭제 안내를 남길 표가 아직 DB 에 없어서 지금은 지울 수 없어요");
        }
        return why;
    }

    private static int page(int page) {
        return Math.clamp(page, 1, MAX_PAGE);
    }

    private static String query(String q) {
        String t = q == null ? "" : q.strip();
        return t.length() > 100 ? t.substring(0, 100) : t;
    }

    /** 비었으면 전체(""), 모르는 값이면 400 */
    private static String oneOf(String value, String... allowed) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (!Set.of(allowed).contains(value)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "고를 수 없는 조건이에요");
        }
        return value;
    }

    private static BusinessException notFound(String what) {
        return new BusinessException(ErrorCode.NOT_FOUND, what + " 찾을 수 없어요");
    }

    private static BusinessException state(String message) {
        return new BusinessException(ErrorCode.CONTRACT_STATE, message);
    }
}
