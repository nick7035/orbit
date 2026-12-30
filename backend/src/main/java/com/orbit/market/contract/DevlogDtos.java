package com.orbit.market.contract;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.orbit.market.contract.ContractDtos.Role;

/** 외주의 지금 상황(devlogs) · 의뢰인 공개 동의 · 포트폴리오의 실제로 맡은 일에서 주고받는 모양 */
public final class DevlogDtos {

    private DevlogDtos() {
    }

    /** 외부 링크 (노션·피그마·GitHub 등). label 은 비우면 주소를 보여 줘요 */
    public record Link(String label, String url) {}

    /**
     * 진행 일지 한 편. status: DRAFT(작업자만 봐요) / SHARED(의뢰인에게 공유).
     * 의뢰인에게는 SHARED 만 가요. readAt = 의뢰인이 처음 읽은 때
     */
    public record Devlog(long id, long contractId, long authorId, String authorName, LocalDate periodStart,
                         LocalDate periodEnd, String title, String body, String nextPlan, String question,
                         List<String> photos, List<Link> links, boolean aiDrafted, String status,
                         OffsetDateTime sharedAt, OffsetDateTime readAt, String answer, OffsetDateTime answeredAt,
                         OffsetDateTime createdAt, OffsetDateTime updatedAt) {}

    /** 쓰기·고치기 (초안과, 작업 중인 단계에 마지막으로 올린 것) */
    public record DevlogForm(LocalDate periodStart, LocalDate periodEnd, String title, String body, String nextPlan,
                             String question, List<String> photos, List<Link> links) {}

    /** AI 초안 기간. 비우면 지난 일지 다음 날(없으면 작업 시작일) ~ 오늘 */
    public record DraftForm(LocalDate periodStart, LocalDate periodEnd) {}

    /**
     * 외주 화면의 진행 일지 탭: 내 역할 · 공개 동의 · 일지 목록 (의뢰인에게는 공유한 것만).
     * lastSharedAt = 마지막으로 공유한 일지
     */
    public record DevlogPage(Role role, String disclosure, OffsetDateTime disclosureAt, boolean canWrite,
                             int unread, List<Devlog> items, OffsetDateTime lastSharedAt) {}

    /** 의뢰인 공개 동의: NONE 공개 안 함 / RESULT 마지막 사진만. 예전 값 PROCESS(과정까지)는 RESULT 로 봐요 */
    public record DisclosureForm(String disclosure) {}

    public record AnswerForm(String answer) {}

    // ── 끝난 외주 사례 (작업자 프로필의 포트폴리오) ──────────────────

    /** 프로필에 보이는 사례 카드. 의뢰인 이름·금액은 넣지 않아요 */
    public record CaseCard(long contractId, String title, String category, String disclosure, LocalDate startedOn,
                           LocalDate completedOn, int devlogCount, Integer rating, String coverUrl) {}

    /** sharedDevlogs: 이 프로필이 의뢰인에게 공유한 진행 일지 수 ("진행 일지 꾸준히" 표시에 써요) */
    public record CaseList(int sharedDevlogs, List<CaseCard> cases) {}

    public record CaseReview(int rating, String content, String reply, OffsetDateTime createdAt) {}

    /** 사례 화면. 마지막으로 올린 사진만 photos 로 보여요. 주고받은 글은 넣지 않아요 */
    public record CasePage(long contractId, String title, String category, String disclosure, long profileId,
                           String profileName, String ownerType, String avatarUrl, LocalDate startedOn,
                           LocalDate completedOn, int stepsApproved, int stepsTotal,
                           List<String> photos, CaseReview review) {}
}
