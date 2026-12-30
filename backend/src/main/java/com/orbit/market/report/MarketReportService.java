package com.orbit.market.report;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.admin.MarketAdminActions;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.admin.MarketAdminService;
import com.orbit.market.admin.MarketAdmins;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.report.MarketReportDtos.HandleForm;
import com.orbit.market.report.MarketReportDtos.MyReport;
import com.orbit.market.report.MarketReportDtos.Reason;
import com.orbit.market.report.MarketReportDtos.ReportForm;
import com.orbit.market.report.MarketReportDtos.ReportGroup;
import com.orbit.market.report.MarketReportDtos.Result;
import com.orbit.market.report.MarketReportDtos.Target;
import com.orbit.market.report.MarketReportRepository.Found;
import com.orbit.market.report.MarketReportRepository.MessageHead;
import com.orbit.market.report.MarketReportRepository.Row;
import com.orbit.market.report.MarketReportRepository.ThreadHead;
import com.orbit.market.request.RequestService;
import com.orbit.notification.NotificationType;

/**
 * 마켓 신고. 볼 수 있는 것만 신고할 수 있고, 내 것은 신고할 수 없어요.
 * 신고가 쌓여도 저절로 숨기지 않아요 (몰아서 신고하는 장난을 막으려고). 처리는 관리자가 해요.
 * 신고당한 쪽에는 누가 신고했는지 알리지 않아요.
 */
@Service
public class MarketReportService {

    private static final int MAX_TEXT = 500;
    private static final int MAX_PER_DAY = 20;
    /** 대화방 신고에 같이 보내는 최근 메시지 수 */
    private static final int THREAD_MESSAGES = 20;

    private final MarketReportRepository repo;
    private final MarketAccess access;
    private final RequestService requests;
    private final MarketNotifier notifier;
    private final MarketAdmins admins;
    private final MarketAdminService adminService;
    private final MarketAdminActions actions;

    public MarketReportService(MarketReportRepository repo, MarketAccess access, RequestService requests, MarketNotifier notifier,
                               MarketAdmins admins, MarketAdminService adminService, MarketAdminActions actions) {
        this.repo = repo;
        this.access = access;
        this.requests = requests;
        this.notifier = notifier;
        this.admins = admins;
        this.adminService = adminService;
        this.actions = actions;
    }

    // ── 신고하기 ─────────────────────────────────────────

    @Transactional
    public void report(long userId, ReportForm form) {
        requireReady();
        Target type = pick(Target.class, form.targetType(), "신고할 것을 찾을 수 없어요");
        Reason reason = pick(Reason.class, form.reason(), "신고 사유를 골라 주세요");
        if (form.targetId() == null) {
            throw bad("신고할 것을 찾을 수 없어요");
        }
        String detail = text(form.detail());
        if (reason == Reason.OTHER && detail == null) {
            throw bad("어떤 문제인지 적어 주세요");
        }
        Found found = find(userId, type, form.targetId());
        if (repo.countToday(userId) >= MAX_PER_DAY) {
            throw state("신고는 하루에 " + MAX_PER_DAY + "번까지 할 수 있어요. 내일 다시 해 주세요");
        }
        if (!repo.insert(userId, type, form.targetId(), found, reason.name(), detail)) {
            throw state("이미 신고했어요. 관리자가 확인하고 있어요");
        }
    }

    @Transactional(readOnly = true)
    public List<MyReport> mine(long userId) {
        return repo.ready() ? repo.mine(userId) : List.of();
    }

    /** 신고할 것을 찾아요. 볼 수 없는 것은 있는지도 모르게 404 */
    private Found find(long userId, Target type, long id) {
        return switch (type) {
            case SERVICE -> notMine(userId, repo.service(id));
            case PROFILE -> notMine(userId, repo.profile(id));
            case REVIEW -> notMine(userId, repo.review(id));
            case REQUEST -> {
                requests.requireVisible(id, userId);
                yield notMine(userId, repo.request(id));
            }
            case THREAD -> {
                ThreadHead t = thread(userId, id);
                boolean client = t.clientId() == userId;
                yield new Found((client ? t.profileName() : t.clientName()) + "님과의 대화", client ? t.profileUserId() : (Long) t.clientId(),
                        client ? t.profileId() : null, repo.messages(id, null, THREAD_MESSAGES));
            }
            case MESSAGE -> {
                MessageHead m = repo.message(id).orElseThrow(MarketReportService::notFound);
                ThreadHead t = thread(userId, m.threadId());
                if (m.senderId() == null) {
                    throw notFound();
                }
                if (m.fromClient() == (t.clientId() == userId)) {
                    throw bad("우리 쪽에서 보낸 메시지는 신고할 수 없어요");
                }
                var evidence = repo.messages(m.threadId(), id, 1);
                yield new Found(evidence.getFirst().who() + "님의 메시지", m.senderId(), m.fromClient() ? null : (Long) t.profileId(), evidence);
            }
        };
    }

    private ThreadHead thread(long userId, long threadId) {
        ThreadHead t = repo.thread(threadId).orElseThrow(MarketReportService::notFound);
        if (t.clientId() != userId && !access.isProfileMember(t.profileId(), userId)) {
            throw notFound();
        }
        return t;
    }

    private Found notMine(long userId, java.util.Optional<Found> found) {
        Found f = found.orElseThrow(MarketReportService::notFound);
        if ((f.userId() != null && f.userId() == userId) || (f.profileId() != null && access.isProfileMember(f.profileId(), userId))) {
            throw bad("내 것은 신고할 수 없어요");
        }
        return f;
    }

    // ── 관리자 ───────────────────────────────────────────

    @Transactional(readOnly = true)
    public Paged<ReportGroup> list(long adminId, String status, int page) {
        admins.requireAdmin(adminId);
        String st = status == null || status.isBlank() ? null : status;
        if (st != null && !List.of("OPEN", "ACTIONED", "DISMISSED").contains(st)) {
            throw bad("고를 수 없는 조건이에요");
        }
        int p = Math.clamp(page, 1, 100_000);
        return repo.ready() ? new Paged<>(repo.groups(st, p).stream()
                        .map(g -> aboutMe(adminId, repo.accusedUser(g.id()), g.accusedProfileId()) ? g.hideReporters() : g).toList(), repo.countGroups(st), p, MarketReportRepository.SIZE)
                : new Paged<>(List.of(), 0, p, MarketReportRepository.SIZE);
    }

    /** 신고 하나를 처리하면 같은 대상의 처리 전 신고가 모두 끝나고, 신고한 사람들에게 결과가 가요 */
    @Transactional
    public void handle(long adminId, long reportId, HandleForm form) {
        admins.requireAdmin(adminId);
        requireReady();
        actions.requireReady();
        Result result = pick(Result.class, form.result(), "어떻게 처리할지 골라 주세요");
        String note = text(form.note());
        if (note == null) {
            throw bad("이유를 적어 주세요");
        }
        List<Row> rows = repo.lockOpen(reportId);
        if (rows.isEmpty()) {
            throw state("이미 처리한 신고예요");
        }
        Row r = rows.getFirst();
        if (aboutMe(adminId, r.userId(), r.profileId())) {
            throw bad("나에 대한 신고는 다른 관리자가 처리해야 해요");
        }
        apply(adminId, r, result, note);
        repo.close(rows, adminId, result.name());
        boolean ok = result != Result.DISMISS;
        notifier.toUsers(NotificationType.MARKET, rows.stream().map(Row::reporterId).distinct().toList(),
                ok ? "신고하신 내용을 확인하고 조치했어요" : "신고하신 내용을 확인했어요",
                r.label() + (ok ? " · 알려 주셔서 고마워요" : " · 이용 규칙을 어긴 점은 찾지 못했어요. " + note), "/market/reports", null);
    }

    private boolean aboutMe(long adminId, Long userId, Long profileId) {
        return (userId != null && userId == adminId) || (profileId != null && access.isProfileMember(profileId, adminId));
    }

    private void apply(long adminId, Row r, Result result, String note) {
        MarketAdminActions.Target target = MarketAdminActions.Target.valueOf(r.type().name());
        switch (result) {
            case STOP -> {
                if (r.type() != Target.SERVICE && r.type() != Target.REQUEST) {
                    throw bad("서비스와 의뢰만 멈출 수 있어요");
                }
                if (!actions.stopped(target, r.targetId())) { // 다른 화면에서 이미 멈췄으면 신고만 끝내요
                    if (r.type() == Target.SERVICE) {
                        adminService.stopService(adminId, r.targetId(), note);
                    } else {
                        adminService.stopRequest(adminId, r.targetId(), note);
                    }
                }
            }
            case HIDE -> {
                if (r.type() != Target.REVIEW) {
                    throw bad("리뷰만 숨길 수 있어요");
                }
                if (repo.review(r.targetId()).isPresent()) { // 이미 숨겼으면 신고만 끝내요
                    adminService.setReviewHidden(adminId, r.targetId(), true, note);
                }
            }
            case WARN -> {
                String title = "마켓 이용 규칙 경고를 받았어요";
                String body = r.label() + " · 이유: " + note;
                if (r.userId() != null) {
                    notifier.toUsers(NotificationType.MARKET, List.of(r.userId()), title, body, "/market/terms", null);
                } else if (r.profileId() != null) {
                    notifier.toProfile(NotificationType.MARKET, r.profileId(), title, body, "/market/terms", null);
                } else {
                    throw state("탈퇴한 회원이라 경고를 보낼 수 없어요. 문제 없음으로 끝내 주세요");
                }
                actions.add(adminId, MarketAdminActions.Action.WARN, target, r.targetId(), r.label(), note);
            }
            case DISMISS -> actions.add(adminId, MarketAdminActions.Action.DISMISS, target, r.targetId(), r.label(), note);
        }
    }

    // ── 도움 ─────────────────────────────────────────────

    private void requireReady() {
        if (!repo.ready()) {
            throw new BusinessException(ErrorCode.MARKET_REPORT_NOT_READY);
        }
    }

    private static <E extends Enum<E>> E pick(Class<E> type, String value, String message) {
        for (E e : type.getEnumConstants()) {
            if (e.name().equals(value)) {
                return e;
            }
        }
        throw bad(message);
    }

    /** 앞뒤 빈칸을 뺀 글. 비었으면 null */
    private static String text(String s) {
        String t = s == null ? "" : s.strip();
        if (t.length() > MAX_TEXT) {
            throw bad(MAX_TEXT + "자까지 적을 수 있어요");
        }
        return t.isEmpty() ? null : t;
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }

    private static BusinessException state(String message) {
        return new BusinessException(ErrorCode.MARKET_REPORT_STATE, message);
    }

    private static BusinessException notFound() {
        return new BusinessException(ErrorCode.NOT_FOUND, "신고할 것을 찾을 수 없어요. 이미 내려갔을 수 있어요");
    }
}
