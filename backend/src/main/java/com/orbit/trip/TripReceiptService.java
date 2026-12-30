package com.orbit.trip;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.ApiException;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 영수증 사진 → 지출 초안 (여행 경비 "영수증으로 추가").
 * <ul>
 *   <li>사진은 저장하지 않아요. AI 서버(/travel/receipt)에 보내 날짜·내용·금액·항목만 받아요</li>
 *   <li>받은 값은 "지출 추가" 창을 미리 채우는 초안이에요. 저장은 사람이 확인하고 눌러요</li>
 *   <li>키가 없으면 AI 서버가 연습용(가짜) 초안을 돌려줘요 (fake=true)</li>
 * </ul>
 */
@Service
public class TripReceiptService {

    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final int PER_HOUR = 30;
    private static final Set<String> TYPES = Set.of("image/png", "image/jpeg", "image/webp");
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final TripService tripService;
    private final AiClient ai;
    private final AiRateLimiter limiter;

    public TripReceiptService(TripService tripService, AiClient ai, AiRateLimiter limiter) {
        this.tripService = tripService;
        this.ai = ai;
        this.limiter = limiter;
    }

    /** AI 서버로 보내는 모양 (ai-server/app/travel_schemas.py ReceiptRequest) */
    record AiRequest(String image, String mediaType, String today, List<String> categories) {
    }

    /** AI 서버가 주는 모양 */
    record AiReceipt(String date, String title, Long amount, String category, String model) {
    }

    /** 화면에 주는 초안. 못 읽은 칸은 null */
    public record Draft(LocalDate date, String title, Long amount, String category, boolean fake) {
    }

    public Draft read(long teamId, long userId, MultipartFile file) {
        tripService.requireTravel(teamId, userId);
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("영수증 사진을 골라 주세요");
        }
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            throw ApiException.badRequest("PNG·JPG·WEBP 사진만 읽을 수 있어요");
        }
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("영수증 사진은 5MB 까지 읽을 수 있어요");
        }
        limiter.check("trip-receipt", userId, PER_HOUR);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("사진을 읽지 못했어요. 다시 골라 주세요");
        }
        AiRequest request = new AiRequest(Base64.getEncoder().encodeToString(bytes), type,
                LocalDate.now(KST).toString(), List.copyOf(TripCodes.EXPENSE.keySet()));
        AiReceipt r = ai.postQuick("/travel/receipt", request, AiReceipt.class);
        if (r == null) {
            throw new BusinessException(ErrorCode.AI_FAILED, "영수증을 읽지 못했어요. 직접 적어 주세요");
        }
        return toDraft(r);
    }

    /** AI 답을 화면에 줄 수 있는 값으로 다듬어요 (모양이 이상한 값은 비워요) */
    static Draft toDraft(AiReceipt r) {
        LocalDate date = null;
        if (r.date() != null) {
            try {
                date = LocalDate.parse(r.date().strip());
            } catch (RuntimeException e) {
                date = null;
            }
        }
        String title = r.title() == null ? null : r.title().strip();
        if (title != null && title.length() > 100) {
            title = title.substring(0, 100);
        }
        if (title != null && title.isEmpty()) {
            title = null;
        }
        Long amount = r.amount() != null && r.amount() > 0 && r.amount() <= 1_000_000_000L ? r.amount() : null;
        String category = r.category() != null && TripCodes.EXPENSE.containsKey(r.category()) ? r.category() : null;
        return new Draft(date, title, amount, category, "fake".equals(r.model()));
    }
}
