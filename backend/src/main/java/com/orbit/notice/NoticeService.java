package com.orbit.notice;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.chat.ChatJdbc;
import com.orbit.common.ApiException;
import com.orbit.common.TableCheck;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notice.NoticeDtos.NoticeEvent;
import com.orbit.notice.NoticeDtos.NoticeItem;
import com.orbit.notice.NoticeDtos.NoticeList;
import com.orbit.notice.NoticeDtos.NoticeReads;
import com.orbit.notice.NoticeDtos.NoticeRequest;
import com.orbit.notice.NoticeDtos.Reader;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;

/**
 * 팀 공지. 팀장·관리자가 쓰고 고치고 지우고, 팀원 누구나 보고 "확인했어요"를 눌러요.
 * 고정(pinned)된 최신 공지가 팀 대화·할 일 보드 위 띠에 떠요.
 * <ul>
 *   <li>새 공지: 팀원 모두에게 알림(팀). 쓴 사람은 확인한 걸로 쳐요</li>
 *   <li>바뀌면 웹소켓 /topic/teams/{teamId}/notices 로 NOTICE_CHANGED → 화면이 목록을 다시 불러요</li>
 *   <li>공용 DB 에 V35 가 아직 없으면 목록은 비어 있고(available=false), 쓰기는 안내와 함께 막아요</li>
 * </ul>
 */
@Service
public class NoticeService {

    static final String UNAVAILABLE = "서버 DB 에 공지 표가 아직 없어요. 담당자가 마이그레이션(V35)을 적용하면 쓸 수 있어요.";
    private static final int PREVIEW = 80;

    private final NoticeRepository repo;
    private final TeamLookup team;
    private final NotificationService notifications;
    private final RealtimeRelay realtime;
    private final TableCheck table;
    private final ChatJdbc chat;

    public NoticeService(NoticeRepository repo, TeamLookup team, NotificationService notifications,
                         RealtimeRelay realtime, Clock clock, ChatJdbc chat) {
        this.repo = repo;
        this.team = team;
        this.notifications = notifications;
        this.realtime = realtime;
        this.chat = chat;
        this.table = new TableCheck("team_notices", "팀 공지", repo::tableExists, clock);
    }

    @Transactional(readOnly = true)
    public NoticeList list(long teamId, long userId) {
        team.requireMember(teamId, userId);
        boolean canWrite = team.canManage(teamId, userId);
        if (!table.ready()) {
            return new NoticeList(false, canWrite, List.of());
        }
        List<NoticeRepository.Row> rows = repo.list(teamId);
        List<UserBrief> members = team.members(teamId);
        Map<Long, UserBrief> authors = team.users(teamId, rows.stream().map(NoticeRepository.Row::authorId)
                .filter(id -> id != null).distinct().toList());
        Map<Long, Integer> counts = repo.readCounts(teamId);
        Set<Long> mine = new HashSet<>(repo.readByUser(teamId, userId));
        List<NoticeItem> items = rows.stream().map(r -> new NoticeItem(r.id(), r.title(), r.body(), r.mustRead(),
                r.pinned(), r.authorId() == null ? null : authors.get(r.authorId()), r.createdAt(), r.updatedAt(),
                mine.contains(r.id()), counts.getOrDefault(r.id(), 0), members.size(), r.sourceMessageId())).toList();
        return new NoticeList(true, canWrite, items);
    }

    @Transactional
    public long create(long teamId, long userId, NoticeRequest req) {
        requireWriter(teamId, userId);
        Long source = req.sourceMessageId();
        // 지운 메시지나 내가 못 들어가는 방(지정 멤버 방)의 메시지는 못 올려요
        if (source != null && !repo.messageRoom(teamId, source)
                .filter(roomId -> chat.canEnterRoom(roomId, userId)).isPresent()) {
            throw ApiException.badRequest("이 팀 채팅방의 메시지만 공지로 올릴 수 있어요.");
        }
        String title = req.title().strip();
        long id = repo.insert(teamId, userId, title, body(req), req.mustRead(), req.pinned() == null || req.pinned(), source);
        repo.markRead(id, userId);

        UserBrief me = team.user(teamId, userId);
        String text = body(req);
        notifications.send(
                Notice.of(NotificationType.TEAM, teamId, (req.mustRead() ? "[필독] " : "") + me.name() + "님이 공지를 올렸어요: " + title)
                        .push("공지를 올렸어요")
                        .body(text.length() > PREVIEW ? text.substring(0, PREVIEW) + "…" : text)
                        .link("/teams/" + teamId + "/chat?notice=" + id)
                        .from(userId),
                team.members(teamId).stream().map(UserBrief::id).toList());
        changed(teamId, id);
        return id;
    }

    @Transactional
    public void update(long teamId, long noticeId, long userId, NoticeRequest req) {
        requireWriter(teamId, userId);
        NoticeRepository.Row before = repo.findForUpdate(teamId, noticeId).orElseThrow(() -> ApiException.notFound("공지"));
        if (req.baseUpdatedAt() != null && !req.baseUpdatedAt().isEqual(before.updatedAt())) {
            throw new ApiException(HttpStatus.CONFLICT, "NOTICE_CHANGED", "그사이 다른 사람이 이 공지를 고쳤어요");
        }
        if (repo.update(teamId, noticeId, req.title().strip(), body(req), req.mustRead(), req.pinned()) == 0) {
            throw ApiException.notFound("공지"); // 그사이 지워졌어요
        }
        changed(teamId, noticeId);
    }

    /** 띠에 고정하기 · 풀기 (팀장 · 관리자만). 제목과 내용은 건드리지 않아요 */
    @Transactional
    public void pin(long teamId, long noticeId, long userId, boolean pinned) {
        requireWriter(teamId, userId);
        if (repo.pin(teamId, noticeId, pinned) == 0) {
            throw ApiException.notFound("공지");
        }
        changed(teamId, noticeId);
    }

    @Transactional
    public void delete(long teamId, long noticeId, long userId) {
        requireWriter(teamId, userId);
        if (repo.delete(teamId, noticeId) == 0) {
            throw ApiException.notFound("공지");
        }
        changed(teamId, noticeId);
    }

    /** 확인했어요 (팀원 누구나) */
    @Transactional
    public void markRead(long teamId, long noticeId, long userId) {
        team.requireMember(teamId, userId);
        requireTable();
        if (!repo.hold(teamId, noticeId)) {
            throw ApiException.notFound("공지");
        }
        // 이미 확인한 걸 또 누르면 바뀐 게 없으니 팀에 알리지 않아요
        if (repo.markRead(noticeId, userId) > 0) {
            changed(teamId, noticeId);
        }
    }

    /** 확인 현황 (팀장·관리자만) */
    @Transactional(readOnly = true)
    public NoticeReads reads(long teamId, long noticeId, long userId) {
        team.requireMember(teamId, userId);
        if (!team.canManage(teamId, userId)) {
            throw ApiException.forbidden("확인 현황은 팀장·관리자만 볼 수 있어요.");
        }
        requireTable();
        repo.find(teamId, noticeId).orElseThrow(() -> ApiException.notFound("공지"));
        var readAt = repo.readers(noticeId);
        List<Reader> read = new ArrayList<>();
        List<UserBrief> unread = new ArrayList<>();
        for (UserBrief u : team.members(teamId)) {
            if (readAt.containsKey(u.id())) {
                read.add(new Reader(u, readAt.get(u.id())));
            } else {
                unread.add(u);
            }
        }
        read.sort((a, b) -> a.readAt().compareTo(b.readAt()));
        return new NoticeReads(read, unread);
    }

    private void requireWriter(long teamId, long userId) {
        team.requireMember(teamId, userId);
        if (!team.canManage(teamId, userId)) {
            throw ApiException.forbidden("공지는 팀장·관리자만 쓰고 고칠 수 있어요.");
        }
        requireTable();
    }

    private void requireTable() {
        if (!table.ready()) {
            throw ApiException.conflict(UNAVAILABLE);
        }
    }

    private static String body(NoticeRequest req) {
        return req.body() == null ? "" : req.body().strip();
    }

    private void changed(long teamId, long noticeId) {
        realtime.toTopic(NoticeTopicAccess.topic(teamId), new NoticeEvent("NOTICE_CHANGED", teamId, noticeId));
    }
}
