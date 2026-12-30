package com.orbit.notification;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

public final class NotificationDtos {

    private NotificationDtos() {
    }

    /** 알림 하나. 웹소켓(/user/queue/notifications)으로도 이 모양 그대로 보내요 */
    public record NotificationDto(
            long id,
            @Schema(description = "팀 id (팀과 관계없는 알림이면 null)") Long teamId,
            @Schema(description = "팀 이름") String teamName,
            @Schema(description = "MENTION, TASK, DEADLINE, COMMIT, FILE, MEETING, TEAM, VOTE, MARKET, MARKET_REQUEST, MARKET_QUOTE, MARKET_DEVLOG") String type,
            @Schema(description = "보이는 탭: MENTION, TASK, COMMIT, FILE, REQUEST, QUOTE, CONTRACT, ALL(전체 탭에만)") String tab,
            String title,
            String body,
            @Schema(description = "누르면 이동할 화면 주소") String link,
            @Schema(description = "방해 금지 중에 도착해서 화면에 바로 띄우지 않은 알림") boolean silent,
            boolean read,
            OffsetDateTime createdAt) {
    }

    /** 알림 목록 한 쪽. 다음 쪽은 before=nextBefore 로 불러요 */
    public record NotificationPage(List<NotificationDto> items, boolean hasMore, Long nextBefore) {
    }

    /** 안 읽은 알림 개수. byTab 에는 ALL 을 뺀 탭이 항상 들어 있어요 */
    public record UnreadCount(long total, Map<String, Long> byTab) {
    }

    public record ReadAllResult(@Schema(description = "읽음으로 바꾼 개수") int updated) {
    }
}
