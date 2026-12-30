package com.orbit.market.request;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.market.common.MarketAccess.ProfileBrief;
import com.orbit.market.common.MilestonePlan.Step;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 공개 의뢰 · 지원 주고받는 모양 (마켓 B) */
public final class RequestDtos {

    private RequestDtos() {
    }

    // ── 의뢰 ─────────────────────────────────────────────

    /**
     * 의뢰 올리기·고치기.
     *
     * @param category         분야 (DEV_APP, DEV_WEB, DESIGN, DOC, VIDEO, MARKETING). 비우면 기타
     * @param budgetType       FIXED(budgetMin 만) / RANGE(budgetMin~budgetMax) / QUOTE(둘 다 비움)
     * @param scope            ALL / VERIFIED_ONLY / INVITED_ONLY (비우면 ALL)
     * @param inviteProfileIds INVITED_ONLY 일 때 초대할 마켓 프로필
     * @param recruitUntil     모집 마감일 (이날까지 지원을 받아요. 60일까지). 비우면 전문가를 고를 때까지 받고, 30일이 지나면 알아서 끝나요
     * @param workDays         희망 작업 기간(일): 외주가 시작된 날부터 며칠 안에 끝내길 원하는지 (비우면 협의)
     */
    public record RequestForm(
            String category,
            @NotBlank(message = "제목을 입력해 주세요") @Size(max = 200, message = "제목은 200자까지예요") String title,
            @NotBlank(message = "어떤 일인지 설명해 주세요") @Size(max = 20000, message = "설명은 20000자까지예요") String description,
            LocalDate recruitUntil,
            Integer workDays,
            List<String> deliverables,
            @NotBlank(message = "예산 방식을 골라 주세요") String budgetType,
            Integer budgetMin,
            Integer budgetMax,
            String scope,
            List<Long> inviteProfileIds,
            String coverUrl,
            // 작업자 초대: 이메일로 바로 초대해요 (지원 범위와 상관없이 그 사람 의뢰함에 들어가요)
            List<String> inviteEmails,
            // 질문에 답한 것과 쓰는 기술. 고칠 때 안 보내면(null) 전에 있던 것을 그대로 둬요
            List<BriefItem> brief,
            List<String> skills) {
    }

    /** 의뢰의 한눈에 보기 한 칸 (예: screens · 화면 수 · 4~10개). 질문은 화면이 정해요 */
    public record BriefItem(String key, String label, String value) {
    }

    /**
     * 목록 한 줄.
     *
     * @param coverUrl       대표 사진 (없으면 분야 색 표지)
     * @param contractStatus 이 의뢰로 만든 외주의 상태 (없으면 null). CANCELLED 면 의뢰를 지울 수 있어요
     */
    public record RequestSummary(
            long id,
            String title,
            String category,
            String budgetType,
            Integer budgetMin,
            Integer budgetMax,
            String scope,
            String status,
            /** 모집 마감일 */
            LocalDate recruitUntil,
            /** 의뢰인이 마감일을 정하지 않았어요 (recruitUntil 은 알아서 끝나는 날) */
            boolean recruitAuto,
            /** 희망 작업 기간(일), null 이면 협의 */
            Integer workDays,
            List<String> deliverables,
            int applicationCount,
            String clientName,
            OffsetDateTime createdAt,
            String coverUrl,
            String contractStatus,
            /** 목록 카드 한 줄 설명 (AI 요약 한 줄, 없으면 본문 앞 140자) */
            String excerpt,
            /** 누적 조회수 (같은 사람은 하루 한 번, 의뢰인 본인은 빼요) */
            long viewCount,
            /** 의뢰인 프로필 사진 (우리 서버에 올렸거나 고른 캐릭터만, 없으면 null) */
            String clientAvatarUrl,
            /** 질문에 답한 것 (한눈에 보기 표) */
            List<BriefItem> brief,
            /** 꼭 써야 하거나 지금 쓰고 있는 기술 */
            List<String> skills) {

        /** 로그인하지 않은 사람에게: 의뢰인 이름(실명일 수 있어요)과 사진을 빼요 */
        RequestSummary withoutClient() {
            return new RequestSummary(id, title, category, budgetType, budgetMin, budgetMax, scope, status, recruitUntil, recruitAuto,
                    workDays, deliverables, applicationCount, null, createdAt, coverUrl, contractStatus, excerpt, viewCount, null,
                    brief, skills);
        }
    }

    public record AttachmentView(long id, String name, long sizeBytes, String mimeType, OffsetDateTime createdAt) {
    }

    /**
     * 내 프로필로 지원할 수 있는지.
     *
     * @param reason 못 하면 이유 (화면에 그대로), 할 수 있으면 null
     * @param canEdit 이미 지원했고 결정 전이라 조건을 바꿀 수 있어요 (mine 에 지금 조건)
     */
    public record ApplyOption(ProfileBrief profile, boolean canApply, String reason,
                              Long applicationId, String applicationStatus, boolean canEdit, MyTerms mine) {
    }

    /** 내가 낸 지원 조건 (지원 조건 바꾸기 창을 채워요) */
    public record MyTerms(int price, int days, int revisions, String message, List<Step> milestones) {
    }

    /**
     * 의뢰 상세.
     *
     * @param mine      내가 올린 의뢰인지
     * @param invites   초대한 프로필 (의뢰인에게만, 아니면 빈 목록)
     * @param applyAs   내 프로필별 지원 가능 여부 (의뢰인이면 빈 목록)
     */
    public record RequestDetail(
            RequestSummary summary,
            String description,
            long clientId,
            boolean mine,
            List<AttachmentView> attachments,
            List<ProfileBrief> invites,
            List<ApplyOption> applyAs,
            Long contractId) {
    }

    // ── 지원 ─────────────────────────────────────────────

    /** 지원하기 (팀이면 팀 프로필로) */
    public record ApplicationForm(
            @NotNull(message = "어느 프로필로 견적을 보낼지 골라 주세요") Long profileId,
            @Min(value = 1000, message = "견적 금액은 1,000원 이상이에요") @Max(value = 1_000_000_000, message = "금액이 너무 커요") int price,
            @Min(value = 1, message = "작업 기간은 1일 이상이에요") @Max(value = 3650, message = "작업 기간이 너무 길어요") int days,
            @Min(value = 0, message = "무료 수정 횟수는 0 이상이에요") @Max(value = 100, message = "무료 수정 횟수가 너무 많아요") int revisions,
            @Size(max = 5000, message = "메시지는 5000자까지예요") String message,
            List<Step> milestones) {
    }

    /** 인증 지표 (market_profile_stats 에서 지원 팀 비교용으로 몇 개만) */
    public record ProfileStats(int verifiedProjects, int completedContracts, int approvedMilestones,
                               int onTimeMilestones, int reviewCount, BigDecimal avgRating) {
    }

    /** 지원 한 건 (의뢰인의 지원 팀 비교) */
    public record ApplicationView(
            long id,
            long requestId,
            ProfileBrief profile,
            ProfileStats stats,
            int price,
            int days,
            int revisions,
            String message,
            List<Step> milestones,
            String status,
            String applicantName,
            Long threadId,
            OffsetDateTime createdAt) {
    }

    /** 내가(내 프로필이) 지원한 것 */
    public record MyApplication(
            long id,
            long requestId,
            String requestTitle,
            String requestStatus,
            ProfileBrief profile,
            int price,
            int days,
            String status,
            Long contractId,
            OffsetDateTime createdAt) {
    }

    /** 초대 대상 고르기용 검색 결과 */
    public record InviteCandidate(ProfileBrief profile, int verifiedProjects) {
    }

    /**
     * 의뢰 쓸 때 보는 예산·기간 참고값 (12/17). 그 분야 것만 써요 (다른 분야 금액은 섞지 않아요).
     * 실제로 맺은 외주(취소 빼고)가 3건 이상이면 외주 금액으로, 아니면 판매 중인 서비스 가격으로 계산해요.
     *
     * @param basis      무엇으로 계산했는지: CONTRACT 외주 / SERVICE 판매 중인 서비스 / null 참고할 금액이 없음
     * @param samples    계산에 쓴 외주(또는 서비스) 수
     * @param amountLow  금액 하위 25%, amountMid 가운데값, amountHigh 상위 25% (원, basis 가 null 이면 null)
     * @param daysMid    작업 기간 가운데값 (지원·상품에 적힌 일 수)
     * @param requests   예산을 적은 의뢰 수, budgetMid 그 예산 가운데값, workDaysMid 희망 작업 기간 가운데값
     */
    public record BudgetHint(String category, String basis, int samples, Integer amountLow, Integer amountMid, Integer amountHigh,
                             Integer daysMid, int requests, Integer budgetMid, Integer workDaysMid) {
    }
}
