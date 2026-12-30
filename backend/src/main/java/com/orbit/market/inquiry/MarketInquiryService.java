package com.orbit.market.inquiry;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.market.admin.MarketAdminDtos.Paged;
import com.orbit.market.admin.MarketAdmins;
import com.orbit.market.common.MarketImages;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.contract.ContractDtos.HelpContext;
import com.orbit.market.contract.ContractService;
import com.orbit.market.inquiry.MarketInquiryDtos.Category;
import com.orbit.market.inquiry.MarketInquiryDtos.HelpForm;
import com.orbit.market.inquiry.MarketInquiryDtos.HelpReason;
import com.orbit.market.inquiry.MarketInquiryDtos.HelpSent;
import com.orbit.market.inquiry.MarketInquiryDtos.InquiryForm;
import com.orbit.market.inquiry.MarketInquiryDtos.InquiryRow;
import com.orbit.market.inquiry.MarketInquiryDtos.MyInquiry;
import com.orbit.market.inquiry.MarketInquiryDtos.Role;
import com.orbit.market.message.MessageDtos.MarketEvent;
import com.orbit.market.message.MessageService;
import com.orbit.notification.NotificationType;

/**
 * 마켓 문의 사항: 회원이 묻고 관리자가 한 번 답해요.
 * 새 문의는 관리자에게, 답변은 문의한 사람에게 {@code /user/queue/market} 의 INQUIRY 이벤트로 바로 알려서 메뉴의 빨간 숫자가 바뀌어요.
 */
@Service
public class MarketInquiryService {

    private static final int MAX_TITLE = 100;
    private static final int MAX_BODY = 2000;
    private static final int MAX_IMAGES = 3;
    private static final int MAX_PER_DAY = 10;

    private final MarketInquiryRepository repo;
    private final MarketAdmins admins;
    private final MarketNotifier notifier;
    private final RealtimeRelay realtime;
    private final ContractService contracts;

    public MarketInquiryService(MarketInquiryRepository repo, MarketAdmins admins, MarketNotifier notifier, RealtimeRelay realtime,
                                ContractService contracts) {
        this.repo = repo;
        this.admins = admins;
        this.notifier = notifier;
        this.realtime = realtime;
        this.contracts = contracts;
    }

    @Transactional
    public long ask(long userId, InquiryForm form) {
        requireReady();
        Role role = pick(Role.class, form.role(), "어느 화면에서 문의했는지 알 수 없어요");
        Category category = pick(Category.class, form.category(), "문의 종류를 골라 주세요");
        String title = text(form.title(), MAX_TITLE, "제목");
        String body = text(form.body(), MAX_BODY, "문의 내용");
        List<String> images = images(form.images());
        requireUnderLimit(userId);
        long id = repo.insert(userId, role.name(), category.name(), title, body, images);
        push(admins.userIds());
        return id;
    }

    /** 외주 화면의 "도움이 필요해요". 어느 외주의 어느 단계인지 붙이고, 이유에 따라 자동 확정도 멈춰요. 당사자가 아니면 404 */
    @Transactional
    public HelpSent askHelp(long userId, long contractId, HelpForm form) {
        requireReady();
        HelpReason reason = pick(HelpReason.class, form.reason(), "무엇을 도와드릴지 골라 주세요");
        String body = text(form.body(), MAX_BODY, "내용");
        List<String> images = images(form.images());
        HelpContext help = contracts.askHelp(contractId, userId, reason.name());
        if (help.holdId() == null) {
            requireUnderLimit(userId); // 돈이 걸린 문의는 횟수로 막지 않아요
        }
        long id = repo.insertHelp(userId, help.role().name(), reason.label, body, images, contractId, help.step(), help.holdId());
        push(admins.userIds());
        return new HelpSent(id, help.holdId() != null);
    }

    @Transactional(readOnly = true)
    public List<MyInquiry> mine(long userId) {
        return repo.ready() ? repo.mine(userId) : List.of();
    }

    @Transactional(readOnly = true)
    public long unread(long userId) {
        return repo.ready() ? repo.countUnread(userId) : 0;
    }

    /** 답변을 읽었어요. 남의 문의면 아무 일도 없어요 */
    @Transactional
    public void read(long userId, long id) {
        if (repo.ready()) {
            repo.read(userId, id);
        }
    }

    // ── 관리자 ───────────────────────────────────────────

    @Transactional(readOnly = true)
    public Paged<InquiryRow> list(long adminId, String status, String q, int page) {
        admins.requireAdmin(adminId);
        String st = status == null ? "" : status.strip();
        if (!List.of("", "OPEN", "HELD", "ANSWERED").contains(st)) {
            throw bad("고를 수 없는 조건이에요");
        }
        String word = q == null ? "" : q.strip();
        if (word.length() > 100) {
            throw bad("검색어는 100자까지예요");
        }
        int p = Math.clamp(page, 1, 100_000);
        return repo.ready() ? new Paged<>(repo.list(st, word, p), repo.count(st, word), p, MarketInquiryRepository.SIZE)
                : new Paged<>(List.of(), 0, p, MarketInquiryRepository.SIZE);
    }

    @Transactional
    public void answer(long adminId, long id, String answer) {
        admins.requireAdmin(adminId);
        requireReady();
        String text = text(answer, MAX_BODY, "답변");
        var asked = repo.find(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "문의를 찾을 수 없어요"));
        if (!repo.answer(id, adminId, text)) {
            throw new BusinessException(ErrorCode.MARKET_INQUIRY_STATE, "다른 관리자가 이미 답변했어요");
        }
        String page = Role.WORKER.name().equals(asked.role()) ? "/studio/inquiries" : "/market/inquiries";
        notifier.toUsers(NotificationType.MARKET, List.of(asked.userId()), "문의하신 내용에 답변이 왔어요", asked.title(), page + "?id=" + id, null);
        push(List.of(asked.userId()));
        push(admins.userIds()); // 다른 관리자 화면의 숫자도 줄어들게
    }

    private void push(List<Long> userIds) {
        for (Long id : userIds) {
            realtime.toUser(id, MessageService.USER_QUEUE, new MarketEvent("INQUIRY", 0, null));
        }
    }

    private void requireUnderLimit(long userId) {
        if (repo.countToday(userId) >= MAX_PER_DAY) {
            throw new BusinessException(ErrorCode.MARKET_INQUIRY_STATE, "문의는 하루에 " + MAX_PER_DAY + "번까지 할 수 있어요. 내일 다시 해 주세요");
        }
    }

    private static List<String> images(List<String> urls) {
        List<String> images = urls == null ? List.of() : urls.stream().map(u -> MarketImages.check(u, "사진"))
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (images.size() > MAX_IMAGES) {
            throw bad("사진은 " + MAX_IMAGES + "장까지 올릴 수 있어요");
        }
        return images;
    }

    private void requireReady() {
        if (!repo.ready()) {
            throw new BusinessException(ErrorCode.MARKET_INQUIRY_NOT_READY);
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

    private static String text(String s, int max, String what) {
        String t = s == null ? "" : s.strip();
        if (t.isEmpty()) {
            throw bad(what + "을(를) 적어 주세요");
        }
        if (t.length() > max) {
            throw bad(what + "은(는) " + max + "자까지 적을 수 있어요");
        }
        return t;
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
