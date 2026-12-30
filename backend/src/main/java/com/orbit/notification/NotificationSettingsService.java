package com.orbit.notification;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.notification.AlertDtos.QuietHoursSetting;
import com.orbit.notification.AlertDtos.Settings;
import com.orbit.notification.AlertDtos.TypeSetting;
import com.orbit.notification.NotificationType.Area;

/** 내 알림 설정: 종류별 켜기·끄기, 방해 금지 시간 (사람마다 하나, 모든 팀에 똑같이 적용). 마켓 알림 설정은 따로 있어요 */
@Service
public class NotificationSettingsService {

    /** Orbit 설정 화면에서 켜고 끌 수 있는 종류와 화면 이름 (순서대로 보여요) */
    static final Map<NotificationType, String> SETTABLE = new java.util.LinkedHashMap<>();

    static {
        SETTABLE.put(NotificationType.TASK, "할 일 배정");
        SETTABLE.put(NotificationType.DEADLINE, "마감 임박");
        SETTABLE.put(NotificationType.MENTION, "나를 부름");
        SETTABLE.put(NotificationType.FILE, "파일");
    }

    /** 마켓 설정 화면에서 켜고 끌 수 있는 종류. 외주 진행·결제(MARKET)는 돈과 기한이 걸려 있어 끌 수 없어요 */
    static final Map<NotificationType, String> MARKET_SETTABLE = new java.util.LinkedHashMap<>();

    static {
        MARKET_SETTABLE.put(NotificationType.MARKET_REQUEST, "새 의뢰");
        MARKET_SETTABLE.put(NotificationType.MARKET_QUOTE, "견적·초대");
        MARKET_SETTABLE.put(NotificationType.MARKET_DEVLOG, "진행 상황");
    }

    /** 방해 금지를 처음 켤 때 화면에 채워 줄 기본값 */
    static final LocalTime DEFAULT_START = LocalTime.of(23, 0);
    static final LocalTime DEFAULT_END = LocalTime.of(7, 0);

    private final NotificationSettingsRepository repository;

    public NotificationSettingsService(NotificationSettingsRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Settings get(Long userId, Area area) {
        Map<NotificationType, Boolean> site = repository.findSiteSettings(userId);
        List<TypeSetting> types = settable(area).entrySet().stream()
                .map(e -> new TypeSetting(e.getKey(), e.getValue(), site.getOrDefault(e.getKey(), true)))
                .toList();

        QuietHoursSetting quiet = repository.findQuietHours(userId, area)
                .map(q -> new QuietHoursSetting(true, q.start(), q.end(), q.days(), q.allowMention()))
                .orElseGet(() -> new QuietHoursSetting(false, DEFAULT_START, DEFAULT_END,
                        EnumSet.allOf(DayOfWeek.class), repository.findAllowMention(userId)));
        return new Settings(types, quiet);
    }

    @Transactional
    public Settings update(Long userId, Area area, Settings settings) {
        for (TypeSetting type : settings.types()) {
            if (settable(area).containsKey(type.type())) {
                repository.saveSiteSetting(userId, type.type(), type.site());
            }
        }

        QuietHoursSetting quiet = settings.quietHours();
        if (quiet.enabled()) {
            validate(quiet);
        }
        if (area == Area.MARKET) {
            repository.saveMarketQuietHours(userId, quiet.enabled() ? toMinute(quiet.start()) : null,
                    quiet.enabled() ? toMinute(quiet.end()) : null, quiet.enabled() ? QuietHours.toMask(quiet.days()) : 0);
        } else if (quiet.enabled()) {
            repository.saveQuietHours(userId, toMinute(quiet.start()), toMinute(quiet.end()),
                    QuietHours.toMask(quiet.days()), quiet.allowMention());
        } else {
            repository.saveQuietHours(userId, null, null, QuietHours.toMask(EnumSet.allOf(DayOfWeek.class)),
                    quiet.allowMention());
        }
        return get(userId, area);
    }

    private static Map<NotificationType, String> settable(Area area) {
        return area == Area.MARKET ? MARKET_SETTABLE : SETTABLE;
    }

    /** 방해 금지는 분 단위로 저장해요 */
    private static LocalTime toMinute(LocalTime time) {
        return time.truncatedTo(ChronoUnit.MINUTES);
    }

    static void validate(QuietHoursSetting quiet) {
        Set<DayOfWeek> days = quiet.days();
        if (quiet.start() == null || quiet.end() == null) {
            throw new BusinessException(ErrorCode.INVALID_QUIET_HOURS, "방해 금지 시작·끝 시각을 모두 정해 주세요");
        }
        if (toMinute(quiet.start()).equals(toMinute(quiet.end()))) {
            throw new BusinessException(ErrorCode.INVALID_QUIET_HOURS, "방해 금지 시작과 끝 시각이 같아요");
        }
        if (days == null || days.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_QUIET_HOURS, "방해 금지 요일을 하나 이상 골라 주세요");
        }
    }
}
