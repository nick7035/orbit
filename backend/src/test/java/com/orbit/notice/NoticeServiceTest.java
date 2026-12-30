package com.orbit.notice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.chat.ChatJdbc;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notice.NoticeDtos.NoticeList;
import com.orbit.notice.NoticeDtos.NoticeReads;
import com.orbit.notice.NoticeDtos.NoticeRequest;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;

class NoticeServiceTest {

    private static final long TEAM = 7;
    private static final long LEAD = 1;
    private static final long MEMBER = 2;
    private static final OffsetDateTime T = OffsetDateTime.of(2026, 12, 1, 9, 0, 0, 0, ZoneOffset.UTC);

    private NoticeRepository repo;
    private TeamLookup team;
    private NotificationService notifications;
    private RealtimeRelay realtime;
    private ChatJdbc chat;
    private NoticeService service;

    @BeforeEach
    void setUp() {
        repo = mock(NoticeRepository.class);
        team = mock(TeamLookup.class);
        notifications = mock(NotificationService.class);
        realtime = mock(RealtimeRelay.class);
        when(repo.tableExists()).thenReturn(true);
        when(team.canManage(TEAM, LEAD)).thenReturn(true);
        when(team.canManage(TEAM, MEMBER)).thenReturn(false);
        when(team.members(TEAM)).thenReturn(List.of(new UserBrief(LEAD, "김서연", null), new UserBrief(MEMBER, "박준호", null)));
        when(team.user(TEAM, LEAD)).thenReturn(new UserBrief(LEAD, "김서연", null));
        chat = mock(ChatJdbc.class);
        service = new NoticeService(repo, team, notifications, realtime, Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC), chat);
    }

    private static NoticeRequest req(String title, boolean mustRead) {
        return new NoticeRequest(title, "내용", mustRead, null, null, null);
    }

    @Test
    void 팀장이_쓰면_저장하고_본인은_확인한_걸로_치고_팀원에게_알려요() {
        when(repo.insert(eq(TEAM), eq(LEAD), anyString(), anyString(), anyBoolean(), anyBoolean(), any())).thenReturn(5L);

        long id = service.create(TEAM, LEAD, req("  발표 순서  ", true));

        assertThat(id).isEqualTo(5L);
        verify(repo).insert(TEAM, LEAD, "발표 순서", "내용", true, true, null);
        verify(repo).markRead(5L, LEAD);
        ArgumentCaptor<Notice> notice = ArgumentCaptor.forClass(Notice.class);
        verify(notifications).send(notice.capture(), eq(List.of(LEAD, MEMBER)));
        assertThat(notice.getValue().title()).startsWith("[필독] 김서연님이 공지를 올렸어요");
        assertThat(notice.getValue().link()).isEqualTo("/teams/7/chat?notice=5");
        verify(realtime).toTopic(eq("/topic/teams/7/notices"), any());
    }

    @Test
    void 팀원은_공지를_못_써요() {
        assertThatThrownBy(() -> service.create(TEAM, MEMBER, req("공지", false)))
                .isInstanceOf(ApiException.class).hasMessageContaining("팀장·관리자만");
        verify(repo, never()).insert(anyLong(), anyLong(), anyString(), anyString(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    void 다른_팀_메시지는_공지로_못_올려요() {
        when(repo.messageRoom(TEAM, 99L)).thenReturn(Optional.empty()); // 다른 팀이거나 지운 메시지
        assertThatThrownBy(() -> service.create(TEAM, LEAD, new NoticeRequest("공지", "", false, true, 99L, null)))
                .isInstanceOf(ApiException.class).hasMessageContaining("이 팀 채팅방");
    }

    @Test
    void 표가_없으면_목록은_비고_쓰기는_안내해요() {
        when(repo.tableExists()).thenReturn(false);
        NoticeList list = service.list(TEAM, MEMBER);
        assertThat(list.available()).isFalse();
        assertThat(list.notices()).isEmpty();
        assertThatThrownBy(() -> service.create(TEAM, LEAD, req("공지", false)))
                .isInstanceOf(ApiException.class).hasMessageContaining("V35");
        verify(notifications, never()).send(any(Notice.class), anyCollection());
    }

    @Test
    void 목록에_내가_확인했는지와_확인한_수가_들어가요() {
        when(repo.list(TEAM)).thenReturn(List.of(
                new NoticeRepository.Row(5, TEAM, LEAD, "필독", "본문", true, true, null, T, T),
                new NoticeRepository.Row(4, TEAM, null, "예전", "", false, false, null, T, T)));
        when(team.users(TEAM, List.of(LEAD))).thenReturn(Map.of(LEAD, new UserBrief(LEAD, "김서연", null)));
        when(repo.readCounts(TEAM)).thenReturn(Map.of(5L, 1));
        when(repo.readByUser(TEAM, MEMBER)).thenReturn(List.of(4L));

        NoticeList list = service.list(TEAM, MEMBER);

        assertThat(list.canWrite()).isFalse();
        assertThat(list.notices()).extracting(n -> n.id() + ":" + n.readByMe() + ":" + n.readCount() + "/" + n.memberCount())
                .containsExactly("5:false:1/2", "4:true:0/2");
        assertThat(list.notices().get(0).author().name()).isEqualTo("김서연");
        assertThat(list.notices().get(1).author()).isNull();
    }

    @Test
    void 확인_현황은_확인한_사람과_안_한_사람으로_나눠요() {
        when(repo.find(TEAM, 5L)).thenReturn(Optional.of(new NoticeRepository.Row(5, TEAM, LEAD, "필독", "", true, true, null, T, T)));
        when(repo.readers(5L)).thenReturn(Map.of(LEAD, T));

        NoticeReads reads = service.reads(TEAM, 5L, LEAD);

        assertThat(reads.read()).extracting(r -> r.user().name()).containsExactly("김서연");
        assertThat(reads.unread()).extracting(UserBrief::name).containsExactly("박준호");
        assertThatThrownBy(() -> service.reads(TEAM, 5L, MEMBER)).isInstanceOf(ApiException.class);
    }

    @Test
    void 확인했어요는_팀원_누구나() {
        when(repo.hold(TEAM, 5L)).thenReturn(true);
        when(repo.markRead(5L, MEMBER)).thenReturn(1, 0);

        service.markRead(TEAM, 5L, MEMBER);
        service.markRead(TEAM, 5L, MEMBER); // 또 눌러도

        verify(realtime).toTopic(eq("/topic/teams/7/notices"), any()); // 팀에는 한 번만 알려요
    }

    @Test
    void 지워진_공지는_확인도_고치기도_404() {
        assertThatThrownBy(() -> service.markRead(TEAM, 5L, MEMBER))
                .isInstanceOf(ApiException.class).hasMessageContaining("공지");
        when(repo.findForUpdate(TEAM, 5L)).thenReturn(Optional.of(new NoticeRepository.Row(5, TEAM, LEAD, "필독", "", true, true, null, T, T)));
        // find 뒤에 지워져서 0행
        assertThatThrownBy(() -> service.update(TEAM, 5L, LEAD, req("새 제목", false)))
                .isInstanceOf(ApiException.class).hasMessageContaining("공지");
        verify(realtime, never()).toTopic(anyString(), any());
    }

    @Test
    void 못_들어가는_방의_메시지는_공지로_못_올려요() {
        when(repo.messageRoom(TEAM, 99L)).thenReturn(Optional.of(3L));
        NoticeRequest request = new NoticeRequest("공지", "", false, true, 99L, null);

        assertThatThrownBy(() -> service.create(TEAM, LEAD, request)).isInstanceOf(ApiException.class);

        when(chat.canEnterRoom(3L, LEAD)).thenReturn(true);
        service.create(TEAM, LEAD, request);
        verify(repo).insert(TEAM, LEAD, "공지", "", false, true, 99L);
    }

    @Test
    void 그사이_다른_사람이_고친_공지는_덮어쓰지_않아요() {
        when(repo.findForUpdate(TEAM, 5L)).thenReturn(Optional.of(new NoticeRepository.Row(5, TEAM, LEAD, "남이 고친 글", "", true, true, null, T, T)));
        when(repo.update(anyLong(), anyLong(), anyString(), anyString(), anyBoolean(), any())).thenReturn(1);

        assertThatThrownBy(() -> service.update(TEAM, 5L, LEAD, new NoticeRequest("내 글", "", false, null, null, T.minusMinutes(1))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("NOTICE_CHANGED"));
        verify(repo, never()).update(anyLong(), anyLong(), anyString(), anyString(), anyBoolean(), any());

        // 같은 때를 다른 시간대로 적어 보내도 같은 것으로 봐요
        service.update(TEAM, 5L, LEAD, new NoticeRequest("내 글", "", false, null, null,
                T.withOffsetSameInstant(java.time.ZoneOffset.UTC)));
        verify(repo).update(TEAM, 5L, "내 글", "", false, null); // 고정은 안 보냈으니 그대로
    }

    @Test
    void 고정만_바꿀_때는_제목과_내용을_건드리지_않아요() {
        when(repo.pin(TEAM, 5L, false)).thenReturn(1);

        service.pin(TEAM, 5L, LEAD, false);

        verify(repo, never()).update(anyLong(), anyLong(), anyString(), anyString(), anyBoolean(), any());
        verify(realtime).toTopic(eq("/topic/teams/7/notices"), any());
        assertThatThrownBy(() -> service.pin(TEAM, 5L, MEMBER, true)).isInstanceOf(ApiException.class);
    }
}
