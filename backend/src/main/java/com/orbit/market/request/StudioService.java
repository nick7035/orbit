package com.orbit.market.request;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.common.MarketCodes;
import com.orbit.market.common.MarketCodes.Category;
import com.orbit.market.common.MarketCodes.InboxStatus;
import com.orbit.market.message.MessageDtos.QuoteForm;
import com.orbit.market.message.MessageDtos.QuoteView;
import com.orbit.market.message.MessageRepository;
import com.orbit.market.message.MessageService;
import com.orbit.market.request.StudioDtos.InboxItem;

/**
 * 외주 스튜디오 의뢰함 (마켓 B). 내 프로필로 들어온 의뢰를 한곳에 모아요.
 *
 * <p>1차: 마켓에서 온 것(지원한 의뢰·초대받은 의뢰, 지원·초대 때 자동으로 들어와요). 외부 사이트 의뢰는 받지 않아요.
 * 상태: NEW → QUESTION(질문 보냄) / QUOTED(견적 보냄) / DECLINED(거절) / ACCEPTED(계약됨).
 */
@Service
public class StudioService {

    private final StudioRepository inbox;
    private final MarketAccess access;
    private final MessageService messages;
    private final MessageRepository messageRepo;
    private final RequestRepository requests;
    private RequestService requestService;

    @org.springframework.beans.factory.annotation.Autowired
    void setRequestService(@org.springframework.context.annotation.Lazy RequestService requestService) {
        this.requestService = requestService;
    }

    public StudioService(StudioRepository inbox, MarketAccess access, MessageService messages,
                         MessageRepository messageRepo, RequestRepository requests) {
        this.requests = requests;
        this.inbox = inbox;
        this.access = access;
        this.messages = messages;
        this.messageRepo = messageRepo;
    }

    /** 내가 활동할 수 있는 마켓 프로필 (의뢰함·지원할 때 고르는 목록) */
    @Transactional(readOnly = true)
    public List<ProfileBrief> myProfiles(long userId) {
        return access.myProfiles(userId);
    }

    @Transactional(readOnly = true)
    public List<InboxItem> list(long userId, long profileId, String category, String status) {
        access.requireProfileMember(profileId, userId);
        Category c = MarketCodes.parse(Category.class, category, "분야");
        InboxStatus s = MarketCodes.parse(InboxStatus.class, status, "상태");
        return inbox.list(profileId, c == null ? null : c.name(), s == null ? null : s.name());
    }

    @Transactional(readOnly = true)
    public InboxItem get(long itemId, long userId) {
        return own(itemId, userId);
    }

    /** 의뢰함 항목을 열어 봤어요 (메뉴 숫자에서 빠져요) */
    @Transactional
    public void markSeen(long itemId, long userId) {
        own(itemId, userId);
        inbox.markSeen(itemId);
    }

    /** 의뢰 주소: 의뢰인 화면(/market/requests/14)과 작업자 화면(/market/work/requests/14) 둘 다, 또는 번호만 */
    private static final java.util.regex.Pattern REQUEST_URL = java.util.regex.Pattern.compile("(?:/market/(?:work/)?requests/|^\\s*)(\\d{1,12})(?:\\D|$)");
    private static final java.util.regex.Pattern REQUEST_PATH = java.util.regex.Pattern.compile("/market/(?:work/)?requests/\\d");

    /**
     * Orbit 의뢰 주소(…/market/requests/14 · …/market/work/requests/14) 나 번호로 의뢰함에 가져오기. 다른 사이트 주소는 받지 않아요.
     * 볼 수 있는 의뢰(공개 모집 중 · 초대 · 지원)만, 내가 올린 일은 빼요. 가져오면 AI 분석을 바로 할 수 있어요
     */
    @Transactional
    public InboxItem importRequest(long userId, Long profileId, String url) {
        if (profileId == null) {
            throw bad("어느 프로필로 가져올지 골라 주세요");
        }
        access.requireProfileMember(profileId, userId);
        String text = url == null ? "" : url.strip();
        java.util.regex.Matcher m = REQUEST_URL.matcher(text);
        if (text.isEmpty() || !m.find() || (text.contains("://") && !REQUEST_PATH.matcher(text).find())) {
            throw bad("Orbit 의뢰 주소를 붙여 넣어 주세요 (예: …/market/requests/14). 다른 사이트 주소는 받지 않아요");
        }
        long requestId = Long.parseLong(m.group(1));
        requestService.detail(requestId, userId); // 볼 수 없는 의뢰면 여기서 막혀요
        RequestRepository.RequestRow r = requests.find(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
        if (access.isProfileMember(profileId, r.clientId())) {
            throw bad("내가(우리 팀이) 올린 의뢰는 가져올 수 없어요. 다른 사람이 올린 의뢰 주소를 붙여 넣어 주세요");
        }
        inbox.ensureMarketItem(profileId, r);
        InboxItem item = inbox.findMarketItem(profileId, requestId).orElseThrow();
        inbox.markSeen(item.id()); // 내가 직접 가져온 것이라 새 의뢰 숫자에 넣지 않아요
        return item;
    }

    /**
     * 질문 보내기. 마켓 의뢰면 의뢰인과의 대화방에 메시지를 보내요.
     * 외부 의뢰는 보낼 곳이 없어서 상태만 "질문 보냄" 으로 바꿔요 (외부 사이트에서 직접 물어봐요).
     */
    @Transactional
    public InboxItem question(long itemId, long userId, String body) {
        InboxItem item = own(itemId, userId);
        requireUndecided(item);
        requireOpenRequest(item);
        if (item.requestId() != null && item.clientId() != null) {
            long threadId = messages.threadFor(item.clientId(), item.profileId(), item.requestId(), null);
            messages.send(threadId, userId, body);
        }
        if (InboxStatus.NEW.name().equals(item.status())) {
            inbox.setStatus(itemId, InboxStatus.QUESTION.name());
        }
        return inbox.find(itemId).orElseThrow();
    }

    @Transactional
    public InboxItem decline(long itemId, long userId) {
        InboxItem item = own(itemId, userId);
        requireUndecided(item);
        // 내가 지원한 마켓 의뢰면 "거절" 이 아니라 지원 취소예요. 의뢰인의 지원 목록에서도 빠져요
        if (item.requestId() != null) {
            requests.findApplication(item.requestId(), item.profileId())
                    .filter(a -> "PENDING".equals(a.status()) || "ON_HOLD".equals(a.status()))
                    .ifPresent(a -> requests.setApplicationStatus(a.id(), "WITHDRAWN"));
        }
        inbox.setStatus(itemId, InboxStatus.DECLINED.name());
        return inbox.find(itemId).orElseThrow();
    }

    /** 보관 (목록에서 숨기기) */
    @Transactional
    public InboxItem archive(long itemId, long userId) {
        own(itemId, userId);
        inbox.setStatus(itemId, InboxStatus.ARCHIVED.name());
        return inbox.find(itemId).orElseThrow();
    }

    /** 마켓 의뢰의 의뢰인 대화방 번호 (없으면 만들어요). 견적은 이 대화방에서 보내요 */
    @Transactional
    public long openThread(long itemId, long userId) {
        InboxItem item = own(itemId, userId);
        if (item.requestId() == null || item.clientId() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "외부 의뢰는 대화방이 없어요");
        }
        return messages.threadFor(item.clientId(), item.profileId(), item.requestId(), null);
    }

    /**
     * 견적 보내기. 마켓 의뢰면 의뢰인 대화방에 견적을 보내고(의뢰인이 수락하면 계약),
     * 외부 의뢰면 견적만 저장해요 (외부 사이트에 옮겨 적을 때 쓰는 초안).
     */
    @Transactional
    public QuoteView quote(long itemId, long userId, QuoteForm form) {
        InboxItem item = own(itemId, userId);
        requireUndecided(item);
        requireOpenRequest(item);
        QuoteView q;
        if (item.requestId() != null && item.clientId() != null) {
            long threadId = messages.threadFor(item.clientId(), item.profileId(), item.requestId(), null);
            q = messages.sendQuote(threadId, userId, form);
        } else {
            long quoteId = messages.insertQuote(null, item.profileId(), item.clientId(), null, userId, form);
            q = messageRepo.quoteView(quoteId).orElseThrow();
        }
        inbox.setQuoted(itemId, q.id());
        return q;
    }

    private InboxItem own(long itemId, long userId) {
        InboxItem item = inbox.find(itemId).orElseThrow(() -> new BusinessException(ErrorCode.INBOX_NOT_FOUND));
        if (!access.isProfileMember(item.profileId(), userId)) {
            throw new BusinessException(ErrorCode.INBOX_NOT_FOUND);
        }
        // 내(우리 프로필)가 올린 의뢰는 의뢰함에서 다루지 않아요. 의뢰인 쪽은 '내가 올린 일'에서 관리해요
        if (item.clientId() != null && access.isProfileMember(item.profileId(), item.clientId())) {
            throw new BusinessException(ErrorCode.INBOX_NOT_FOUND);
        }
        return item;
    }

    private static void requireUndecided(InboxItem item) {
        if (InboxStatus.ACCEPTED.name().equals(item.status()) || InboxStatus.DECLINED.name().equals(item.status())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "이미 수락했거나 거절한 의뢰예요");
        }
    }

    /** 마켓 의뢰가 마감·결정·삭제됐으면 질문·견적을 막아요 (보관함으로 넘어간 의뢰함 항목도 여기서 걸려요) */
    private void requireOpenRequest(InboxItem item) {
        if (item.requestId() == null) {
            return;
        }
        boolean open = requests.find(item.requestId()).map(r -> "OPEN".equals(r.status())).orElse(false);
        if (!open) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "마감됐거나 다른 전문가가 선택된 의뢰예요");
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT, message);
    }
}
