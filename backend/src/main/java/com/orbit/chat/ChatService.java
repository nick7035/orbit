package com.orbit.chat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.chat.dto.ChatDtos.AbandonedRoom;
import com.orbit.chat.dto.ChatDtos.ChatEvent;
import com.orbit.chat.dto.ChatDtos.MessageDto;
import com.orbit.chat.dto.ChatDtos.ReplyBrief;
import com.orbit.chat.dto.ChatDtos.ReadEvent;
import com.orbit.chat.dto.ChatDtos.RoomDto;
import com.orbit.chat.dto.ChatDtos.RoomRead;
import com.orbit.chat.dto.ChatDtos.SharedFile;
import com.orbit.chat.dto.ChatDtos.SharedItems;
import com.orbit.chat.dto.ChatDtos.SharedLink;
import com.orbit.chat.dto.ChatDtos.UpdateRoomMembersRequest;
import com.orbit.chat.dto.FileBrief;
import com.orbit.chat.link.ChatLinks;
import com.orbit.common.ActivityRecorder;
import com.orbit.common.ApiException;
import com.orbit.common.ClientKey;
import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.team.TeamMemberRemoved;
import com.orbit.vote.VoteQuery;
import com.orbit.vote.dto.VoteDto;

@Service
public class ChatService {

    public static final String DEFAULT_ROOM_NAME = "팀 대화";
    private static final int MAX_PAGE = 100;
    /** 모아보기에서 종류마다 보여 주는 최근 개수 */
    private static final int MAX_SHARED = 1000;
    /** 서버끼리의 알림: 방을 지워요. 지운 뒤의 방송을 받을 사람을 알려요 (SubscriptionGuard) */
    public static final String ROOM_DELETED_NOTICE = "room-deleted";
    private static final String NOT_IN_ROOM = "이 채팅방에 참여 중인 멤버만 볼 수 있어요.";

    private final ChatRoomRepository rooms;
    private final ChatMessageRepository messages;
    private final ChatJdbc chatJdbc;
    private final TeamLookup teamAccess;
    private final VoteQuery voteQuery;
    private final ActivityRecorder activity;
    private final RealtimeRelay realtime;
    private final NotificationService notifications;
    private final ApplicationEventPublisher events;

    public ChatService(ChatRoomRepository rooms, ChatMessageRepository messages, ChatJdbc chatJdbc,
                       TeamLookup teamAccess, VoteQuery voteQuery, ActivityRecorder activity,
                       RealtimeRelay realtime, NotificationService notifications, ApplicationEventPublisher events) {
        this.rooms = rooms;
        this.messages = messages;
        this.chatJdbc = chatJdbc;
        this.teamAccess = teamAccess;
        this.voteQuery = voteQuery;
        this.activity = activity;
        this.realtime = realtime;
        this.notifications = notifications;
        this.events = events;
    }

    // ------------------------------------------------------------------ 채팅방

    /** 팀의 기본 채팅방. 없으면 만들어요. (팀 생성 담당: 팀을 만들 때 이걸 불러 주면 돼요) */
    @Transactional
    public ChatRoom ensureDefaultRoom(long teamId) {
        return rooms.findFirstByTeamIdAndTypeOrderByIdAsc(teamId, "TEAM").orElseGet(() -> {
            // 둘이 동시에 처음 들어와도 하나만 만들게, 팀을 잠그고 다시 찾아요
            chatJdbc.lockTeam(teamId);
            return rooms.findFirstByTeamIdAndTypeOrderByIdAsc(teamId, "TEAM")
                    .orElseGet(() -> rooms.save(new ChatRoom(teamId, "TEAM", DEFAULT_ROOM_NAME)));
        });
    }

    @Transactional
    public List<RoomDto> rooms(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        ChatRoom defaultRoom = ensureDefaultRoom(teamId);
        // 회의실의 "회의 중 채팅"(type=MEETING)은 회의실 화면에서만 보여요
        List<ChatRoom> all = rooms.findByTeamIdOrderByIdAsc(teamId).stream()
                .filter(r -> !"MEETING".equals(r.getType())).toList();
        List<Long> allIds = all.stream().map(ChatRoom::getId).toList();
        Map<Long, ChatJdbc.RoomMeta> meta = chatJdbc.roomMeta(allIds);
        Set<Long> myPrivateRooms = chatJdbc.privateRoomIdsOfUser(teamId, userId);
        List<ChatRoom> list = all.stream()
                .filter(r -> !isPrivate(meta, r.getId()) || myPrivateRooms.contains(r.getId()))
                .toList();

        List<Long> visibleIds = list.stream().map(ChatRoom::getId).toList();
        List<Long> privateIds = list.stream().filter(r -> isPrivate(meta, r.getId())).map(ChatRoom::getId).toList();
        Map<Long, ChatJdbc.RoomStat> stats = chatJdbc.roomStats(userId, visibleIds);
        Map<Long, Set<Long>> privateMembers = chatJdbc.activePrivateMembersByRoom(teamId, privateIds);
        int teamMemberCount = teamAccess.members(teamId).size();
        boolean manager = teamAccess.canManage(teamId, userId);
        Long defaultRoomId = defaultRoom.getId();

        return list.stream().map(r -> {
            ChatJdbc.RoomStat s = stats.getOrDefault(r.getId(), new ChatJdbc.RoomStat(0, 0, null));
            ChatJdbc.RoomMeta m = meta.get(r.getId());
            boolean isPrivate = m != null && m.privateRoom();
            Set<Long> activeMembers = privateMembers.getOrDefault(r.getId(), Set.of());
            // 기본 방은 아무도 못 지워요
            boolean canDelete = !r.getId().equals(defaultRoomId) && canDeleteRoom(
                    userId, manager, isPrivate, m == null ? null : m.createdBy(), activeMembers);
            int memberCount = isPrivate ? activeMembers.size() : teamMemberCount;
            boolean canManageMembers = isPrivate && canManagePrivateMembers(
                    userId, manager, m == null ? null : m.createdBy(), activeMembers);
            // 이름 바꾸기: 팀장·관리자, 또는 방을 만든 사람
            boolean canRename = manager || (m != null && m.createdBy() != null && m.createdBy() == userId);
            return new RoomDto(r.getId(), r.getTeamId(), r.getType(), r.getName(), s.unread(), s.mentions(),
                    s.lastMessageId(), canDelete, isPrivate, memberCount, canManageMembers, canRename);
        }).toList();
    }

    @Transactional
    public RoomDto createRoom(long teamId, long userId, String name) {
        return createRoom(teamId, userId, name, false, null);
    }

    /**
     * 새 팀 채팅방 만들기.
     * privateRoom 이 true 면 고른 팀원만 참여하는 방을 만들어요 (만든 사람은 자동으로 들어가요).
     */
    @Transactional
    public RoomDto createRoom(long teamId, long userId, String name, Boolean privateRoom, List<Long> memberUserIds) {
        teamAccess.requireMember(teamId, userId);
        // 기본 방("팀 대화")이 먼저 있어야 새로 만든 지정 멤버 방이 기본 방으로 오인되지 않아요
        ensureDefaultRoom(teamId);
        boolean isPrivate = Boolean.TRUE.equals(privateRoom);
        List<UserBrief> teamMembers = teamAccess.members(teamId);
        boolean manager = teamAccess.canManage(teamId, userId);

        if (isPrivate) {
            if (!chatJdbc.hasRoomMembersSchema()) {
                throw ApiException.conflict("서버 DB 에 채팅방 멤버 표가 아직 없어요. 담당자가 마이그레이션(V59)을 적용하면 쓸 수 있어요.");
            }
            Set<Long> picked = validateRoomMembers(teamMembers, userId, memberUserIds);
            ChatRoom r = rooms.save(new ChatRoom(teamId, "TEAM", name.trim()));
            chatJdbc.setRoomCreator(r.getId(), userId);
            chatJdbc.setRoomPrivate(r.getId(), true);
            chatJdbc.addRoomMembers(r.getId(), picked);
            realtime.toTopic(ChatTeamTopicAccess.topic(teamId), new ChatEvent("ROOM_CREATED", 0L, null, null));
            return new RoomDto(r.getId(), teamId, r.getType(), r.getName(), 0, 0, null, true,
                    true, picked.size(), true, true);
        }

        ChatRoom r = rooms.save(new ChatRoom(teamId, "TEAM", name.trim()));
        chatJdbc.setRoomCreator(r.getId(), userId);
        realtime.toTopic(ChatTeamTopicAccess.topic(teamId), new ChatEvent("ROOM_CREATED", r.getId(), null, null));
        return new RoomDto(r.getId(), teamId, r.getType(), r.getName(), 0, 0, null, true,
                false, teamMembers.size(), false, true);
    }

    /** 지정 멤버 채팅방의 참여 멤버를 바꿔요 (만든 사람·팀장·관리자만; 만든 사람이 방에 없으면 참여자 누구나) */
    @Transactional
    public List<UserBrief> updateRoomMembers(long roomId, long userId, List<Long> memberUserIds) {
        return updateRoomMembers(roomId, userId, new UpdateRoomMembersRequest(memberUserIds, null, null));
    }

    /**
     * 화면은 더할 사람과 뺄 사람만 보내요. 창을 열어 둔 사이 다른 관리자가 바꾼 것을 되돌리지 않게요.
     * 예전 화면은 전체 목록(memberUserIds)을 보내요
     */
    @Transactional
    public List<UserBrief> updateRoomMembers(long roomId, long userId, UpdateRoomMembersRequest req) {
        ChatRoom room = requireRoom(roomId, userId);
        if (!"TEAM".equals(room.getType())) {
            throw ApiException.badRequest("회의 채팅방의 멤버는 바꿀 수 없어요.");
        }
        if (!chatJdbc.hasRoomMembersSchema() || !chatJdbc.isPrivateRoom(roomId)) {
            throw ApiException.badRequest("팀원 전체 방은 멤버를 따로 지정할 수 없어요.");
        }
        chatJdbc.lockRoom(roomId);
        Set<Long> before = chatJdbc.activeRoomMemberIds(room.getTeamId(), roomId);
        if (!before.contains(userId)) {
            throw ApiException.forbidden("이 채팅방에 참여 중인 멤버만 볼 수 있어요.");
        }
        ChatJdbc.RoomMeta meta = chatJdbc.roomMeta(List.of(roomId)).get(roomId);
        boolean manager = teamAccess.canManage(room.getTeamId(), userId);
        if (!canManagePrivateMembers(userId, manager, meta == null ? null : meta.createdBy(), before)) {
            throw ApiException.forbidden("채팅방 멤버는 만든 사람이나 팀장·관리자만 바꿀 수 있어요.");
        }

        List<UserBrief> teamMembers = teamAccess.members(room.getTeamId());
        List<Long> wanted = req.memberUserIds();
        if (req.addUserIds() != null || req.removeUserIds() != null) {
            Set<Long> changed = new LinkedHashSet<>(before);
            changed.addAll(req.addUserIds() == null ? List.of() : req.addUserIds());
            changed.removeAll(req.removeUserIds() == null ? List.of() : req.removeUserIds());
            wanted = new ArrayList<>(changed);
        } else if (wanted == null) {
            throw ApiException.badRequest("참여할 팀원을 골라 주세요.");
        }
        Set<Long> next = validateRoomMembers(teamMembers, userId, wanted);
        chatJdbc.replaceRoomMembers(roomId, next);

        Set<Long> removed = new HashSet<>(before);
        removed.removeAll(next);
        for (Long removedUid : removed) {
            events.publishEvent(new ChatRoomMemberRemoved(roomId, removedUid));
        }
        broadcast(new ChatEvent("ROOM_MEMBERS_UPDATED", roomId, null, null));
        realtime.toTopic(ChatTeamTopicAccess.topic(room.getTeamId()),
                new ChatEvent("ROOM_MEMBERS_UPDATED", 0L, null, null));
        return chatJdbc.roomMembers(roomId, room.getTeamId());
    }

    /** 지정 멤버 채팅방에서 스스로 나가요 (혼자 남은 방에서는 나갈 수 없어요) */
    @Transactional
    public void leaveRoom(long roomId, long userId) {
        ChatRoom room = requireRoom(roomId, userId);
        if (!"TEAM".equals(room.getType()) || !chatJdbc.isPrivateRoom(roomId)) {
            throw ApiException.badRequest("팀원 전체 방에서는 나갈 수 없어요.");
        }
        chatJdbc.lockRoom(roomId);
        Set<Long> active = chatJdbc.activeRoomMemberIds(room.getTeamId(), roomId);
        if (!active.contains(userId)) {
            throw ApiException.forbidden("이 채팅방에 참여 중인 멤버만 볼 수 있어요.");
        }
        if (active.size() <= 1) {
            throw ApiException.badRequest("혼자 남은 방에서는 나갈 수 없어요. 더 쓰지 않으면 채팅방을 삭제해 주세요.");
        }
        chatJdbc.removeRoomMember(roomId, userId);
        events.publishEvent(new ChatRoomMemberRemoved(roomId, userId));
        broadcast(new ChatEvent("ROOM_MEMBERS_UPDATED", roomId, null, null));
        realtime.toTopic(ChatTeamTopicAccess.topic(room.getTeamId()),
                new ChatEvent("ROOM_MEMBERS_UPDATED", 0L, null, null));
    }

    /** 팀에서 빠진 사람이 이 팀의 지정 멤버 방에 남아 있지 않게 정리해요 */
    @EventListener
    public void onTeamMemberRemoved(TeamMemberRemoved e) {
        chatJdbc.removeUserFromTeamRooms(e.teamId(), e.userId());
    }

    /**
     * 채팅방 지우기 (규칙: canDeleteRoom). 기본 방 "팀 대화"와 회의 채팅방은 못 지워요.
     * 참여자가 모두 나간 지정 멤버 방은 팀장·관리자가 내용은 못 보고 지우기만 해요.
     * 방에 있던 팀원 화면에는 ROOM_DELETED 이벤트가 가서 목록에서 사라져요.
     */
    @Transactional
    public void deleteRoom(long roomId, long userId) {
        ChatRoom room = rooms.findById(roomId).orElseThrow(() -> ApiException.notFound("채팅방"));
        long teamId = room.getTeamId();
        teamAccess.requireMember(teamId, userId);
        boolean manager = teamAccess.canManage(teamId, userId);
        if (!manager && !chatJdbc.canEnterRoom(roomId, userId)) {
            throw ApiException.forbidden(NOT_IN_ROOM);
        }
        if (!"TEAM".equals(room.getType())) {
            throw ApiException.forbidden("회의 채팅방은 지울 수 없어요.");
        }
        ChatRoom defaultRoom = ensureDefaultRoom(teamId);
        if (defaultRoom.getId().equals(room.getId())) {
            throw ApiException.forbidden("기본 채팅방 '" + DEFAULT_ROOM_NAME + "'은 지울 수 없어요.");
        }
        // 잠근 뒤에 참여자를 읽어야, 그 사이 초대된 사람이 있는 방을 빈 방으로 보고 지우지 않아요
        if (!chatJdbc.lockRoom(roomId)) {
            throw ApiException.notFound("채팅방");
        }
        boolean isPrivate = chatJdbc.isPrivateRoom(roomId);
        Set<Long> members = isPrivate ? chatJdbc.activeRoomMemberIds(teamId, roomId) : Set.of();
        if (isPrivate && !members.isEmpty() && !members.contains(userId)) {
            throw ApiException.forbidden(NOT_IN_ROOM);
        }
        ChatJdbc.RoomMeta meta = chatJdbc.roomMeta(List.of(roomId)).get(roomId);
        if (!canDeleteRoom(userId, manager, isPrivate, meta == null ? null : meta.createdBy(), members)) {
            throw ApiException.forbidden(isPrivate
                    ? "채팅방은 만든 사람이나 팀장·관리자만 지울 수 있어요. 만든 사람이 나가면 남은 멤버도 지울 수 있어요."
                    : "채팅방은 만든 사람이나 팀장·관리자만 지울 수 있어요.");
        }
        // 지운 뒤에는 누가 볼 수 있었는지 알 수 없어서, 방송보다 먼저 서버들에게 알려 둬요
        realtime.toServers(ROOM_DELETED_NOTICE, isPrivate
                ? Map.of("roomId", roomId, "userIds", List.copyOf(members))
                : Map.of("roomId", roomId, "teamId", teamId));
        chatJdbc.deleteRoom(roomId);
        broadcast(new ChatEvent("ROOM_DELETED", roomId, null, null));
        realtime.toTopic(ChatTeamTopicAccess.topic(teamId),
                new ChatEvent("ROOM_DELETED", isPrivate ? 0L : roomId, null, null));
    }

    /** 참여자가 모두 나간 지정 멤버 방. 팀장·관리자만 */
    @Transactional(readOnly = true)
    public List<AbandonedRoom> abandonedRooms(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        if (!teamAccess.canManage(teamId, userId)) {
            throw ApiException.forbidden("빈 채팅방은 팀장·관리자만 정리할 수 있어요.");
        }
        return chatJdbc.abandonedRooms(teamId);
    }

    /** 채팅방 이름 바꾸기: 팀장·관리자, 또는 방을 만든 사람. 회의 채팅방은 못 바꿔요 */
    @Transactional
    public void renameRoom(long roomId, long userId, String name) {
        ChatRoom room = requireRoom(roomId, userId);
        if (!"TEAM".equals(room.getType())) {
            throw ApiException.forbidden("회의 채팅방의 이름은 바꿀 수 없어요.");
        }
        ChatJdbc.RoomMeta meta = chatJdbc.roomMeta(List.of(roomId)).get(roomId);
        boolean creator = meta != null && meta.createdBy() != null && meta.createdBy() == userId;
        if (!creator && !teamAccess.canManage(room.getTeamId(), userId)) {
            throw ApiException.forbidden("채팅방 이름은 방을 만든 사람이나 팀장·관리자만 바꿀 수 있어요.");
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            throw ApiException.badRequest("채팅방 이름을 입력해 주세요.");
        }
        room.rename(trimmed);
        rooms.save(room);
        boolean isPrivate = chatJdbc.isPrivateRoom(roomId);
        // 팀원 화면이 채팅방 목록을 다시 불러오게 해요 (지정 멤버 방은 방 id 를 숨겨요)
        realtime.toTopic(ChatTeamTopicAccess.topic(room.getTeamId()),
                new ChatEvent("ROOM_RENAMED", isPrivate ? 0L : roomId, null, null));
    }

    /** 채팅방을 찾고, 팀원이며 지정 멤버 방이면 참여자인지 확인해요 */
    public ChatRoom requireRoom(long roomId, long userId) {
        ChatRoom room = rooms.findById(roomId).orElseThrow(() -> ApiException.notFound("채팅방"));
        teamAccess.requireMember(room.getTeamId(), userId);
        if (!chatJdbc.canEnterRoom(roomId, userId)) {
            throw ApiException.forbidden(NOT_IN_ROOM);
        }
        return room;
    }

    /** 이 팀의 방 중 userId 가 들어갈 수 있는 방 id. 팀원 확인은 부르는 쪽이 해요 */
    public Set<Long> enterableRoomIds(long teamId, long userId) {
        return chatJdbc.enterableRoomIds(teamId, userId);
    }

    public List<UserBrief> mentionCandidates(long roomId, long userId) {
        ChatRoom room = requireRoom(roomId, userId);
        return roomMembers(room);
    }

    private List<UserBrief> roomMembers(ChatRoom room) {
        if (chatJdbc.isPrivateRoom(room.getId())) {
            return chatJdbc.roomMembers(room.getId(), room.getTeamId());
        }
        return teamAccess.members(room.getTeamId());
    }

    private static boolean isPrivate(Map<Long, ChatJdbc.RoomMeta> meta, long roomId) {
        ChatJdbc.RoomMeta m = meta.get(roomId);
        return m != null && m.privateRoom();
    }

    static boolean canManagePrivateMembers(long userId, boolean isTeamManager, Long createdBy, Set<Long> activeMembers) {
        if (isTeamManager) {
            return true;
        }
        if (createdBy != null && createdBy == userId) {
            return true;
        }
        return createdBy == null || !activeMembers.contains(createdBy);
    }

    /**
     * 채팅방을 지울 수 있는 사람: 팀장·관리자, 방을 만든 사람.
     * 지정 멤버 방은 만든 사람이 나가면 남은 참여자 누구나 (아무도 못 지우는 방이 남지 않게),
     * 참여자가 하나도 없으면 팀장·관리자만
     */
    static boolean canDeleteRoom(long userId, boolean isTeamManager, boolean isPrivate, Long createdBy,
                                 Set<Long> activeMembers) {
        if (isPrivate) {
            return activeMembers.isEmpty() ? isTeamManager
                    : activeMembers.contains(userId)
                            && canManagePrivateMembers(userId, isTeamManager, createdBy, activeMembers);
        }
        return isTeamManager || (createdBy != null && createdBy == userId);
    }

    private static Set<Long> validateRoomMembers(List<UserBrief> teamMembers, long actorId, List<Long> requested) {
        Set<Long> validTeamIds = teamMembers.stream().map(UserBrief::id).collect(Collectors.toSet());
        Set<Long> picked = new LinkedHashSet<>();
        picked.add(actorId);
        if (requested != null) {
            for (Long id : requested) {
                if (id == null) {
                    continue;
                }
                if (!validTeamIds.contains(id)) {
                    throw ApiException.badRequest("이 팀의 팀원만 채팅방 멤버로 지정할 수 있어요.");
                }
                picked.add(id);
            }
        }
        return picked;
    }

    // ------------------------------------------------------------------ 메시지

    @Transactional(readOnly = true)
    public List<MessageDto> messages(long roomId, long userId, Long beforeId, int size) {
        return messages(roomId, userId, beforeId, null, null, size);
    }

    /**
     * 메시지 목록 (오래된 → 최신).
     * <ul>
     *   <li>아무것도 없으면 최신 size 개, beforeId 면 그보다 오래된 size 개 (위로 스크롤)</li>
     *   <li>afterId 면 그보다 새 size 개 (검색 결과에서 건너간 뒤 아래로 스크롤)</li>
     *   <li>aroundId 면 그 메시지를 가운데에 두고 앞뒤로 (그 메시지 포함 앞 절반 + 뒤 절반)</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public List<MessageDto> messages(long roomId, long userId, Long beforeId, Long afterId, Long aroundId, int size) {
        ChatRoom room = requireRoom(roomId, userId);
        int n = Math.clamp(size, 1, MAX_PAGE);
        List<ChatMessage> list;
        if (aroundId != null) {
            int before = (n + 1) / 2;
            list = new ArrayList<>(messages.findUpTo(roomId, aroundId, PageRequest.of(0, before)));
            java.util.Collections.reverse(list);
            if (n > before) { // size 1 이면 뒤쪽은 0개라 부르지 않아요 (PageRequest 는 0을 못 받아요)
                list.addAll(messages.findAfter(roomId, aroundId, PageRequest.of(0, n - before)));
            }
        } else if (afterId != null) {
            list = messages.findAfter(roomId, afterId, PageRequest.of(0, n));
        } else {
            list = new ArrayList<>(beforeId == null
                    ? messages.findLatest(roomId, PageRequest.of(0, n))
                    : messages.findBefore(roomId, beforeId, PageRequest.of(0, n)));
            java.util.Collections.reverse(list); // 오래된 → 최신
        }
        return toDtos(room.getTeamId(), list, userId);
    }

    /** 채팅방에 올라온 파일과 링크 모아보기 (최신순) */
    @Transactional(readOnly = true)
    public SharedItems shared(long roomId, long userId) {
        ChatRoom room = requireRoom(roomId, userId);
        List<ChatJdbc.SharedRow> rows = chatJdbc.sharedFiles(roomId, MAX_SHARED);
        Map<Long, FileBrief> files = chatJdbc.fileBriefs(rows.stream().map(ChatJdbc.SharedRow::fileId).toList());
        Map<Long, UserBrief> users = senders(room.getTeamId(), rows);
        return new SharedItems(rows.stream().filter(r -> files.containsKey(r.fileId()))
                .map(r -> new SharedFile(r.messageId(), files.get(r.fileId()),
                        r.senderId() == null ? null : users.get(r.senderId()), r.createdAt()))
                .toList(), links(room.getTeamId(), List.of(roomId)));
    }

    /** 팀에서 내가 들어갈 수 있는 모든 채팅방의 링크 (최신순) */
    @Transactional(readOnly = true)
    public List<SharedLink> teamLinks(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return links(teamId, chatJdbc.enterableRoomIds(teamId, userId));
    }

    /** 메시지 안의 index 번째 링크 주소. 채팅에 실제로 올라온 링크만 읽어 오게 주소를 직접 받지 않아요 */
    @Transactional(readOnly = true)
    public String linkUrl(long messageId, int index, long userId) {
        ChatMessage m = messages.findById(messageId).filter(x -> !x.isDeleted() && "TEXT".equals(x.getType()))
                .orElseThrow(() -> ApiException.notFound("메시지"));
        requireRoom(m.getRoomId(), userId);
        List<String> urls = ChatLinks.of(m.getContent());
        if (index < 0 || index >= urls.size()) {
            throw ApiException.notFound("링크");
        }
        return urls.get(index);
    }

    private List<SharedLink> links(long teamId, Collection<Long> roomIds) {
        List<ChatJdbc.SharedRow> rows = chatJdbc.linkMessages(roomIds, MAX_SHARED);
        Map<Long, UserBrief> users = senders(teamId, rows);
        List<SharedLink> out = new ArrayList<>();
        for (ChatJdbc.SharedRow r : rows) {
            List<String> urls = ChatLinks.of(r.content());
            for (int i = 0; i < urls.size() && out.size() < MAX_SHARED; i++) {
                out.add(new SharedLink(r.messageId(), i, r.roomId(), r.roomName(), urls.get(i),
                        r.senderId() == null ? null : users.get(r.senderId()), r.createdAt()));
            }
        }
        return out;
    }

    private Map<Long, UserBrief> senders(long teamId, List<ChatJdbc.SharedRow> rows) {
        return teamAccess.users(teamId, rows.stream().map(ChatJdbc.SharedRow::senderId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
    }

    @Transactional(readOnly = true)
    public List<MessageDto> search(long roomId, long userId, String q) {
        ChatRoom room = requireRoom(roomId, userId);
        String term = q == null ? "" : q.trim();
        if (term.isEmpty()) {
            return List.of();
        }
        String pattern = "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return toDtos(room.getTeamId(), messages.search(roomId, pattern), userId);
    }

    @Transactional
    public MessageDto send(long roomId, long userId, String content, List<Long> mentionUserIds) {
        return send(roomId, userId, content, mentionUserIds, null, null);
    }

    /**
     * replyToId: 답장할 원래 메시지 (같은 방에 있고 지워지지 않은 메시지만)
     * clientKey: 화면이 만든 번호. 저장은 됐는데 답만 못 받아 다시 보냈으면, 새로 저장하지 않고 그 메시지를 줘요
     */
    @Transactional
    public MessageDto send(long roomId, long userId, String content, List<Long> mentionUserIds, Long replyToId,
                           String clientKey) {
        ChatRoom room = requireRoom(roomId, userId);
        String key = ClientKey.clean(clientKey);
        if (key != null) {
            Optional<ChatMessage> sent = chatJdbc.sentMessage(roomId, userId, key).flatMap(messages::findById);
            if (sent.isPresent()) {
                return toDtos(room.getTeamId(), List.of(sent.get()), userId).getFirst();
            }
        }
        ChatMessage reply = null;
        if (replyToId != null) {
            if (!chatJdbc.hasReplySchema()) {
                throw ApiException.badRequest("답장 기능은 DB 업데이트 뒤에 쓸 수 있어요.");
            }
            reply = messages.findById(replyToId)
                    .filter(r -> r.getRoomId() == roomId && !r.isDeleted())
                    .orElseThrow(() -> ApiException.badRequest("답장할 메시지가 없어요. 지워졌을 수 있어요."));
        }
        chatJdbc.lockMessageOrder(roomId);
        ChatMessage m = messages.saveAndFlush(new ChatMessage(roomId, userId, ChatMessage.TEXT, content.strip(), null, null));
        chatJdbc.setClientKey(m.getId(), key);
        if (reply != null) {
            chatJdbc.setReplyTo(m.getId(), reply.getId());
        }

        // 멘션: 이 방에 참여 중인 팀원만, 나 자신은 빼고 (지정 멤버 방은 참여자만 멘션할 수 있어요)
        Set<Long> memberIds = new HashSet<>();
        roomMembers(room).forEach(u -> memberIds.add(u.id()));
        Set<Long> mentioned = new LinkedHashSet<>();
        if (mentionUserIds != null) {
            for (Long id : mentionUserIds) {
                if (id != null && id != userId && memberIds.contains(id)) {
                    mentioned.add(id);
                }
            }
        }
        chatJdbc.insertMentions(m.getId(), mentioned);
        activity.record(room.getTeamId(), userId, "CHAT", "MESSAGE", m.getId());
        chatJdbc.markRead(roomId, userId, m.getId());

        MessageDto dto = toDtos(room.getTeamId(), List.of(m), userId).getFirst();
        notifyMentions(room, m, dto.sender(), mentioned);
        broadcast(new ChatEvent("MESSAGE_CREATED", roomId, dto, null));
        return dto;
    }

    @Transactional
    public MessageDto edit(long messageId, long userId, String content) {
        ChatMessage m = messages.findForUpdate(messageId).orElseThrow(() -> ApiException.notFound("메시지"));
        ChatRoom room = requireRoom(m.getRoomId(), userId);
        if (m.getSenderId() == null || m.getSenderId() != userId || !ChatMessage.TEXT.equals(m.getType())) {
            throw ApiException.forbidden("내가 보낸 글만 고칠 수 있어요.");
        }
        if (m.isDeleted()) {
            throw ApiException.badRequest("삭제된 메시지예요.");
        }
        String before = m.getContent();
        m.edit(content.strip());
        dropRemovedMentions(room, m, before);
        MessageDto dto = toDtos(room.getTeamId(), List.of(m), userId).getFirst();
        broadcast(new ChatEvent("MESSAGE_UPDATED", m.getRoomId(), dto, null));
        return dto;
    }

    /** 고치면서 "@이름" 을 지운 사람은 이제 부른 게 아니에요. 원래 글에 이름이 안 보이던 사람은 그대로 둬요 */
    private void dropRemovedMentions(ChatRoom room, ChatMessage m, String before) {
        List<Long> called = chatJdbc.mentions(List.of(m.getId())).getOrDefault(m.getId(), List.of());
        if (called.isEmpty()) {
            return;
        }
        List<Long> dropped = teamAccess.users(room.getTeamId(), called).values().stream()
                .filter(u -> before.contains("@" + u.name()) && !m.getContent().contains("@" + u.name()))
                .map(UserBrief::id).toList();
        chatJdbc.removeMentions(m.getId(), dropped);
    }

    /** 메시지 지우기 (규칙: ChatDeleteRule). 남의 글을 지우면 지운 사람을 남겨서 "관리자가 지운 메시지예요"로 보여 줘요 */
    @Transactional
    public void delete(long messageId, long userId) {
        ChatMessage m = messages.findForUpdate(messageId).orElseThrow(() -> ApiException.notFound("메시지"));
        ChatRoom room = requireRoom(m.getRoomId(), userId);
        Long sender = m.getSenderId();
        boolean mine = sender != null && sender == userId;
        if (!mine) {
            Map<Long, String> roles = chatJdbc.rolesInRoom(m.getRoomId(),
                    sender == null ? List.of(userId) : List.of(userId, sender));
            if (!ChatDeleteRule.canDelete(userId, roles.get(userId), sender, sender == null ? null : roles.get(sender))) {
                throw ApiException.forbidden(ChatDeleteRule.DENIED);
            }
        }
        if (!m.isDeleted()) {
            m.softDelete();
            if (!mine) {
                chatJdbc.setDeletedBy(m.getId(), userId);
            }
            MessageDto dto = toDtos(room.getTeamId(), List.of(m), userId).getFirst();
            broadcast(new ChatEvent("MESSAGE_DELETED", m.getRoomId(), dto, null));
        }
    }

    @Transactional
    public void markRead(long roomId, long userId, long messageId) {
        ChatRoom room = requireRoom(roomId, userId);
        long before = chatJdbc.lastRead(roomId, userId);
        if (!chatJdbc.markRead(roomId, userId, messageId)) {
            throw ApiException.notFound("메시지");
        }
        // 더 읽었을 때만 알려요 (안 읽은 사람 수는 팀 채팅방에만 있어요)
        if (messageId > before && "TEAM".equals(room.getType())) {
            realtime.toTopic("/topic/rooms/" + roomId, new ReadEvent("ROOM_READ", roomId, userId, messageId));
        }
    }

    /** 지금 이 방에 있는 사람들이 어디까지 읽었는지 */
    @Transactional(readOnly = true)
    public List<RoomRead> reads(long roomId, long userId) {
        Set<Long> members = roomMembers(requireRoom(roomId, userId)).stream().map(UserBrief::id)
                .collect(Collectors.toSet());
        return chatJdbc.reads(roomId).stream().filter(r -> members.contains(r.userId())).toList();
    }

    // ------------------------------------------------------------------ 다른 기능이 쓰는 메서드

    /**
     * 주간 리포트: 팀 기본 채팅방에 리포트 카드 메시지(type SYSTEM, ref REPORT)를 남겨요. 보낸 사람은 없어요.
     * 화면(MessageItem)은 refType 이 REPORT 면 "리포트 보기" 카드로 보여 줘요.
     * @return 만든 메시지 id
     */
    @Transactional
    public long postReportNotice(long teamId, long reportId, String text) {
        ChatRoom room = ensureDefaultRoom(teamId);
        chatJdbc.lockMessageOrder(room.getId());
        ChatMessage m = messages.save(new ChatMessage(room.getId(), null, ChatMessage.SYSTEM, text, "REPORT", reportId));
        MessageDto dto = toDtos(teamId, List.of(m), null).getFirst();
        broadcast(new ChatEvent("MESSAGE_CREATED", room.getId(), dto, null));
        return m.getId();
    }

    /**
     * 채팅방에 파일 올리기: 화면이 팀 클라우드에 올린 파일을 이 방에 파일 메시지(type FILE)로 남겨요.
     * (클라우드에 그냥 올린 파일은 채팅에 자동으로 올라가지 않아요. 채팅에서 직접 첨부한 것만)
     */
    @Transactional
    public MessageDto shareFile(long roomId, long userId, long fileId, boolean newVersion) {
        ChatRoom room = requireRoom(roomId, userId);
        String name = chatJdbc.activeFileName(room.getTeamId(), fileId);
        if (name == null) {
            throw ApiException.notFound("파일");
        }
        String text = "'" + name + "' " + (newVersion ? "새 버전을 올렸어요" : "파일을 올렸어요");
        chatJdbc.lockMessageOrder(roomId);
        ChatMessage m = messages.save(new ChatMessage(roomId, userId, ChatMessage.FILE, text, "FILE", fileId));
        activity.record(room.getTeamId(), userId, "CHAT", "MESSAGE", m.getId());
        chatJdbc.markRead(roomId, userId, m.getId());
        MessageDto dto = toDtos(room.getTeamId(), List.of(m), userId).getFirst();
        broadcast(new ChatEvent("MESSAGE_CREATED", roomId, dto, null));
        return dto;
    }

    /** 투표: 투표 카드 메시지를 먼저 만들고, 투표를 저장한 뒤 attachVote 로 연결해요 */
    @Transactional
    public ChatMessage createVoteMessage(long roomId, long userId, String title) {
        requireRoom(roomId, userId);
        chatJdbc.lockMessageOrder(roomId);
        return messages.save(new ChatMessage(roomId, userId, ChatMessage.VOTE, title, "VOTE", null));
    }

    @Transactional
    public MessageDto publishVoteMessage(ChatMessage m, long voteId, long userId) {
        m.attach("VOTE", voteId);
        messages.flush();
        long teamId = rooms.findById(m.getRoomId()).orElseThrow(() -> ApiException.notFound("채팅방")).getTeamId();
        MessageDto dto = toDtos(teamId, List.of(m), userId).getFirst();
        MessageDto forAll = withVote(dto, dto.vote() == null ? null : dto.vote().withoutMine());
        broadcast(new ChatEvent("MESSAGE_CREATED", m.getRoomId(), forAll, null));
        return dto;
    }

    /** 투표 집계가 바뀌면 채팅방 전체에 알려요 */
    public void broadcastVote(long roomId, VoteDto vote) {
        broadcast(new ChatEvent("VOTE_UPDATED", roomId, null, vote.withoutMine()));
    }

    // ------------------------------------------------------------------ 내부

    private void broadcast(ChatEvent event) {
        // 저장이 끝난 뒤 방에 있는 사람에게. 같은 DB 를 쓰는 다른 서버에 붙은 사람에게도 가요
        realtime.toTopic("/topic/rooms/" + event.roomId(), event);
    }

    /** 멘션된 사람에게 알림 (알림 센터에 저장 + 접속 중이면 바로 전달) */
    private void notifyMentions(ChatRoom room, ChatMessage m, UserBrief from, Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return;
        }
        String preview = m.getContent().length() > 80 ? m.getContent().substring(0, 80) + "…" : m.getContent();
        notifications.send(
                Notice.of(NotificationType.MENTION, room.getTeamId(), from.name() + "님이 회원님을 불렀어요")
                        .chat(room.getId(), room.getName(), m.getId())
                        .body(preview)
                        .link("/teams/" + room.getTeamId() + "/chat?room=" + room.getId() + "&message=" + m.getId())
                        .from(from.id()),
                userIds);
    }

    private static MessageDto withVote(MessageDto d, VoteDto vote) {
        return new MessageDto(d.id(), d.roomId(), d.type(), d.content(), d.sender(), d.mentions(), d.refType(),
                d.refId(), vote, d.file(), d.createdAt(), d.editedAt(), d.deleted(), d.senderRole(), d.deletedByRole(), d.reply());
    }

    /** 메시지 여러 개를 화면용으로 바꿔요. 보낸 사람·멘션·투표·파일을 한 번씩만 조회해요 */
    private List<MessageDto> toDtos(long teamId, List<ChatMessage> list, Long viewerId) {
        List<Long> ids = list.stream().map(ChatMessage::getId).toList();
        Map<Long, List<Long>> mentionMap = chatJdbc.mentions(ids);

        Set<Long> userIds = new HashSet<>();
        list.forEach(m -> {
            if (m.getSenderId() != null) {
                userIds.add(m.getSenderId());
            }
        });
        mentionMap.values().forEach(userIds::addAll);
        Map<Long, UserBrief> users = teamAccess.users(teamId, userIds);

        List<Long> voteIds = list.stream()
                .filter(m -> !m.isDeleted() && "VOTE".equals(m.getRefType()) && m.getRefId() != null)
                .map(ChatMessage::getRefId).toList();
        Map<Long, VoteDto> votes = voteQuery.summaries(teamId, voteIds, viewerId);

        List<Long> fileIds = list.stream()
                .filter(m -> !m.isDeleted() && "FILE".equals(m.getRefType()) && m.getRefId() != null)
                .map(ChatMessage::getRefId).toList();
        Map<Long, FileBrief> files = chatJdbc.fileBriefs(fileIds);

        // 보낸 사람·지운 사람의 팀 역할 (누가 지울 수 있는지, "관리자가 지운 메시지예요")
        Map<Long, Long> deleters = chatJdbc.deletedBy(list.stream().filter(ChatMessage::isDeleted).map(ChatMessage::getId).toList());
        Set<Long> roleIds = new HashSet<>(userIds);
        roleIds.addAll(deleters.values());
        Map<Long, String> roles = list.isEmpty() ? Map.of() : chatJdbc.rolesInRoom(list.getFirst().getRoomId(), roleIds);

        // 답장한 원래 메시지 (화면 목록에 없는 옛 메시지일 수도 있어서 따로 불러요)
        Map<Long, Long> replyTargets = chatJdbc.replyTargets(list.stream().filter(m -> !m.isDeleted()).map(ChatMessage::getId).toList());
        Map<Long, ReplyBrief> replies = replyBriefs(teamId, replyTargets.values());

        return list.stream().map(m -> {
            boolean del = m.isDeleted();
            List<UserBrief> mentions = del ? List.of()
                    : mentionMap.getOrDefault(m.getId(), List.of()).stream().map(users::get)
                    .filter(u -> u != null).toList();
            return new MessageDto(m.getId(), m.getRoomId(), m.getType(), del ? null : m.getContent(),
                    m.getSenderId() == null ? null : users.get(m.getSenderId()), mentions,
                    m.getRefType(), m.getRefId(),
                    !del && "VOTE".equals(m.getRefType()) ? votes.get(m.getRefId()) : null,
                    !del && "FILE".equals(m.getRefType()) ? files.get(m.getRefId()) : null,
                    m.getCreatedAt(), m.getEditedAt(), del,
                    m.getSenderId() == null ? null : roles.get(m.getSenderId()),
                    deleters.containsKey(m.getId()) ? roles.getOrDefault(deleters.get(m.getId()), "MEMBER") : null,
                    del || !replyTargets.containsKey(m.getId()) ? null : replies.get(replyTargets.get(m.getId())));
        }).toList();
    }

    private Map<Long, ReplyBrief> replyBriefs(long teamId, Collection<Long> targetIds) {
        Set<Long> ids = new HashSet<>(targetIds);
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<ChatMessage> originals = messages.findAllById(ids);
        Set<Long> senderIds = new HashSet<>();
        originals.forEach(o -> {
            if (o.getSenderId() != null) {
                senderIds.add(o.getSenderId());
            }
        });
        Map<Long, UserBrief> users = teamAccess.users(teamId, senderIds);
        Map<Long, ReplyBrief> out = new java.util.HashMap<>();
        for (ChatMessage o : originals) {
            boolean del = o.isDeleted();
            out.put(o.getId(), new ReplyBrief(o.getId(), o.getSenderId() == null ? null : users.get(o.getSenderId()),
                    o.getType(), del ? null : o.getContent(), del));
        }
        return out;
    }
}
