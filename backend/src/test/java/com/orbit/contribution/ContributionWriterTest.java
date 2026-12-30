package com.orbit.contribution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.contribution.ContributionDtos.ActivityItem;
import com.orbit.contribution.ContributionDtos.AiSection;
import com.orbit.contribution.ContributionDtos.AiWriteRequest;
import com.orbit.contribution.ContributionDtos.AiWritten;
import com.orbit.contribution.ContributionDtos.WriteRequest;
import com.orbit.contribution.ContributionDtos.WriteStyle;

/** 내가 한 일 글로 정리 (DB·AI 없이 돌아가요) */
class ContributionWriterTest {

    static final long TEAM = 1L, ME = 10L;

    final ContributionService contributions = mock(ContributionService.class);
    final AiRateLimiter limiter = mock(AiRateLimiter.class);
    final AiClient ai = mock(AiClient.class);
    final ContributionWriter writer = new ContributionWriter(contributions, limiter, ai);

    static ActivityItem done(String title) {
        // 한국 시간으로는 11월 18일이에요
        return new ActivityItem("TASK_DONE", OffsetDateTime.parse("2026-11-17T16:00:00Z"), 5, null, 3L, 3, title,
                null, null, "다른 팀원", null, null, false);
    }

    void mine(ActivityItem... items) {
        when(contributions.memberDetail(TEAM, ME, 28, ME)).thenReturn(new ContributionDtos.MemberDetail(ME, "나", true,
                new ContributionDtos.Period(28, LocalDate.of(2026, 11, 1)), ContributionService.WEIGHTS, true,
                null, null, 5, 1, 0, 100, List.of(items), false));
    }

    @Test
    void 내_활동만_점수와_남의_이름_없이_보내고_근거를_붙여_돌려준다() {
        mine(done("로그인 화면"), done("가입 화면"));
        when(ai.postQuick(any(), any(), eq(AiWritten.class))).thenReturn(new AiWritten(List.of(
                new AiSection("화면", "화면을 만들었습니다.", List.of(2, 2, 9)),
                new AiSection("지어낸 일", "상을 받았습니다.", List.of(9)))));

        var written = writer.write(TEAM, new WriteRequest(28, WriteStyle.PORTFOLIO), ME);

        assertThat(written.sections()).singleElement().satisfies(s -> {
            assertThat(s.title()).isEqualTo("화면");
            assertThat(s.sources()).extracting(ActivityItem::taskTitle).containsExactly("가입 화면");
        });
        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(ai).postQuick(eq("/contribution/write"), sent.capture(), eq(AiWritten.class));
        AiWriteRequest request = (AiWriteRequest) sent.getValue();
        assertThat(request.items().getFirst()).isEqualTo(
                new ContributionDtos.AiWorkItem(1, "업무 완료", "로그인 화면", LocalDate.of(2026, 11, 18)));
        verify(limiter).check("contribution-write", ME, ContributionWriter.PER_HOUR);
    }

    @Test
    void 내_카드를_내가_승인한_기록은_팀원_업무_검토로_보내지_않는다() {
        mine(new ActivityItem("REVIEW", OffsetDateTime.parse("2026-11-17T16:00:00Z"), 0,
                ContributionService.NOTE_SELF_REVIEW, 3L, 3, "로그인 화면", null, null, "나", null, null, null));

        assertThatThrownBy(() -> writer.write(TEAM, new WriteRequest(28, WriteStyle.SUBMIT), ME))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_NOTHING_TO_READ);
    }

    @Test
    void 활동이_없으면_AI_를_부르지_않는다() {
        mine();

        assertThatThrownBy(() -> writer.write(TEAM, new WriteRequest(28, WriteStyle.SUBMIT), ME))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_NOTHING_TO_READ);
        verify(limiter, never()).check(any(), eq(ME), eq(ContributionWriter.PER_HOUR));
        verify(ai, never()).postQuick(any(), any(), any());
    }

    @Test
    void 근거_있는_글이_하나도_없으면_실패로_알려_준다() {
        mine(done("로그인 화면"));
        when(ai.postQuick(any(), any(), eq(AiWritten.class))).thenReturn(new AiWritten(List.of(
                new AiSection("지어낸 일", "상을 받았습니다.", List.of(9)))));

        assertThatThrownBy(() -> writer.write(TEAM, new WriteRequest(28, WriteStyle.SUBMIT), ME))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_FAILED);
    }
}
