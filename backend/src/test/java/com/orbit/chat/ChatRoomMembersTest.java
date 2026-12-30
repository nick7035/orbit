package com.orbit.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import com.orbit.chat.dto.ChatDtos.ChatEvent;
import com.orbit.chat.dto.ChatDtos.RoomDto;
import com.orbit.common.ActivityRecorder;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationService;
import com.orbit.team.TeamMemberRemoved;
import com.orbit.vote.VoteQuery;

/** 지정 멤버 채팅방 생성·접근 권한·멘션·멤버 변경·나가기 단위 테스트 (DB 없이 돌아가요) */
class ChatRoomMembersTest {

    static final long TEAM = 1L;
    static final long LEADER = 10L;
    static final long ALICE = 20L;
    static final long BOB = 30L;
    static final long OUTSIDER = 99L;

    final ChatRoomRepository rooms = mock(ChatRoomRepository.class);
    final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    final ChatJdbc chatJdbc = mock(ChatJdbc.class);
    final TeamLookup teamAccess = mock(TeamLookup.class);
    final VoteQuery voteQuery = mock(VoteQuery.class);
    final ActivityRecorder activity = mock(ActivityRecorder.class);
    final RealtimeRelay realtime = mock(RealtimeRelay.class);
    final NotificationService notifications = mock(NotificationService.class);
    final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    final ChatService service = new ChatService(
            rooms, messages, chatJdbc, teamAccess, voteQuery, activity, realtime, notifications, events);

    final UserBrief leaderBrief = new UserBrief(LEADER, "팀장", null);
    final UserBrief aliceBrief = new UserBrief(ALICE, "앨리스", null);
    final UserBrief bobBrief = new UserBrief(BOB, "밥", null);

    final ChatRoom defaultRoom = room(1L, TEAM, "TEAM", ChatService.DEFAULT_ROOM_NAME);

    private static ChatRoom room(long id, long teamId, String type, String name) {
        ChatRoom r = new ChatRoom(teamId, type, name);
        ReflectionTestUtils.setField(r, "id", id);
        return r;
    }

    @BeforeEach
    void 기본_설정() {
        when(teamAccess.members(TEAM)).thenReturn(List.of(leaderBrief, aliceBrief, bobBrief));
        when(rooms.findFirstByTeamIdAndTypeOrderByIdAsc(TEAM, "TEAM")).thenReturn(Optional.of(defaultRoom));
        when(chatJdbc.hasRoomMembersSchema()).thenReturn(true);
    }

    @Test
    void 지정_멤버_채팅방을_만들면_만든_사람이_자동으로_포함되고_지정한_팀원만_저장돼요() {
        when(rooms.save(any(ChatRoom.class))).thenAnswer(inv -> {
            ChatRoom r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 5L);
            return r;
        });

        RoomDto created = service.createRoom(TEAM, ALICE, "  프론트엔드  ", true, List.of(BOB));

        assertThat(created.id()).isEqualTo(5L);
        assertThat(created.name()).isEqualTo("프론트엔드");
        assertThat(created.privateRoom()).isTrue();
        assertThat(created.memberCount()).isEqualTo(2);
        assertThat(created.canManageMembers()).isTrue();

        verify(chatJdbc).setRoomCreator(5L, ALICE);
        verify(chatJdbc).setRoomPrivate(5L, true);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<Long>> captor = ArgumentCaptor.forClass(Set.class);
        verify(chatJdbc).addRoomMembers(eq(5L), captor.capture());
        assertThat(captor.getValue()).containsExactlyInAnyOrder(ALICE, BOB);

        // 팀 공용 토픽에는 비공개 방 번호를 숨기고 0 으로 알려요
        verify(realtime).toTopic(eq(ChatTeamTopicAccess.topic(TEAM)),
                eq(new ChatEvent("ROOM_CREATED", 0L, null, null)));
    }

    @Test
    void 팀원_전체_방은_멤버_지정_없이_팀원_전체_수로_만들어져요() {
        when(rooms.save(any(ChatRoom.class))).thenAnswer(inv -> {
            ChatRoom r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 6L);
            return r;
        });

        RoomDto created = service.createRoom(TEAM, ALICE, "공지 논의", false, List.of(BOB));

        assertThat(created.privateRoom()).isFalse();
        assertThat(created.memberCount()).isEqualTo(3);
        assertThat(created.canManageMembers()).isFalse();
        verify(chatJdbc, never()).setRoomPrivate(anyLong(), eq(true));
        verify(chatJdbc, never()).addRoomMembers(anyLong(), anyCollection());
    }

    @Test
    void 다른_팀_사람을_멤버로_지정하면_거절해요() {
        assertThatThrownBy(() -> service.createRoom(TEAM, ALICE, "비밀방", true, List.of(OUTSIDER)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("이 팀의 팀원만");
        verify(rooms, never()).save(any());
    }

    @Test
    void V59_표가_아직_없으면_지정_멤버_방_생성은_안내와_함께_막아요() {
        when(chatJdbc.hasRoomMembersSchema()).thenReturn(false);

        assertThatThrownBy(() -> service.createRoom(TEAM, ALICE, "비밀방", true, List.of(BOB)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("V59");
        verify(rooms, never()).save(any());
    }

    @Test
    void 지정_멤버_방은_참여자에게만_목록에_보이고_비참여자는_접근할_수_없어요() {
        ChatRoom priv = room(2L, TEAM, "TEAM", "디자인");
        when(rooms.findByTeamIdOrderByIdAsc(TEAM)).thenReturn(List.of(defaultRoom, priv));
        when(chatJdbc.roomMeta(List.of(1L, 2L))).thenReturn(Map.of(
                1L, new ChatJdbc.RoomMeta(false, null),
                2L, new ChatJdbc.RoomMeta(true, ALICE)));
        when(chatJdbc.roomStats(anyLong(), anyCollection())).thenReturn(Map.of());
        when(chatJdbc.activePrivateMembersByRoom(eq(TEAM), anyCollection()))
                .thenReturn(Map.of(2L, Set.of(ALICE, BOB)));

        // 참여자(앨리스): 기본 방 + 지정 멤버 방 모두 보여요
        when(chatJdbc.privateRoomIdsOfUser(TEAM, ALICE)).thenReturn(Set.of(2L));
        List<RoomDto> aliceRooms = service.rooms(TEAM, ALICE);
        assertThat(aliceRooms).extracting(RoomDto::id).containsExactly(1L, 2L);
        assertThat(aliceRooms.get(1).privateRoom()).isTrue();
        assertThat(aliceRooms.get(1).memberCount()).isEqualTo(2);
        assertThat(aliceRooms.get(1).canManageMembers()).isTrue();

        // 비참여자(팀장): 기본 방만 보여요
        when(chatJdbc.privateRoomIdsOfUser(TEAM, LEADER)).thenReturn(Set.of());
        List<RoomDto> leaderRooms = service.rooms(TEAM, LEADER);
        assertThat(leaderRooms).extracting(RoomDto::id).containsExactly(1L);

        // 비참여자가 방에 직접 접근하면 403
        when(rooms.findById(2L)).thenReturn(Optional.of(priv));
        when(chatJdbc.canEnterRoom(2L, LEADER)).thenReturn(false);
        assertThatThrownBy(() -> service.requireRoom(2L, LEADER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("참여 중인 멤버만");
    }

    @Test
    void 지정_멤버_방에서는_참여_멤버만_멘션_후보가_되고_비참여자_멘션은_무시해요() {
        ChatRoom priv = room(2L, TEAM, "TEAM", "프론트");
        when(rooms.findById(2L)).thenReturn(Optional.of(priv));
        when(chatJdbc.canEnterRoom(2L, ALICE)).thenReturn(true);
        when(chatJdbc.isPrivateRoom(2L)).thenReturn(true);
        when(chatJdbc.roomMembers(2L, TEAM)).thenReturn(List.of(aliceBrief, bobBrief));

        assertThat(service.mentionCandidates(2L, ALICE)).containsExactly(aliceBrief, bobBrief);

        // 글 메시지는 답장 연결 때문에 saveAndFlush 로 저장해요 (ChatService.send)
        when(messages.saveAndFlush(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", 100L);
            return m;
        });
        when(chatJdbc.mentions(List.of(100L))).thenReturn(Map.of());
        when(teamAccess.users(eq(TEAM), anyCollection())).thenReturn(Map.of(ALICE, aliceBrief));
        when(voteQuery.summaries(eq(TEAM), any(), any())).thenReturn(Map.of());
        when(chatJdbc.fileBriefs(any())).thenReturn(Map.of());
        when(chatJdbc.deletedBy(any())).thenReturn(Map.of());
        when(chatJdbc.rolesInRoom(eq(2L), anyCollection())).thenReturn(Map.of(ALICE, "MEMBER"));

        // 방에 없는 LEADER 와 방에 있는 BOB 을 같이 멘션하면 BOB 만 저장돼요
        service.send(2L, ALICE, "@팀장 @밥 확인해 주세요", List.of(LEADER, BOB));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<Long>> mentionCaptor = ArgumentCaptor.forClass(Set.class);
        verify(chatJdbc).insertMentions(eq(100L), mentionCaptor.capture());
        assertThat(mentionCaptor.getValue()).containsExactly(BOB);
    }

    @Test
    void 지정_멤버_방의_멤버를_바꾸면_빠진_사람의_구독_기억을_지우고_알려요() {
        ChatRoom priv = room(2L, TEAM, "TEAM", "프론트");
        when(rooms.findById(2L)).thenReturn(Optional.of(priv));
        when(chatJdbc.canEnterRoom(2L, ALICE)).thenReturn(true);
        when(chatJdbc.isPrivateRoom(2L)).thenReturn(true);
        when(chatJdbc.activeRoomMemberIds(TEAM, 2L)).thenReturn(Set.of(ALICE, BOB));
        when(chatJdbc.roomMeta(List.of(2L))).thenReturn(Map.of(2L, new ChatJdbc.RoomMeta(true, ALICE)));
        when(chatJdbc.roomMembers(2L, TEAM)).thenReturn(List.of(aliceBrief, leaderBrief));

        // 앨리스가 밥을 빼고 팀장을 넣어요
        List<UserBrief> updated = service.updateRoomMembers(2L, ALICE, List.of(LEADER));

        assertThat(updated).containsExactly(aliceBrief, leaderBrief);
        verify(chatJdbc).lockRoom(2L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<Long>> nextCaptor = ArgumentCaptor.forClass(Set.class);
        verify(chatJdbc).replaceRoomMembers(eq(2L), nextCaptor.capture());
        assertThat(nextCaptor.getValue()).containsExactlyInAnyOrder(ALICE, LEADER);

        // 빠진 밥의 구독 기억을 지우는 이벤트가 나가요
        verify(events).publishEvent(new ChatRoomMemberRemoved(2L, BOB));
        verify(realtime).toTopic(eq("/topic/rooms/2"), eq(new ChatEvent("ROOM_MEMBERS_UPDATED", 2L, null, null)));
        verify(realtime).toTopic(eq(ChatTeamTopicAccess.topic(TEAM)),
                eq(new ChatEvent("ROOM_MEMBERS_UPDATED", 0L, null, null)));
    }

    @Test
    void 만든_사람도_관리자도_아닌_참여자는_멤버를_바꿀_수_없어요() {
        ChatRoom priv = room(2L, TEAM, "TEAM", "프론트");
        when(rooms.findById(2L)).thenReturn(Optional.of(priv));
        when(chatJdbc.canEnterRoom(2L, BOB)).thenReturn(true);
        when(chatJdbc.isPrivateRoom(2L)).thenReturn(true);
        when(chatJdbc.activeRoomMemberIds(TEAM, 2L)).thenReturn(Set.of(ALICE, BOB));
        when(chatJdbc.roomMeta(List.of(2L))).thenReturn(Map.of(2L, new ChatJdbc.RoomMeta(true, ALICE)));
        when(teamAccess.canManage(TEAM, BOB)).thenReturn(false);

        assertThatThrownBy(() -> service.updateRoomMembers(2L, BOB, List.of(ALICE, BOB, LEADER)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("만든 사람이나 팀장·관리자만");
        verify(chatJdbc, never()).replaceRoomMembers(anyLong(), anyCollection());
    }

    @Test
    void 만든_사람이_방에_없으면_남은_참여자가_멤버를_관리할_수_있어요() {
        assertThat(ChatService.canManagePrivateMembers(BOB, false, ALICE, Set.of(BOB))).isTrue();
        assertThat(ChatService.canManagePrivateMembers(BOB, false, ALICE, Set.of(ALICE, BOB))).isFalse();
        assertThat(ChatService.canManagePrivateMembers(LEADER, true, ALICE, Set.of(ALICE, LEADER))).isTrue();
    }

    @Test
    void 지정_멤버_방에서_2명_이상이면_스스로_나갈_수_있고_혼자면_못_나가요() {
        ChatRoom priv = room(2L, TEAM, "TEAM", "프론트");
        when(rooms.findById(2L)).thenReturn(Optional.of(priv));
        when(chatJdbc.canEnterRoom(2L, BOB)).thenReturn(true);
        when(chatJdbc.isPrivateRoom(2L)).thenReturn(true);

        // 혼자 남으면 못 나가요
        when(chatJdbc.activeRoomMemberIds(TEAM, 2L)).thenReturn(Set.of(BOB));
        assertThatThrownBy(() -> service.leaveRoom(2L, BOB))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("혼자 남은 방");

        // 2명 이상이면 나갈 수 있어요
        when(chatJdbc.activeRoomMemberIds(TEAM, 2L)).thenReturn(Set.of(ALICE, BOB));
        service.leaveRoom(2L, BOB);
        verify(chatJdbc).removeRoomMember(2L, BOB);
        verify(events).publishEvent(new ChatRoomMemberRemoved(2L, BOB));
    }

    @Test
    void 팀에서_빠지면_지정_멤버_방에서도_정리돼요() {
        service.onTeamMemberRemoved(new TeamMemberRemoved(TEAM, BOB));
        verify(chatJdbc).removeUserFromTeamRooms(TEAM, BOB);
    }

    @Test
    void 스프링이_채팅_빈_생성자를_문제없이_주입해요() {
        try (var ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            ctx.registerBean(org.springframework.jdbc.core.JdbcTemplate.class,
                    () -> mock(org.springframework.jdbc.core.JdbcTemplate.class));
            ctx.registerBean(org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate.class,
                    () -> mock(org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate.class));
            ctx.registerBean(ChatRoomRepository.class, () -> mock(ChatRoomRepository.class));
            ctx.registerBean(ChatMessageRepository.class, () -> mock(ChatMessageRepository.class));
            ctx.registerBean(TeamLookup.class, () -> mock(TeamLookup.class));
            ctx.registerBean(VoteQuery.class, () -> mock(VoteQuery.class));
            ctx.registerBean(ActivityRecorder.class, () -> mock(ActivityRecorder.class));
            ctx.registerBean(RealtimeRelay.class, () -> mock(RealtimeRelay.class));
            ctx.registerBean(NotificationService.class, () -> mock(NotificationService.class));
            ctx.registerBean(com.orbit.common.auth.CurrentUser.class,
                    () -> mock(com.orbit.common.auth.CurrentUser.class));
            ctx.registerBean(com.orbit.common.auth.UserTokenResolver.class,
                    () -> mock(com.orbit.common.auth.UserTokenResolver.class));
            ctx.register(com.orbit.common.realtime.LiveSessions.class, ChatJdbc.class, ChatService.class, ChatController.class,
                    com.orbit.chat.link.LinkPreviewFetcher.class,
                    com.orbit.chat.ws.StompAuthInterceptor.class, com.orbit.chat.ws.SubscriptionGuard.class);
            ctx.refresh();

            assertThat(ctx.getBean(ChatJdbc.class)).isNotNull();
            assertThat(ctx.getBean(ChatService.class)).isNotNull();
            assertThat(ctx.getBean(ChatController.class)).isNotNull();
            assertThat(ctx.getBean(com.orbit.chat.ws.StompAuthInterceptor.class)).isNotNull();
            assertThat(ctx.getBean(com.orbit.chat.ws.SubscriptionGuard.class)).isNotNull();
        }
    }

    // ------------------------------------------------------------------ 지우기 (빈 방 정리)

    private void privateRoom(long id, Set<Long> members) {
        when(rooms.findById(id)).thenReturn(Optional.of(room(id, TEAM, "TEAM", "디자인")));
        when(chatJdbc.lockRoom(id)).thenReturn(true);
        when(chatJdbc.isPrivateRoom(id)).thenReturn(true);
        when(chatJdbc.activeRoomMemberIds(TEAM, id)).thenReturn(members);
    }

    @Test
    void 참여자가_모두_나간_방은_참여자가_아닌_팀장이_지울_수_있어요() {
        privateRoom(6L, Set.of());
        when(teamAccess.canManage(TEAM, LEADER)).thenReturn(true);

        service.deleteRoom(6L, LEADER);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(chatJdbc, realtime);
        order.verify(chatJdbc).lockRoom(6L);
        order.verify(chatJdbc).activeRoomMemberIds(TEAM, 6L);
        // 서버 알림이 지우기·방송보다 먼저 나가요
        order.verify(realtime).toServers(ChatService.ROOM_DELETED_NOTICE, Map.of("roomId", 6L, "userIds", List.of()));
        order.verify(chatJdbc).deleteRoom(6L);
    }

    @Test
    void 채팅방은_만든_사람과_팀장이_지우고_만든_사람이_나가면_남은_멤버도_지워요() {
        // 지정 멤버 방 (ALICE 가 만듦)
        assertThat(ChatService.canDeleteRoom(ALICE, false, true, ALICE, Set.of(ALICE, BOB))).isTrue();
        assertThat(ChatService.canDeleteRoom(BOB, false, true, ALICE, Set.of(ALICE, BOB))).isFalse();
        assertThat(ChatService.canDeleteRoom(BOB, false, true, ALICE, Set.of(BOB))).isTrue();
        assertThat(ChatService.canDeleteRoom(BOB, false, true, null, Set.of(BOB, LEADER))).isTrue();
        // 방에 없는 사람은 팀장이라도 안 되고, 빈 방만 팀장이 정리해요
        assertThat(ChatService.canDeleteRoom(LEADER, true, true, ALICE, Set.of(BOB))).isFalse();
        assertThat(ChatService.canDeleteRoom(ALICE, false, true, ALICE, Set.of(BOB))).isFalse();
        assertThat(ChatService.canDeleteRoom(LEADER, true, true, ALICE, Set.of())).isTrue();
        assertThat(ChatService.canDeleteRoom(ALICE, false, true, ALICE, Set.of())).isFalse();
        // 팀 전체 방
        assertThat(ChatService.canDeleteRoom(ALICE, false, false, ALICE, Set.of())).isTrue();
        assertThat(ChatService.canDeleteRoom(BOB, false, false, ALICE, Set.of())).isFalse();
        assertThat(ChatService.canDeleteRoom(BOB, false, false, null, Set.of())).isFalse();
        assertThat(ChatService.canDeleteRoom(LEADER, true, false, null, Set.of())).isTrue();
    }

    @Test
    void 기본_방은_아무도_지울_수_없어요() {
        when(rooms.findById(1L)).thenReturn(Optional.of(defaultRoom));
        when(chatJdbc.canEnterRoom(1L, LEADER)).thenReturn(true);
        when(chatJdbc.lockRoom(1L)).thenReturn(true);
        when(teamAccess.canManage(TEAM, LEADER)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteRoom(1L, LEADER)).isInstanceOf(ApiException.class);

        verify(chatJdbc, never()).deleteRoom(anyLong());
    }

    @Test
    void 참여자가_있는_지정_멤버_방은_밖의_팀장도_지울_수_없어요() {
        privateRoom(6L, Set.of(ALICE));
        when(teamAccess.canManage(TEAM, LEADER)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteRoom(6L, LEADER)).isInstanceOf(ApiException.class);

        verify(chatJdbc, never()).deleteRoom(anyLong());
        verify(realtime, never()).toServers(any(), any());
    }

    @Test
    void 팀장이_아니면_빈_방도_지우거나_볼_수_없어요() {
        privateRoom(6L, Set.of());

        assertThatThrownBy(() -> service.deleteRoom(6L, BOB)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.abandonedRooms(TEAM, BOB)).isInstanceOf(ApiException.class);

        verify(chatJdbc, never()).deleteRoom(anyLong());
        verify(chatJdbc, never()).abandonedRooms(anyLong());
    }

    @Test
    void 잠그는_사이에_지워진_방은_404() {
        privateRoom(6L, Set.of());
        when(chatJdbc.lockRoom(6L)).thenReturn(false);
        when(teamAccess.canManage(TEAM, LEADER)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteRoom(6L, LEADER)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));

        verify(chatJdbc, never()).deleteRoom(anyLong());
    }
}
