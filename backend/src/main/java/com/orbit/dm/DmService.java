package com.orbit.dm;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.AfterCommit;
import com.orbit.common.ClientKey;
import com.orbit.common.ImageSniff;
import com.orbit.common.SlidingWindow;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.dm.DmDtos.Attachment;
import com.orbit.dm.DmDtos.Conversation;
import com.orbit.dm.DmDtos.HiddenEvent;
import com.orbit.dm.DmDtos.MessageEvent;
import com.orbit.dm.DmDtos.MessageView;
import com.orbit.dm.DmDtos.Peer;
import com.orbit.dm.DmDtos.ReadEvent;
import com.orbit.dm.DmDtos.ThreadView;
import com.orbit.dm.DmDtos.Unread;
import com.orbit.dm.DmRepository.FileRow;
import com.orbit.dm.DmRepository.ListRow;
import com.orbit.dm.DmRepository.MessageRow;
import com.orbit.dm.DmRepository.ThreadRow;
import com.orbit.notification.NotificationSettingsRepository;
import com.orbit.notification.NotificationType;
import com.orbit.presence.PresenceService;
import com.orbit.push.PushService;

/**
 * 1:1 대화. 대화는 프로젝트(팀)마다 두 사람에 하나이고, 당사자 둘만 봐요. 내용은 AI 로 보내지 않아요.
 * 같은 두 사람이라도 프로젝트가 다르면 대화 기록이 섞이지 않아요 (V92).
 *
 * <p>화면은 방 번호를 몰라요. 항상 (프로젝트, 상대 회원 id) 로 부르고 (프로젝트, 나, 상대)로 방을 찾아서,
 * 남의 방을 가리킬 방법이 없어요. 나는 그 프로젝트 팀원이어야 하고, 상대도 팀원이어야 보낼 수 있어요.
 * 상대가 나가면 그 프로젝트의 지난 대화를 보는 것만 돼요.
 *
 * <p>실시간은 {@code /user/queue/dm} 으로 가요. 이벤트 type: MESSAGE / READ / HIDDEN.
 */
@Service
public class DmService {

    public static final String USER_QUEUE = "/queue/dm";
    static final int MAX_TEXT = 2000;
    static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    static final long MAX_FILE_BYTES = 50L * 1024 * 1024;
    static final int MAX_NAME = 255;
    static final int SENDS_PER_MINUTE = 60;

    private final DmRepository repo;
    private final DmFileSigner signer;
    private final StorageService storage;
    private final RealtimeRelay realtime;
    private final PresenceService presence;
    private final NotificationSettingsRepository settings;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final SlidingWindow sends = new SlidingWindow(Duration.ofMinutes(1));

    @Autowired(required = false)
    private PushService push;

    public DmService(DmRepository repo, DmFileSigner signer, StorageService storage, RealtimeRelay realtime,
                     PresenceService presence, NotificationSettingsRepository settings, Clock clock,
                     TransactionTemplate tx) {
        this.repo = repo;
        this.signer = signer;
        this.storage = storage;
        this.realtime = realtime;
        this.presence = presence;
        this.settings = settings;
        this.clock = clock;
        this.tx = tx;
    }

    // ── 보기 ─────────────────────────────────────────────

    /**
     * 대화 버튼의 숫자: 이 프로젝트의 안 읽은 수와 다른 프로젝트들의 안 읽은 수.
     * 표가 없어도 오류가 아니라 ready=false 로 답해요
     */
    public Unread unread(long me, Long teamId) {
        if (!repo.ready()) {
            return new Unread(false, 0, List.of());
        }
        List<DmRepository.TeamUnread> all = repo.unreadByTeam(me);
        int here = all.stream().filter(u -> teamId != null && u.teamId() == teamId)
                .mapToInt(DmRepository.TeamUnread::count).sum();
        return new Unread(true, here, all.stream().filter(u -> teamId == null || u.teamId() != teamId).toList());
    }

    public List<ThreadView> threads(long me, long teamId) {
        requireReady();
        requireMember(teamId, me);
        return repo.list(me, teamId).stream()
                .map(r -> new ThreadView(r.peer(), r.teammate() ? presence.statusOf(r.peer().id()) : null,
                        lastText(r), r.lastAt(), r.lastSenderId() == me, r.unread(), r.teammate()))
                .toList();
    }

    /** 이 프로젝트에서 대화할 수 있는 사람 */
    public List<Peer> people(long me, long teamId) {
        requireReady();
        requireMember(teamId, me);
        return repo.members(teamId, me);
    }

    public Conversation conversation(long me, long teamId, long peerId) {
        requireReady();
        Access a = requireView(me, teamId, peerId);
        Peer peer = repo.peer(peerId);
        String status = a.teammate() ? presence.statusOf(peerId) : null;
        return a.thread()
                .map(t -> new Conversation(peer, status, a.teammate(), repo.lastReadId(t.id(), peerId),
                        repo.unreadOf(t.id(), me)))
                .orElseGet(() -> new Conversation(peer, status, a.teammate(), 0, 0));
    }

    /** 오래된 것 → 새것. before(메시지 id)로 더 앞의 것 */
    public List<MessageView> messages(long me, long teamId, long peerId, Long before, int size) {
        requireReady();
        return requireView(me, teamId, peerId).thread()
                .map(t -> repo.messages(t.id(), before, Math.clamp(size, 1, 100)).stream().map(m -> view(m, me)).toList())
                .orElseGet(List::of);
    }

    // ── 보내기 ───────────────────────────────────────────

    @Transactional
    public MessageView send(long me, long teamId, long peerId, String body, String clientKey) {
        requireReady();
        String key = ClientKey.clean(clientKey);
        // NUL 문자는 PostgreSQL 이 저장하지 못해서 먼저 빼요
        String text = body == null ? "" : body.replace("\0", "").strip();
        if (text.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메시지를 입력해 주세요");
        }
        if (text.length() > MAX_TEXT) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "메시지는 " + MAX_TEXT + "자까지예요");
        }
        requireSend(me, teamId, peerId);
        countSend(me);
        long threadId = repo.openAndLockThread(teamId, me, peerId);
        Optional<MessageRow> sent = repo.sent(threadId, me, key);
        if (sent.isPresent()) {
            return view(sent.get(), me); // 저장은 됐는데 답만 못 받아 다시 보낸 거예요
        }
        MessageRow m = repo.insertMessage(threadId, me, text);
        repo.setClientKey(m.id(), key);
        return deliver(teamId, threadId, me, peerId, m);
    }

    /**
     * 사진·파일 보내기 (메시지 하나에 파일 하나).
     * 내용을 먼저 저장소에 쓰고 DB 기록은 그다음에 짧은 트랜잭션으로 해요. 올리는 동안 방을 잠그지 않아요.
     * (DB 가 실패하면 저장한 내용을 지워요)
     */
    public MessageView sendFile(long me, long teamId, long peerId, MultipartFile part, String clientKey) {
        requireReady();
        String key = ClientKey.clean(clientKey);
        requireSend(me, teamId, peerId);
        if (part == null || part.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "빈 파일은 보낼 수 없어요");
        }
        if (part.getSize() > MAX_FILE_BYTES) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "파일은 50MB 까지 보낼 수 있어요");
        }
        String name = cleanFileName(part.getOriginalFilename());
        // 사진인지는 이름이 아니라 앞부분(매직 넘버)으로 봐요. 10MB 를 넘는 사진은 파일로 보내요
        String image = part.getSize() <= MAX_IMAGE_BYTES ? ImageSniff.detect(head(part)) : null;
        String kind = image == null ? "FILE" : "IMAGE";
        String mime = image == null ? "application/octet-stream" : ImageSniff.mime(image);
        countSend(me);

        StoredObject stored;
        try (InputStream in = part.getInputStream()) {
            stored = storage.save(in);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "파일을 저장하지 못했어요. 다시 시도해 주세요");
        }
        try {
            return tx.execute(status -> {
                requireSend(me, teamId, peerId); // 올리는 동안 팀을 나갔을 수 있어요
                long threadId = repo.openAndLockThread(teamId, me, peerId);
                Optional<MessageRow> sent = repo.sent(threadId, me, key);
                if (sent.isPresent()) {
                    AfterCommit.run(() -> storage.deleteQuietly(stored.key())); // 이미 보낸 파일이라 이번 내용은 안 써요
                    return view(sent.get(), me);
                }
                MessageRow m = repo.insertFileMessage(threadId, me, stored.key(), name, mime, stored.sizeBytes(), kind);
                repo.setClientKey(m.id(), key);
                return deliver(teamId, threadId, me, peerId, m);
            });
        } catch (RuntimeException e) {
            storage.deleteQuietly(stored.key());
            throw e;
        }
    }

    /** 방 갱신 + 두 사람에게 각각 알리기. 트랜잭션 안에서 불러요 */
    private MessageView deliver(long teamId, long threadId, long me, long peerId, MessageRow m) {
        repo.markSent(threadId, me, m.id());
        MessageView mine = view(m, me);
        // 보낸 사람에게는 quiet 을 항상 false 로 (상대의 방해 금지 여부가 새지 않게)
        realtime.toUser(me, USER_QUEUE, new MessageEvent("MESSAGE", teamId, repo.peer(peerId), mine, false));
        boolean silent = quiet(peerId);
        realtime.toUser(peerId, USER_QUEUE,
                new MessageEvent("MESSAGE", teamId, repo.peer(me), view(m, peerId), silent));
        if (!silent && push != null) {
            AfterCommit.run(() -> push.direct(peerId, teamId, me, threadId, m.id()));
        }
        return mine;
    }

    /** 받는 사람이 지금 방해 금지인지. "멘션은 허용"이면 1:1 도 조용하지 않아요 */
    private boolean quiet(long userId) {
        return settings.findQuietHours(userId)
                .map(q -> q.silences(NotificationType.MENTION, ZonedDateTime.now(clock)))
                .orElse(false);
    }

    private void countSend(long me) {
        if (!sends.tryAcquire(Long.toString(me), SENDS_PER_MINUTE)) {
            throw new BusinessException(ErrorCode.DM_TOO_MANY);
        }
    }

    // ── 읽음·숨기기 ───────────────────────────────────────

    @Transactional
    public void read(long me, long teamId, long peerId, Long messageId) {
        requireReady();
        Access a = requireView(me, teamId, peerId);
        if (messageId == null || messageId <= 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "어디까지 읽었는지 알려 주세요");
        }
        a.thread().flatMap(t -> repo.advanceRead(t.id(), me, messageId))
                .ifPresent(readId -> sendRead(teamId, me, peerId, readId));
    }

    /** 내 목록에서만 숨기기 (읽음 처리도 해요). 새 메시지가 오면 다시 보여요 */
    @Transactional
    public void hide(long me, long teamId, long peerId) {
        requireReady();
        requireView(me, teamId, peerId);
        repo.lockThread(teamId, me, peerId).ifPresent(t -> {
            long before = repo.hide(t.id(), me, t.lastMessageId());
            if (before < t.lastMessageId()) {
                sendRead(teamId, me, peerId, t.lastMessageId());
            }
            realtime.toUser(me, USER_QUEUE, new HiddenEvent("HIDDEN", teamId, peerId));
        });
    }

    /** 두 사람에게. peerId 는 받는 사람 기준의 상대예요 */
    private void sendRead(long teamId, long reader, long other, long messageId) {
        realtime.toUser(reader, USER_QUEUE, new ReadEvent("READ", teamId, other, reader, messageId));
        realtime.toUser(other, USER_QUEUE, new ReadEvent("READ", teamId, reader, reader, messageId));
    }

    // ── 파일 열기 ─────────────────────────────────────────

    public record FileContent(String name, String mime, boolean image, Resource resource) {
    }

    /** 서명한 주소로 열기 (로그인 헤더 없이). DB 를 보기 전에 서명과 메시지 번호부터 맞춰요 */
    public FileContent fileContent(long messageId, String token) {
        DmFileSigner.Link link = signer.verify(token);
        if (link == null || link.messageId() != messageId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "링크가 지났거나 올바르지 않아요. 화면을 새로 고쳐 주세요");
        }
        requireReady();
        FileRow f = repo.file(messageId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "파일을 찾을 수 없어요"));
        if (link.userId() != f.userLowId() && link.userId() != f.userHighId()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "이 대화의 파일을 볼 수 없어요");
        }
        // 주소는 6시간 동안 살아 있어서, 그사이 팀에서 나간 사람은 여기서 막아요 (대화 목록과 같은 기준)
        if (f.teamId() == null || !repo.isMember(f.teamId(), link.userId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "이 대화의 파일을 볼 수 없어요");
        }
        return new FileContent(f.name(), f.mime(), "IMAGE".equals(f.kind()), storage.load(f.storageKey()));
    }

    // ── 권한 ─────────────────────────────────────────────

    /** thread: 메시지가 있는 방 */
    private record Access(boolean teammate, Optional<ThreadRow> thread) {
    }

    private void requireReady() {
        if (!repo.ready()) {
            throw new BusinessException(ErrorCode.DM_NOT_READY);
        }
    }

    /** 나는 이 프로젝트 팀원이어야 해요 (보관된 팀도 팀원이면 돼요) */
    private void requireMember(long teamId, long me) {
        if (!repo.isMember(teamId, me)) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
    }

    /**
     * 이 프로젝트에서 볼 수 있는 상대인지. 상대가 팀원도 아니고 이 프로젝트의 지난 대화도 없으면
     * 없는 회원과 똑같이 404 로 답해요 (회원이 있는지 알 수 없게).
     */
    private Access requireView(long me, long teamId, long peerId) {
        if (me == peerId) {
            throw new BusinessException(ErrorCode.DM_SELF);
        }
        requireMember(teamId, me);
        boolean teammate = repo.isMember(teamId, peerId);
        Optional<ThreadRow> thread = repo.findThread(teamId, me, peerId);
        if (!teammate && thread.isEmpty()) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return new Access(teammate, thread);
    }

    private void requireSend(long me, long teamId, long peerId) {
        if (!requireView(me, teamId, peerId).teammate()) {
            throw new BusinessException(ErrorCode.DM_NOT_TEAMMATE);
        }
    }

    // ── 도움 ─────────────────────────────────────────────

    /** 파일 주소는 보는 사람 id 로 서명해요 */
    private MessageView view(MessageRow m, long viewer) {
        Attachment file = m.fileKind() == null ? null
                : new Attachment(m.fileKind(), m.fileName(), m.fileSize(),
                        "/api/dm/files/" + m.id() + "?token=" + signer.sign(m.id(), viewer));
        return new MessageView(m.id(), m.senderId(), m.body(), m.createdAt(), file);
    }

    private static String lastText(ListRow r) {
        if (!r.lastBody().isEmpty()) {
            return r.lastBody();
        }
        return "IMAGE".equals(r.lastFileKind()) ? "사진을 보냈어요" : "파일: " + r.lastFileName();
    }

    private static byte[] head(MultipartFile part) {
        try (InputStream in = part.getInputStream()) {
            return in.readNBytes(16);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "파일을 읽지 못했어요. 다시 시도해 주세요");
        }
    }

    /** 팀 클라우드(CloudService.cleanName)처럼 경로·제어문자를 빼요. 비면 "파일", 길면 확장자를 남기고 줄여요 */
    static String cleanFileName(String raw) {
        String n = raw == null ? "" : raw;
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) {
            n = n.substring(slash + 1);
        }
        n = n.replaceAll("[\\p{Cntrl}]", "").strip();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            return "파일";
        }
        if (n.length() <= MAX_NAME) {
            return n;
        }
        int dot = n.lastIndexOf('.');
        String ext = dot > 0 && n.length() - dot < MAX_NAME ? n.substring(dot) : "";
        int keep = MAX_NAME - ext.length();
        if (Character.isHighSurrogate(n.charAt(keep - 1))) {
            keep--; // 이모지 같은 글자를 반으로 자르지 않게
        }
        return n.substring(0, keep) + ext;
    }
}
