package com.orbit.market.request;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.AfterCommit;
import com.orbit.market.common.MarketCodes.BudgetType;
import com.orbit.market.common.MarketCodes.Category;
import com.orbit.market.common.MarketCodes.RequestScope;
import com.orbit.market.common.MarketNotifier;
import com.orbit.market.request.RequestRepository.RequestValues;
import com.orbit.notification.NotificationType;

import jakarta.annotation.PreDestroy;

/**
 * 새 의뢰 알림: 공개 의뢰가 올라오면 그 분야의 일을 받는 중인 전문가들에게 알려요.
 *   - 받는 분야는 전문가 프로필의 분야예요. "지금 의뢰 받기" 를 끈 프로필에는 보내지 않아요
 *   - 한 의뢰는 한 번만 알려요. "초대한 전문가만" 이던 의뢰를 공개로 바꾸면 그때 알려요
 *   - 받는 사람이 많을 수 있어서 의뢰를 저장한 뒤 따로 보내요. 보내지 못해도 의뢰는 그대로예요
 */
@Service
public class RequestAlertService {

    private static final Logger log = LoggerFactory.getLogger(RequestAlertService.class);

    /** @param categories 알림을 받는 분야. 비었으면 켜 두어도 알림이 오지 않아요 */
    public record Setting(boolean enabled, List<String> categories) {
    }

    private final RequestAlertRepository alerts;
    private final MarketNotifier notifier;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "request-alert");
        t.setDaemon(true);
        return t;
    });

    public RequestAlertService(RequestAlertRepository alerts, MarketNotifier notifier) {
        this.alerts = alerts;
        this.notifier = notifier;
    }

    @PreDestroy
    void stop() {
        exec.shutdown();
    }

    @Transactional(readOnly = true)
    public Setting setting(long userId) {
        return new Setting(alerts.enabled(userId), alerts.categories(userId));
    }

    @Transactional
    public Setting change(long userId, boolean enabled) {
        alerts.setEnabled(userId, enabled);
        return setting(userId);
    }

    /** 의뢰를 올리거나 고친 트랜잭션 안에서 불러요 */
    void announce(long requestId, long clientId, RequestValues v) {
        if (RequestScope.INVITED_ONLY.name().equals(v.scope()) || !alerts.markAlerted(requestId)) {
            return;
        }
        AfterCommit.run(() -> exec.execute(() -> {
            try {
                List<Long> to = alerts.recipients(requestId, clientId, v.category(),
                        RequestScope.VERIFIED_ONLY.name().equals(v.scope()));
                notifier.toUsers(NotificationType.MARKET_REQUEST, to, "새 의뢰가 올라왔어요: " + v.title(),
                        (v.category() == null ? "기타" : Category.valueOf(v.category()).label) + " · " + budget(v), "/market/requests/" + requestId, clientId);
            } catch (RuntimeException e) {
                log.warn("새 의뢰 알림을 보내지 못했어요 (request {})", requestId, e);
            }
        }));
    }

    static String budget(RequestValues v) {
        return switch (BudgetType.valueOf(v.budgetType())) {
            case FIXED -> "예산 %,d원".formatted(v.budgetMin());
            case RANGE -> "예산 %,d ~ %,d원".formatted(v.budgetMin(), v.budgetMax());
            case QUOTE -> "예산은 견적으로";
        };
    }
}
