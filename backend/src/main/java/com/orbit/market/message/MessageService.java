package com.orbit.market.message;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.market.common.MarketAccess;
import com.orbit.market.common.MarketCodes.QuoteStatus;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.common.MilestonePlan;
import com.orbit.market.common.MilestonePlan.Step;
import com.orbit.market.contract.ContractDtos.ContractDraft;
import com.orbit.market.contract.ContractDtos.ContractStarted;
import com.orbit.market.contract.ContractDtos.Source;
import com.orbit.market.contract.ContractService;
import com.orbit.market.message.MessageDtos.MarketEvent;
import com.orbit.market.message.MessageDtos.MessageView;
import com.orbit.market.message.MessageDtos.OpenThreadForm;
import com.orbit.market.message.MessageDtos.QuoteForm;
import com.orbit.market.message.MessageDtos.QuoteView;
import com.orbit.market.message.MessageDtos.ThreadDetail;
import com.orbit.market.message.MessageDtos.ThreadSummary;
import com.orbit.market.message.MessageRepository.FileRow;
import com.orbit.market.message.MessageRepository.QuoteRow;
import com.orbit.market.message.MessageRepository.ThreadRow;
import com.orbit.market.request.RequestService;
import com.orbit.market.request.StudioRepository;
import com.orbit.notification.NotificationType;

/**
 * 마켓 대화방 · 메시지 · 맞춤 견적 (마켓 B).
 *
 * <p>대화방에 들어올 수 있는 사람: 의뢰인 본인 + 작업자 프로필(개인이면 본인, 팀이면 팀원).
 * 남의 대화방은 있는지도 알려 주지 않아요 (404).
 *
 * <p>새 메시지는 참여자 모두에게 {@code /user/queue/market} 으로 실시간 전달돼요 (다른 서버에 붙은 사람에게도).
 * 이벤트 type: MESSAGE(새 메시지) / READ(상대가 읽음) / QUOTE(견적이 오거나 수락·거절됨).
 */
@Service
public class MessageService {

    public static final String USER_QUEUE = "/queue/market";
    private static final int DEFAULT_QUOTE_DAYS = 14;
    static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 50L * 1024 * 1024;

    private final MessageRepository repo;
    private final MarketAccess access;
    private final MilestonePlan plan;
    private final ContractService contracts;
    private final StudioRepository inbox;
    private final RealtimeRelay realtime;
    private final MarketNotifier notifier;
    private final StorageService storage;
    private final MessageFileSigner signer;

    private final RequestService requestService;

    public MessageService(MessageRepository repo, MarketAccess access, MilestonePlan plan, ContractService contracts,
                          StudioRepository inbox, RealtimeRelay realtime, MarketNotifier notifier,
                          StorageService storage, MessageFileSigner signer, RequestService requestService) {
        this.requestService = requestService;
        this.storage = storage;
        this.signer = signer;
        this.repo = repo;
        this.access = access;
        this.plan = plan;
        this.contracts = contracts;
        this.inbox = inbox;
        this.realtime = realtime;
        this.notifier = notifier;
    }

    // ── 대화방 ───────────────────────────────────────────

    /** 대화방 열기 (있으면 그 방). 첫 메시지가 있으면 같이 보내요 */
    @Transactional
    public ThreadSummary open(long userId, OpenThreadForm f) {
        long clientId;
        long profileId;
        Long requestId = f.requestId();
        Long serviceId = f.serviceId();
        if (requestId != null) {
            if (f.profileId() == null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "어느 프로필과 대화할지 골라 주세요");
            }
            profileId = f.profileId();
            long owner = repo.requestClient(requestId).orElseThrow(() -> new BusinessException(ErrorCode.REQUEST_NOT_FOUND));
            if (owner == userId) {
                // 의뢰인이 지원(초대)한 팀에게 먼저 문의
                if (!repo.profileInvolved(requestId, profileId)) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT, "이 의뢰에 견적을 보냈거나 의뢰를 받은 전문가에게만 문의할 수 있어요");
                }
            } else {
                // 작업자가 의뢰인에게 질문: 내 프로필이고, 그 의뢰를 볼 수 있어야 해요
                // (모집 중인 공개 의뢰이거나, 이 프로필이 지원·초대받은 의뢰). 아니면 있는지도 모르게 404
                access.requireProfileMember(profileId, userId);
                if (!repo.requestOpenToAll(requestId) && !repo.profileInvolved(requestId, profileId)) {
                    throw new BusinessException(ErrorCode.REQUEST_NOT_FOUND);
                }
            }
            clientId = owner;
            serviceId = null;
        } else if (serviceId != null) {
            profileId = repo.serviceProfile(serviceId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "서비스를 찾을 수 없어요"));
            clientId = userId;
        } else {
            if (f.profileId() == null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "어느 프로필에 문의할지 골라 주세요");
            }
            profileId = f.profileId();
            access.profile(profileId).orElseThrow(() -> new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND));
            // 비공개 프로필에는 새로 문의할 수 없어요 (이미 대화하던 방은 그대로 열려요). 있는지도 모르게 404
            if (!repo.isProfilePublic(profileId) && repo.findSame(userId, profileId, null, null).isEmpty()) {
                throw new BusinessException(ErrorCode.MARKET_PROFILE_NOT_FOUND);
            }
            clientId = userId;
        }
        if (access.isProfileMember(profileId, clientId)) {
            throw new BusinessException(ErrorCode.THREAD_SELF);
        }
        long threadId = threadFor(clientId, profileId, requestId, serviceId);
        if (f.body() != null && !f.body().isBlank()) {
            send(threadId, userId, f.body());
        }
        return repo.summary(threadId, userId).orElseThrow();
    }

    /** 이 조합의 방을 찾거나 새로 만들어요 (스튜디오 의뢰함에서도 써요) */
    public long threadFor(long clientId, long profileId, Long requestId, Long serviceId) {
        return repo.findSame(clientId, profileId, requestId, serviceId)
                .map(ThreadRow::id)
                .orElseGet(() -> repo.insertThread(clientId, profileId, requestId, serviceId));
    }

    @Transactional(readOnly = true)
    public List<ThreadSummary> list(long userId) {
        return repo.listMine(userId);
    }

    /** 대화방 목록 한 묶음 (page 는 0부터, size 최대 100) */
    @Transactional(readOnly = true)
    public List<ThreadSummary> list(long userId, int page, int size) {
        int s = Math.clamp(size, 1, 100);
        int p = Math.clamp(page, 0, 10_000);
        return repo.listMine(userId, s, p * s);
    }

    @Transactional(readOnly = true)
    public int unreadTotal(long userId) {
        return repo.unreadTotal(userId);
    }

    @Transactional(readOnly = true)
    public ThreadDetail detail(long threadId, long userId) {
        participant(threadId, userId);
        return new ThreadDetail(repo.summary(threadId, userId).orElseThrow(), repo.quotesOf(threadId));
    }

    @Transactional(readOnly = true)
    public List<MessageView> messages(long threadId, long userId, Long before, int size) {
        participant(threadId, userId);
        return repo.messages(threadId, before, Math.clamp(size, 1, 100)).stream().map(m -> forViewer(m, userId)).toList();
    }

    /** 사진·영상 주소를 이 사람 것으로 (오래 열리고, 열 때 아직 참여자인지 다시 봐요) */
    private MessageView forViewer(MessageView m, long userId) {
        if (m.file() == null) {
            return m;
        }
        var f = m.file();
        var file = new MessageDtos.Attachment(f.kind(), f.name(), f.mime(), f.size(),
                "/api/market/message-files/" + m.id() + "?token=" + signer.sign(m.id(), userId));
        return new MessageView(m.id(), m.threadId(), m.senderId(), m.senderName(), m.fromClient(), m.body(),
                m.createdAt(), m.readAt(), file);
    }

    // ── 메시지 ───────────────────────────────────────────

    @Transactional
    public MessageView send(long threadId, long userId, String body) {
        ThreadRow t = participant(threadId, userId);
        String text = body == null ? "" : body.strip();
        if (text.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메시지를 입력해 주세요");
        }
        if (text.length() > 5000) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메시지는 5000자까지예요");
        }
        long id = repo.insertMessage(threadId, userId, text);
        repo.touch(threadId);
        MessageView m = repo.message(id);
        broadcast(t, new MarketEvent("MESSAGE", threadId, m));
        return m;
    }

    /**
     * 사진·영상 보내기 (메시지 하나에 파일 하나). 글(body)은 같이 보내도 되고 비워도 돼요.
     * 종류는 파일 이름이 아니라 앞부분(매직 넘버)으로 확인해요. 사진 10MB, 영상 50MB 까지.
     */
    @Transactional
    public MessageView sendFile(long threadId, long userId, MultipartFile file, String body) {
        ThreadRow t = participant(threadId, userId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "보낼 사진이나 영상을 골라 주세요");
        }
        String text = body == null ? "" : body.strip();
        if (text.length() > 5000) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메시지는 5000자까지예요");
        }
        String mime;
        try (InputStream in = file.getInputStream()) {
            mime = sniff(in.readNBytes(16));
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "파일을 읽지 못했어요. 다시 시도해 주세요");
        }
        if (mime == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "사진(PNG·JPG·GIF·WEBP)이나 영상(MP4·WEBM·MOV)만 보낼 수 있어요");
        }
        boolean video = mime.startsWith("video/");
        if (file.getSize() > (video ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, video ? "영상은 50MB 까지 보낼 수 있어요" : "사진은 10MB 까지 보낼 수 있어요");
        }
        String name = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? (video ? "영상" : "사진") : file.getOriginalFilename().strip();
        if (name.length() > 255) {
            name = name.substring(name.length() - 255);
        }
        StorageService.StoredObject saved;
        try (InputStream in = file.getInputStream()) {
            saved = storage.save(in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "파일을 저장하지 못했어요. 다시 시도해 주세요");
        }
        long id = repo.insertFileMessage(threadId, userId, text, saved.key(), name, mime, saved.sizeBytes(),
                video ? "VIDEO" : "IMAGE");
        repo.touch(threadId);
        MessageView m = repo.message(id);
        broadcast(t, new MarketEvent("MESSAGE", threadId, m)); // 방송은 다 같이 받으니까 10분짜리 주소
        return forViewer(m, userId);
    }

    /**
     * 서명한 주소로 사진·영상 열기 (로그인 헤더 없이 &lt;img&gt;·&lt;video&gt; 가 불러요).
     * 받은 사람이 적힌 주소면 그 사람이 아직 참여자인지 다시 봐요 (나가거나 강퇴되면 못 열어요).
     */
    @Transactional(readOnly = true)
    public FileContent fileContent(long messageId, String token) {
        MessageFileSigner.Link link = signer.verify(token);
        if (link == null || link.messageId() != messageId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "링크가 지났거나 올바르지 않아요. 화면을 새로 고쳐 주세요");
        }
        FileRow f = repo.file(messageId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "파일을 찾을 수 없어요"));
        if (link.userId() != null) {
            ThreadRow t = repo.find(f.threadId()).orElse(null);
            if (t == null || (t.clientId() != link.userId() && !access.isProfileMember(t.profileId(), link.userId()))) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "이 대화방의 파일을 볼 수 없어요");
            }
        }
        return new FileContent(f.name(), f.mime(), storage.load(f.storageKey()));
    }

    public record FileContent(String name, String mime, Resource resource) {
    }

    /** 파일 앞부분으로 사진·영상 종류 확인. 모르면 null */
    static String sniff(byte[] h) {
        if (h.length >= 8 && (h[0] & 0xff) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
            return "image/png";
        }
        if (h.length >= 3 && (h[0] & 0xff) == 0xFF && (h[1] & 0xff) == 0xD8 && (h[2] & 0xff) == 0xFF) {
            return "image/jpeg";
        }
        if (h.length >= 6 && h[0] == 'G' && h[1] == 'I' && h[2] == 'F' && h[3] == '8') {
            return "image/gif";
        }
        if (h.length >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
            return "image/webp";
        }
        if (h.length >= 4 && (h[0] & 0xff) == 0x1A && (h[1] & 0xff) == 0x45 && (h[2] & 0xff) == 0xDF && (h[3] & 0xff) == 0xA3) {
            return "video/webm";
        }
        if (h.length >= 12 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p') {
            // ISO 미디어 (MP4·MOV). 상표(brand)가 "qt  " 면 MOV
            return h[8] == 'q' && h[9] == 't' ? "video/quicktime" : "video/mp4";
        }
        return null;
    }

    /** 대화방 삭제 (내 목록에서만 숨기기). 상대에게는 그대로 보이고, 새 메시지가 오면 다시 보여요 */
    @Transactional
    public void hide(long threadId, long userId) {
        ThreadRow t = participant(threadId, userId);
        repo.markRead(threadId, t.clientId() == userId);
        repo.hide(threadId, userId);
    }

    /** 상대가 보낸 메시지를 읽음으로 */
    @Transactional
    public int markRead(long threadId, long userId) {
        ThreadRow t = participant(threadId, userId);
        int n = repo.markRead(threadId, t.clientId() == userId);
        if (n > 0) {
            broadcast(t, new MarketEvent("READ", threadId, null));
        }
        return n;
    }

    // ── 맞춤 견적 ─────────────────────────────────────────

    /** 작업자가 대화방에서 견적 보내기 */
    @Transactional
    public QuoteView sendQuote(long threadId, long userId, QuoteForm f) {
        ThreadRow t = participant(threadId, userId);
        if (t.clientId() == userId || !access.isProfileMember(t.profileId(), userId)) {
            throw new BusinessException(ErrorCode.WORKER_ONLY);
        }
        if (t.contractId() != null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "외주 진행 중인 대화방에서는 견적을 보낼 수 없어요");
        }
        if (t.requestId() != null) {
            // 마켓 의뢰는 조건을 지원서 한 곳에서 주고받아요 (의뢰인이 지원 비교에서 나란히 보고 골라요)
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "이 의뢰의 견적은 의뢰 화면에서 보내요. 이미 보냈다면 '견적 고치기'를 눌러 주세요");
        }
        // 답을 기다리는 견적이 있으면 새 견적은 막아요 (두 번 누르거나 여러 곳에서 보내도 한 번만)
        repo.lockThread(threadId);
        if (repo.hasPendingQuote(threadId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "이미 보낸 견적이 의뢰인의 답을 기다리고 있어요. 수락·거절되거나 기간이 지나면 다시 보낼 수 있어요");
        }
        long quoteId = insertQuote(threadId, t.profileId(), t.clientId(), t.serviceId(), userId, f);
        if (t.requestId() != null) {
            inbox.markQuotedForRequest(t.profileId(), t.requestId(), quoteId);
        }
        send(threadId, userId, "📄 견적을 보냈어요: " + f.title().strip() + " · " + won(f.price()) + " · " + f.days() + "일");
        notifier.toUsers(NotificationType.MARKET_QUOTE, List.of(t.clientId()), "새 견적이 왔어요: " + f.title().strip(), won(f.price()),
                "/messages?thread=" + threadId, userId);
        broadcast(t, new MarketEvent("QUOTE", threadId, null));
        return repo.quoteView(quoteId).orElseThrow();
    }

    /** 견적 저장 (외부 의뢰처럼 대화방·의뢰인이 없을 수도 있어요) */
    public long insertQuote(Long threadId, long profileId, Long clientId, Long serviceId, long userId, QuoteForm f) {
        List<Step> steps = plan.normalize(f.milestones());
        int valid = f.validDays() == null ? DEFAULT_QUOTE_DAYS : f.validDays();
        String message = f.message() == null || f.message().isBlank() ? null : f.message().strip();
        return repo.insertQuote(threadId, profileId, clientId, serviceId, f.title().strip(), f.price(), f.days(),
                f.revisions(), plan.toJson(steps), message, OffsetDateTime.now().plusDays(valid), userId);
    }

    /** 의뢰인이 견적 수락 → 계약(계약금 대기) 만들기 */
    @Transactional
    public ContractStarted acceptQuote(long quoteId, long userId) {
        QuoteRow q = clientQuote(quoteId, userId, true);
        // 마켓 의뢰 대화방의 견적(예전에 보낸 것)은 지원 선정과 똑같이: 의뢰 마감, 다른 지원 거절·알림까지
        Long requestId = q.threadId() == null ? null : repo.find(q.threadId()).map(ThreadRow::requestId).orElse(null);
        ContractStarted started = requestId != null
                ? requestService.awardFromQuote(requestId, userId, q.profileId(), q.createdBy(), q.id(), q.price(),
                        q.days(), q.revisions(), q.milestonesJson())
                : contracts.start(new ContractDraft(
                        Source.QUOTE, userId, q.profileId(), q.title(), q.price(), q.revisions(),
                        plan.toDrafts(plan.fromJson(q.milestonesJson()), LocalDate.now()),
                        null, null, null, q.id(), List.of()));
        repo.setQuoteStatus(quoteId, QuoteStatus.ACCEPTED.name());
        inbox.markByQuote(quoteId, "ACCEPTED");
        if (q.threadId() != null) {
            send(q.threadId(), userId, "✅ 견적을 수락했어요: " + q.title() + " · 결제하면 외주가 시작돼요");
            quoteChanged(q.threadId());
        }
        if (requestId == null) { // 의뢰 쪽은 '작업자로 결정됐어요' 알림이 이미 갔어요
            notifier.toProfile(NotificationType.MARKET, q.profileId(), "견적이 수락됐어요: " + q.title(), "의뢰인이 결제하면 외주가 시작돼요. 외주 화면에서 진행을 볼 수 있어요",
                    "/contracts/" + started.contractId(), userId);
        }
        return started;
    }

    @Transactional
    public QuoteView declineQuote(long quoteId, long userId) {
        QuoteRow q = clientQuote(quoteId, userId, true);
        repo.setQuoteStatus(quoteId, QuoteStatus.DECLINED.name());
        // 의뢰함 항목은 거절로 닫지 않아요: 작업자가 조건을 바꿔 다시 견적을 보낼 수 있게 (의뢰함에는 '견적 거절됨' 으로 보여요)
        if (q.threadId() != null) {
            send(q.threadId(), userId, "견적을 거절했어요: " + q.title());
            quoteChanged(q.threadId());
        }
        return repo.quoteView(quoteId).orElseThrow();
    }

    // ── 도움 ─────────────────────────────────────────────

    /** 대화방 참여자인지 확인. 아니면 404 */
    private ThreadRow participant(long threadId, long userId) {
        ThreadRow t = repo.find(threadId).orElseThrow(() -> new BusinessException(ErrorCode.THREAD_NOT_FOUND));
        if (t.clientId() != userId && !access.isProfileMember(t.profileId(), userId)) {
            throw new BusinessException(ErrorCode.THREAD_NOT_FOUND);
        }
        return t;
    }

    /** 의뢰인 본인의, 아직 열려 있는 견적 (잠가서 두 번 수락되지 않게) */
    private QuoteRow clientQuote(long quoteId, long userId, boolean lock) {
        QuoteRow q = (lock ? repo.findQuoteForUpdate(quoteId) : repo.findQuote(quoteId))
                .orElseThrow(() -> new BusinessException(ErrorCode.QUOTE_NOT_FOUND));
        if (q.clientId() == null || q.clientId() != userId) {
            if (access.isProfileMember(q.profileId(), userId)) {
                throw new BusinessException(ErrorCode.CLIENT_ONLY);
            }
            throw new BusinessException(ErrorCode.QUOTE_NOT_FOUND);
        }
        if (QuoteStatus.SENT.name().equals(q.status()) && q.expiresAt() != null
                && q.expiresAt().isBefore(OffsetDateTime.now())) {
            // 여기서 EXPIRED 로 저장해도 예외 때문에 되돌려져요. 화면에는 기한으로 EXPIRED 를 보여 줘요 (MessageRepository)
            throw new BusinessException(ErrorCode.QUOTE_NOT_OPEN, "유효 기간이 지난 견적이에요. 전문가에게 다시 요청해 주세요");
        }
        if (!QuoteStatus.SENT.name().equals(q.status())) {
            throw new BusinessException(ErrorCode.QUOTE_NOT_OPEN);
        }
        return q;
    }

    /** 견적이 바뀌었다고 대화방 참여자에게 (화면이 견적 목록을 다시 불러요) */
    private void quoteChanged(long threadId) {
        repo.find(threadId).ifPresent(t -> broadcast(t, new MarketEvent("QUOTE", threadId, null)));
    }

    private void broadcast(ThreadRow t, MarketEvent event) {
        Set<Long> to = new LinkedHashSet<>();
        to.add(t.clientId());
        to.addAll(access.profileUserIds(t.profileId()));
        for (Long uid : to) {
            realtime.toUser(uid, USER_QUEUE, event);
        }
    }

    private static String won(int amount) {
        return String.format("%,d원", amount);
    }
}
