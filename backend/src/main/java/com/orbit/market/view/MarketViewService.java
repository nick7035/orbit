package com.orbit.market.view;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.market.request.RequestService;
import com.orbit.market.service.ShopService;
import com.orbit.market.view.MarketViewRepository.Kind;

/**
 * 서비스·의뢰 조회수.
 *   - 같은 사람은 하루(서울 날짜)에 한 번만 세요. 새로고침으로 인기 순위를 올릴 수 없게
 *   - 내 서비스(관리하는 작업팀 것 포함)와 내 의뢰는 세지 않아요
 *   - 볼 수 없는 글은 상세 보기와 똑같이 "없어요" 로 답해요
 */
@Service
public class MarketViewService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 인기 점수가 최근 30일을 봐서 그보다 넉넉하게 남겨요 */
    private static final int KEEP_DAYS = 40;

    private final MarketViewRepository views;
    private final ShopService shop;
    private final RequestService requests;
    private final String secret;

    public MarketViewService(MarketViewRepository views, ShopService shop, RequestService requests,
                             @Value("${app.jwt.secret}") String secret) {
        this.views = views;
        this.shop = shop;
        this.requests = requests;
        this.secret = secret;
    }

    /** 서비스를 열었어요 (로그인 안 해도 세요). 지금 조회수를 돌려줘요 */
    @Transactional
    public long viewService(long serviceId, Long userId, String address) {
        return view(Kind.SERVICE, serviceId, shop.detail(serviceId, userId).mine(), userId, address);
    }

    /** 의뢰를 열었어요. 지금 조회수를 돌려줘요 */
    @Transactional
    public long viewRequest(long requestId, long userId) {
        return view(Kind.REQUEST, requestId, requests.detail(requestId, userId).mine(), userId, null);
    }

    private long view(Kind kind, long id, boolean mine, Long userId, String address) {
        if (!mine) {
            LocalDate today = LocalDate.now(SEOUL);
            views.record(kind, id, today, viewer(secret, today, userId, address));
        }
        return views.count(kind, id);
    }

    /** 누가 봤는지: 회원이면 번호, 아니면 IP 와 날짜를 섞은 해시 (IP 를 되찾거나 다른 날과 이을 수 없게) */
    static String viewer(String secret, LocalDate day, Long userId, String address) {
        if (userId != null) {
            return "u:" + userId;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(("market-view|" + day + "|" + address).getBytes(StandardCharsets.UTF_8));
            return "a:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("조회 기록 해시를 만들 수 없어요", e);
        }
    }

    /** 매일 새벽 4시 20분, 더 안 쓰는 조회 기록 지우기 */
    @Scheduled(cron = "0 20 4 * * *", zone = "Asia/Seoul")
    @Transactional
    public void deleteOld() {
        views.deleteBefore(LocalDate.now(SEOUL).minusDays(KEEP_DAYS));
    }
}
