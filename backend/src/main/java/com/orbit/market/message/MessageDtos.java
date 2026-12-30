package com.orbit.market.message;

import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.common.MilestonePlan.Step;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 마켓 대화방 · 메시지 · 맞춤 견적 주고받는 모양 (마켓 B) */
public final class MessageDtos {

    private MessageDtos() {
    }

    /**
     * 대화방 열기 (이미 있으면 그 방을 돌려줘요).
     * <ul>
     *   <li>의뢰 질문: requestId + profileId (작업자가 의뢰인에게, 또는 의뢰인이 지원 팀에게)</li>
     *   <li>서비스 문의: serviceId (의뢰인이 판매자에게)</li>
     *   <li>그냥 문의: profileId 만 (의뢰인이 작업자에게)</li>
     * </ul>
     *
     * @param body 첫 메시지 (없어도 돼요)
     */
    public record OpenThreadForm(Long profileId, Long requestId, Long serviceId,
                                 @Size(max = 5000, message = "메시지는 5000자까지예요") String body) {
    }

    public record SendForm(@NotBlank(message = "메시지를 입력해 주세요") @Size(max = 5000, message = "메시지는 5000자까지예요") String body) {
    }

    /**
     * 대화방 목록 한 줄.
     *
     * @param myRole        CLIENT(내가 의뢰인) / WORKER(내가 작업자 쪽)
     * @param counterpart   상대 이름 (의뢰인에게는 팀·작업자 이름, 작업자에게는 의뢰인 이름)
     * @param contractTitle 외주(계약) 제목. 대화방 목록 맨 위에 의뢰·서비스 제목이 없을 때 대신 보여요
     * @param unread        상대가 보낸 안 읽은 메시지 수
     */
    public record ThreadSummary(
            long id,
            String myRole,
            String counterpart,
            ProfileBrief profile,
            long clientId,
            String clientName,
            Long requestId,
            String requestTitle,
            Long serviceId,
            String serviceTitle,
            Long contractId,
            String contractTitle,
            String lastBody,
            OffsetDateTime lastAt,
            int unread,
            String contractStatus) {
    }

    /** 대화방 하나 (메시지는 따로 불러요) */
    public record ThreadDetail(ThreadSummary thread, List<QuoteView> quotes) {
    }

    /**
     * @param fromClient 의뢰인이 보낸 것인지 (화면에서 왼쪽·오른쪽 나누기용)
     * @param file       붙인 사진·영상 (없으면 null)
     */
    public record MessageView(long id, long threadId, Long senderId, String senderName, boolean fromClient,
                              String body, OffsetDateTime createdAt, OffsetDateTime readAt, Attachment file) {
    }

    /**
     * 메시지에 붙인 사진·영상.
     *
     * @param kind IMAGE / VIDEO
     * @param url  서명한 보기 주소 (몇 시간 뒤 지나요. 목록을 다시 받으면 새 주소가 와요)
     */
    public record Attachment(String kind, String name, String mime, long size, String url) {
    }

    /** 견적 보내기 (대화방·의뢰함 공통) */
    public record QuoteForm(
            @NotBlank(message = "견적 제목을 입력해 주세요") @Size(max = 200, message = "제목은 200자까지예요") String title,
            @Min(value = 1000, message = "견적 금액은 1,000원 이상이에요") @Max(value = 1_000_000_000, message = "금액이 너무 커요") int price,
            @Min(value = 1, message = "작업 기간은 1일 이상이에요") @Max(value = 3650, message = "작업 기간이 너무 길어요") int days,
            @Min(value = 0, message = "무료 수정 횟수는 0 이상이에요") @Max(value = 100, message = "무료 수정 횟수가 너무 많아요") int revisions,
            List<Step> milestones,
            @Size(max = 5000, message = "메시지는 5000자까지예요") String message,
            @Min(value = 1, message = "유효 기간은 1일 이상이에요") @Max(value = 90, message = "유효 기간은 90일까지예요") Integer validDays) {
    }

    /** @param contractId 수락해서 만들어진 계약 (있으면 진행 화면으로) */
    public record QuoteView(
            long id,
            Long threadId,
            long profileId,
            Long clientId,
            String title,
            int price,
            int days,
            int revisions,
            List<Step> milestones,
            String message,
            String status,
            OffsetDateTime expiresAt,
            OffsetDateTime createdAt,
            Long contractId) {
    }

    /** 실시간 이벤트 (/user/queue/market). type: MESSAGE / READ / QUOTE / INQUIRY(문의·답변이 와서 숫자를 다시 셀 때) / NOTICE(관리자 안내 창) */
    public record MarketEvent(String type, long threadId, MessageView message) {
    }
}
