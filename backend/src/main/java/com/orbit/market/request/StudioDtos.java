package com.orbit.market.request;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 외주 스튜디오 의뢰함 주고받는 모양 (마켓 B) */
public final class StudioDtos {

    private StudioDtos() {
    }

    /**
     * 의뢰함 한 건.
     *
     * @param source   MARKET(마켓 지원·초대) / EXTERNAL(외부 사이트 직접 입력) / LINK / REPEAT
     * @param threadId 의뢰인과 대화방이 있으면 (MARKET 질문 보낸 뒤)
     */
    public record InboxItem(
            long id,
            long profileId,
            String source,
            Long requestId,
            String requestStatus,
            Long clientId,
            String clientName,
            String clientContact,
            String externalSite,
            String externalUrl,
            String title,
            String body,
            String category,
            Integer budgetMin,
            Integer budgetMax,
            /** 모집 마감일 (마켓 의뢰만) */
            LocalDate recruitUntil,
            /** 의뢰인이 마감일을 정하지 않았어요 (전문가를 고를 때까지) */
            boolean recruitAuto,
            /** 희망 작업 기간(일), null 이면 협의 */
            Integer workDays,
            List<String> deliverables,
            String status,
            Long quoteId,
            Long threadId,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            /** 이 프로필이 이 의뢰에 지원했으면 그 상태 (PENDING·ON_HOLD 면 "거절" 대신 "지원 취소") */
            String applicationStatus,
            /** 이 의뢰로 만든 외주와 그 상태 (없으면 null) */
            Long contractId,
            String contractStatus,
            /** 마지막으로 보낸 견적의 상태 (SENT·ACCEPTED·DECLINED…). 의뢰인이 거절해도 의뢰함은 그대로라 다시 견적을 보낼 수 있어요 */
            String quoteStatus) {
    }

    /** 질문 보내기 */
    public record QuestionForm(@NotBlank(message = "질문을 입력해 주세요") @Size(max = 5000, message = "5000자까지예요") String body) {
    }
}
