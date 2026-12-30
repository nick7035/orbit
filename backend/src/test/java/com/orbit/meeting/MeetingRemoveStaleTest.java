package com.orbit.meeting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.orbit.common.TeamLookup;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.notification.NotificationService;

/** 끊긴 사람 정리는 끊기기 전에 들어온 참가만 봐요 (DB 없이 돌아가요) */
class MeetingRemoveStaleTest {

    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final RealtimeRelay relay = mock(RealtimeRelay.class);
    final MeetingService service = new MeetingService(jdbc, mock(NamedParameterJdbcTemplate.class),
            mock(TeamLookup.class), relay, mock(NotificationService.class));

    @Test
    void 끊긴_시각보다_전에_들어온_행만_골라요() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);

        service.removeFromActiveMeetings(7L, Instant.now().minusSeconds(30));

        verify(jdbc).queryForList(sql.capture(), org.mockito.ArgumentMatchers.eq(Long.class), args.capture(), args.capture());
        assertThat(sql.getValue()).contains("joined_at < now() - make_interval(secs => ?)");
        List<Object> values = args.getAllValues();
        assertThat(values.get(0)).isEqualTo(7L);
        assertThat((Double) values.get(1)).isBetween(30.0, 35.0);
        verifyNoInteractions(relay);
    }
}
