package com.orbit.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.orbit.notification.AlertDtos.QuietHoursSetting;
import com.orbit.notification.AlertDtos.Settings;
import com.orbit.notification.NotificationDtos.NotificationDto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

/** 팀 없는 알림의 teamId, 알림 설정에 빈 항목(null)이 온 경우 */
class NotificationMapAndSettingsTest {

    @Test
    void 팀이_없는_알림은_teamId_가_null_이에요() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("type")).thenReturn(NotificationType.values()[0].name());
        when(rs.getLong("id")).thenReturn(7L);

        NotificationDto dto = NotificationRepository.map(rs, 0);

        assertThat(dto.teamId()).isNull();
        assertThat(dto.id()).isEqualTo(7L);
    }

    @Test
    void 목록과_요일에_null_이_오면_검증에서_걸려요() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            var quiet = new QuietHoursSetting(false, null, null, new HashSet<>(), false);
            var nullDay = new QuietHoursSetting(false, null, null,
                    new HashSet<>(Arrays.asList((DayOfWeek) null)), false);

            assertThat(validator.validate(new Settings(List.of(), quiet))).isEmpty();
            assertThat(validator.validate(new Settings(Arrays.asList((AlertDtos.TypeSetting) null), quiet))).isNotEmpty();
            assertThat(validator.validate(new Settings(List.of(), nullDay))).isNotEmpty();
        }
    }
}
