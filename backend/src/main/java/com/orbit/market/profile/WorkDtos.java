package com.orbit.market.profile;

import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 직접 등록 작업물 (profile_works, V39) 주고받는 모양.
 * Orbit 팀 프로젝트(portfolios)는 "✓ 인증", 작업물은 "직접 등록" 으로 화면에서 나눠 보여 줘요.
 */
public final class WorkDtos {

    private WorkDtos() {
    }

    /** 링크 입력. title 이 비면 사이트 이름(노션, 구글 드라이브 …)을 보여 줘요 */
    public record LinkForm(@Size(max = 100, message = "링크 이름은 100자까지예요") String title, String url) {
    }

    public record WorkForm(
            @NotBlank(message = "작업물 제목을 입력해 주세요") @Size(max = 200, message = "제목은 200자까지예요") String title,
            @Size(max = 5000, message = "소개는 5000자까지예요") String summary,
            String category,
            Boolean isPublic,
            Integer sortOrder,
            @Size(max = 20, message = "링크는 20개까지예요") List<@Valid LinkForm> links) {
    }

    /** kind: NOTION / DRIVE / GITHUB / FIGMA / YOUTUBE / OTHER (주소를 보고 서버가 정해요) */
    public record Link(long id, String title, String url, String kind) {
    }

    /**
     * 파일. viewUrl 은 10분짜리 서명 주소라 &lt;img&gt;·새 창 열기에 그대로 써요.
     *
     * @param viewable 이미지·PDF 면 true (브라우저에서 바로 보기), 아니면 내려받기
     */
    public record File(long id, String name, long sizeBytes, String mimeType, boolean viewable, boolean image,
                       String viewUrl, OffsetDateTime createdAt) {
    }

    /** coverUrl: 첫 이미지 파일 (없으면 null) */
    public record Work(long id, long profileId, String title, String summary, String category, boolean isPublic,
                       int sortOrder, String coverUrl, List<Link> links, List<File> files, OffsetDateTime createdAt) {
    }
}
