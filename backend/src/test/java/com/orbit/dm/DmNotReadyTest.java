package com.orbit.dm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/** 공용 DB 에 표가 아직 없을 때 (DB 없이 확인) */
class DmNotReadyTest {

    @Test
    void 세_표_중_하나라도_없으면_unread_만_답하고_나머지는_503() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        for (String table : List.of("dm_threads", "dm_members")) {
            when(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, table)).thenReturn(true);
        }
        when(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "dm_messages")).thenReturn(false);

        DmFileSigner signer = new DmFileSigner("test-link-secret-0123456789", 21600);
        DmService service = new DmService(new DmRepository(jdbc, Clock.systemUTC()), signer, null, null, null, null,
                Clock.systemUTC(), null);

        assertThat(service.unread(1, 9L)).isEqualTo(new DmDtos.Unread(false, 0, List.of()));
        notReady(() -> service.threads(1, 9));
        notReady(() -> service.people(1, 9));
        notReady(() -> service.conversation(1, 9, 2));
        notReady(() -> service.messages(1, 9, 2, null, 50));
        notReady(() -> service.send(1, 9, 2, "안녕", null));
        notReady(() -> service.sendFile(1, 9, 2, null, null));
        notReady(() -> service.read(1, 9, 2, 3L));
        notReady(() -> service.hide(1, 9, 2));
        notReady(() -> service.fileContent(3, signer.sign(3, 1)));
        assertThat(ErrorCode.DM_NOT_READY.status().value()).isEqualTo(503);
    }

    private static void notReady(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DM_NOT_READY));
    }
}
