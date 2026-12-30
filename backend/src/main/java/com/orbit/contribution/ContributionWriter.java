package com.orbit.contribution;

import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

import org.springframework.stereotype.Service;

import com.orbit.ai.AiClient;
import com.orbit.ai.AiRateLimiter;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.contribution.ContributionDtos.ActivityItem;
import com.orbit.contribution.ContributionDtos.AiWorkItem;
import com.orbit.contribution.ContributionDtos.AiWriteRequest;
import com.orbit.contribution.ContributionDtos.AiWritten;
import com.orbit.contribution.ContributionDtos.Kind;
import com.orbit.contribution.ContributionDtos.MemberDetail;
import com.orbit.contribution.ContributionDtos.Written;
import com.orbit.contribution.ContributionDtos.WrittenSection;

/**
 * 내가 한 일을 제출용·포트폴리오용 글로 정리해요 (기여도 화면의 버튼을 누를 때만).
 * 본인 것만 만들 수 있어요: 다른 사람 id 를 받지 않아요. 점수·순위·다른 팀원 이름은 AI 에게 보내지 않아요.
 * 결과는 저장하지 않아요. 사람이 화면에서 고친 뒤 복사하거나 내려받아요.
 */
@Service
public class ContributionWriter {

    static final int PER_HOUR = 10;
    /** AI 서버 ContributionWriteRequest 의 목록 상한과 같아요 */
    static final int MAX_ITEMS = 150;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ContributionService contributions;
    private final AiRateLimiter limiter;
    private final AiClient ai;

    public ContributionWriter(ContributionService contributions, AiRateLimiter limiter, AiClient ai) {
        this.contributions = contributions;
        this.limiter = limiter;
        this.ai = ai;
    }

    /** AI 를 기다리는 동안 DB 연결을 잡고 있지 않게 트랜잭션을 걸지 않아요 */
    public Written write(Long teamId, ContributionDtos.WriteRequest request, Long userId) {
        MemberDetail mine = contributions.memberDetail(teamId, userId, request.days(), userId);
        // 내 카드를 내가 승인한 기록은 "팀원 업무 검토" 가 아니라서 빼요
        List<ActivityItem> all = mine.activities().stream().filter(a -> title(a) != null)
                .filter(a -> !ContributionService.NOTE_SELF_REVIEW.equals(a.note())).toList();
        if (all.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_NOTHING_TO_READ, "이 기간에는 글로 정리할 활동이 없어요. 기간을 늘려 보세요");
        }
        List<ActivityItem> used = all.stream().limit(MAX_ITEMS).toList(); // 최근 것부터예요
        limiter.check("contribution-write", userId, PER_HOUR);

        AiWritten written = ai.postQuick("/contribution/write", new AiWriteRequest(contributions.teamName(teamId),
                mine.period().from() == null ? "팀을 만든 날부터 오늘까지" : mine.period().from() + " 부터 오늘까지",
                request.style(),
                IntStream.range(0, used.size()).mapToObj(i -> new AiWorkItem(i + 1, label(used.get(i)),
                        title(used.get(i)), used.get(i).at().atZoneSameInstant(SEOUL).toLocalDate())).toList()),
                AiWritten.class);

        // 근거(내 활동)가 하나도 없는 글은 버려요
        List<WrittenSection> sections = written == null || written.sections() == null ? List.of()
                : written.sections().stream()
                        .map(s -> new WrittenSection(s.title(), s.body(), s.items() == null ? List.of()
                                : s.items().stream().filter(Objects::nonNull).filter(n -> n >= 1 && n <= used.size()).distinct()
                                        .map(n -> used.get(n - 1)).toList()))
                        .filter(s -> !s.sources().isEmpty()).toList();
        if (sections.isEmpty()) {
            throw new BusinessException(ErrorCode.AI_FAILED, "AI 가 글을 만들지 못했어요. 잠시 후 다시 시도해 주세요");
        }
        return new Written(sections, used.size(), mine.truncated() || all.size() > used.size());
    }

    private static String label(ActivityItem a) {
        return switch (Kind.valueOf(a.kind())) {
            case TASK_DONE -> "업무 완료";
            case TASK_CREATED -> "할 일 만들기";
            case FILE -> "파일 기여";
            case REVIEW -> "팀원 업무 검토";
            case MEETING -> "회의 참석";
            case CODE -> "코드 커밋";
        };
    }

    private static String title(ActivityItem a) {
        String title = switch (Kind.valueOf(a.kind())) {
            case FILE -> a.taskTitle() == null ? a.fileName() : a.fileName() + " (관련 할 일: " + a.taskTitle() + ")";
            case MEETING, CODE -> a.refTitle();
            default -> a.taskTitle();
        };
        return title == null || title.isBlank() ? null : title;
    }
}
