package com.orbit.contribution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.contribution.ContributionDtos.Activity;
import com.orbit.contribution.ContributionDtos.Kind;
import com.orbit.contribution.ContributionDtos.MemberContribution;
import com.orbit.team.TeamAccess;

/** 기여도 점수 규칙 확인 (DB 없이 돌아가요) */
class ContributionServiceTest {

    static final long TEAM = 1L, ME = 10L, MATE = 11L, IDLE = 12L, LEFT = 99L;
    static final LocalDate TODAY = LocalDate.of(2026, 11, 25); // 수요일
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    ContributionRepository repo;
    FileReviewTable fileTable;
    TeamAccess teamAccess;
    ContributionService service;

    @BeforeEach
    void setUp() {
        repo = mock(ContributionRepository.class);
        fileTable = mock(FileReviewTable.class);
        teamAccess = mock(TeamAccess.class);
        service = new ContributionService(repo, fileTable, teamAccess, () -> TODAY);
        when(fileTable.ready()).thenReturn(true);
        when(repo.findTeam(TEAM)).thenReturn(Optional.of(new ContributionDtos.TeamInfo(TEAM, "오르빗")));
        when(repo.members(TEAM)).thenReturn(List.of(
                new ContributionDtos.Member(IDLE, "가만이"),
                new ContributionDtos.Member(ME, "나"),
                new ContributionDtos.Member(MATE, "동료")));
    }

    static OffsetDateTime at(LocalDate day, int hour) {
        return day.atTime(hour, 0).atZone(SEOUL).toOffsetDateTime();
    }

    static Activity done(long user, long task, OffsetDateTime at) {
        return done(user, task, at, null);
    }

    /** onTime: 기한 안이면 true, 넘겼으면 false, 기한 없으면 null */
    static Activity done(long user, long task, OffsetDateTime at, Boolean onTime) {
        return new Activity(Kind.TASK_DONE, user, at, task, (int) task, "카드" + task, null, null, null, onTime, null, null);
    }

    static Activity created(long user, long task, OffsetDateTime at) {
        return new Activity(Kind.TASK_CREATED, user, at, task, (int) task, "카드" + task, null, null, null, null, null, null);
    }

    static Activity file(long user, long file, OffsetDateTime at) {
        return new Activity(Kind.FILE, user, at, null, null, null, file, "파일" + file, null, null, null, null);
    }

    /** reviewer 가 assignee 의 카드를 승인 */
    static Activity review(long reviewer, long assignee, long task, OffsetDateTime at) {
        return new Activity(Kind.REVIEW, reviewer, at, task, (int) task, "카드" + task, null, null, assignee, null, null, null);
    }

    static Activity meeting(long user, long id, OffsetDateTime at) {
        return new Activity(Kind.MEETING, user, at, null, null, null, null, null, null, null, id, "회의" + id);
    }

    static Activity commit(long user, long id, OffsetDateTime at) {
        return new Activity(Kind.CODE, user, at, null, null, null, null, null, null, null, id, "커밋" + id);
    }

    void activities(Activity... list) {
        when(repo.activities(eq(TEAM), any(), anyBoolean())).thenReturn(List.of(list));
    }

    @Test
    void 점수표는_업무완료5_업무생성1_파일3_업무검증2_회의1_커밋2_이고_대화는_없다() {
        assertThat(ContributionService.WEIGHTS).isEqualTo(new ContributionDtos.Weights(5, 1, 3, 2, 1, 2, 5, 6));
        assertThat(Kind.values()).containsExactly(Kind.TASK_DONE, Kind.TASK_CREATED, Kind.FILE, Kind.REVIEW, Kind.MEETING, Kind.CODE);
    }

    @Test
    void 항목별로_건수와_점수를_세고_높은_순으로_줄을_세운다() {
        OffsetDateTime t = at(TODAY, 10);
        activities(
                done(ME, 1, t), done(ME, 2, t), created(ME, 3, t), file(ME, 7, t),   // 5+5+1+3 = 14
                review(MATE, ME, 1, t), review(MATE, ME, 2, t), done(MATE, 4, t)); // 2+2+5 = 9

        List<MemberContribution> members = service.contribution(TEAM, 28, ME).members();

        assertThat(members).extracting(MemberContribution::userId).containsExactly(ME, MATE, IDLE);
        MemberContribution me = members.get(0);
        assertThat(me.me()).isTrue();
        assertThat(me.score()).isEqualTo(14);
        assertThat(me.tasksDone()).isEqualTo(2);
        assertThat(me.tasksCreated()).isEqualTo(1);
        assertThat(me.files()).isEqualTo(1);
        assertThat(me.points()).isEqualTo(new ContributionDtos.Parts(10, 1, 3, 0, 0, 0));
        assertThat(members.get(1).reviews()).isEqualTo(2);
        assertThat(members.get(1).points()).isEqualTo(new ContributionDtos.Parts(5, 0, 0, 4, 0, 0));
        // 몫: 14/23 = 61%, 9/23 = 39%, 0%
        assertThat(members).extracting(MemberContribution::share).containsExactly(61, 39, 0);
    }

    @Test
    void 본인_카드를_승인하면_검증은_0점이고_건수와_완료_점수는_그대로다() {
        activities(done(ME, 1, at(TODAY, 9)), review(ME, ME, 1, at(TODAY, 9)));

        MemberContribution me = service.contribution(TEAM, 7, ME).members().get(0);

        assertThat(me.reviews()).isEqualTo(1);
        assertThat(me.points().review()).isZero();
        assertThat(me.score()).isEqualTo(5);

        ContributionDtos.ActivityItem item = service.memberDetail(TEAM, ME, 7, ME).activities().stream()
                .filter(a -> a.kind().equals("REVIEW")).findFirst().orElseThrow();
        assertThat(item.points()).isZero();
        assertThat(item.note()).isEqualTo(ContributionService.NOTE_SELF_REVIEW);
    }

    @Test
    void 업무_생성은_한_사람이_하루에_5점까지만_받고_날이_바뀌면_다시_받는다() {
        List<Activity> list = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            list.add(created(ME, 100 + i, at(TODAY.minusDays(1), 9).plusMinutes(i))); // 어제 8장 → 5점
        }
        list.add(created(ME, 200, at(TODAY, 0).plusMinutes(1)));                    // 오늘 0시 1분 → 새 날 1점
        list.add(created(MATE, 300, at(TODAY.minusDays(1), 10)));                   // 다른 사람은 따로 세요
        activities(list.toArray(Activity[]::new));

        List<MemberContribution> members = service.contribution(TEAM, 7, ME).members();

        MemberContribution me = members.stream().filter(m -> m.userId() == ME).findFirst().orElseThrow();
        assertThat(me.tasksCreated()).isEqualTo(9);
        assertThat(me.points().taskCreated()).isEqualTo(6);
        assertThat(members.stream().filter(m -> m.userId() == MATE).findFirst().orElseThrow().score()).isEqualTo(1);

        long capped = service.memberDetail(TEAM, ME, 7, ME).activities().stream()
                .filter(a -> ContributionService.NOTE_DAILY_CAP.equals(a.note())).count();
        assertThat(capped).isEqualTo(3);
    }

    @Test
    void 회의_참석은_1점_코드_커밋은_2점이고_커밋은_하루_6점까지다() {
        List<Activity> list = new ArrayList<>();
        list.add(meeting(ME, 1, at(TODAY, 9)));
        for (int i = 0; i < 5; i++) {
            list.add(commit(ME, 10 + i, at(TODAY, 10).plusMinutes(i))); // 5커밋 → 6점까지
        }
        list.add(commit(ME, 20, at(TODAY.minusDays(1), 10)));            // 어제는 따로 2점
        for (int i = 0; i < 5; i++) {
            list.add(created(ME, 100 + i, at(TODAY, 11).plusMinutes(i))); // 업무 생성 하루 제한과는 따로 세요
        }
        activities(list.toArray(Activity[]::new));

        MemberContribution me = service.contribution(TEAM, 7, ME).members().stream()
                .filter(m -> m.userId() == ME).findFirst().orElseThrow();

        assertThat(me.meetings()).isEqualTo(1);
        assertThat(me.commits()).isEqualTo(6);
        assertThat(me.points().meeting()).isEqualTo(1);
        assertThat(me.points().code()).isEqualTo(8);
        assertThat(me.points().taskCreated()).isEqualTo(5);

        ContributionDtos.MemberDetail detail = service.memberDetail(TEAM, ME, 7, ME);
        assertThat(detail.activities()).filteredOn(a -> ContributionService.NOTE_CODE_CAP.equals(a.note())).hasSize(2);
        assertThat(detail.activities()).filteredOn(a -> a.kind().equals("MEETING")).singleElement()
                .satisfies(a -> assertThat(a.refTitle()).isEqualTo("회의1"));
    }

    @Test
    void 하루_제한은_한국_날짜로_나눈다() {
        // 한국 시각 23시와 다음 날 1시는 다른 날 (UTC 로는 같은 날)
        List<Activity> list = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            list.add(created(ME, 10 + i, at(TODAY.minusDays(1), 23).plusMinutes(i)));
        }
        for (int i = 0; i < 5; i++) {
            list.add(created(ME, 20 + i, at(TODAY, 1).plusMinutes(i)));
        }
        List<ContributionDtos.Scored> scored = ContributionService.score(list);

        assertThat(scored).extracting(ContributionDtos.Scored::points).containsOnly(1);
    }

    @Test
    void 같은_일은_한_번만_잡히고_다시_열리거나_반려된_카드는_데이터에_없어서_빠진다() {
        // 저장소는 지금 상태만 줘요: 다시 연 카드는 완료가 없고, 파일은 새 버전이 있어도 한 줄이에요
        activities(done(ME, 1, at(TODAY, 9)), file(ME, 7, at(TODAY, 10)));
        assertThat(service.contribution(TEAM, 7, ME).members().get(0).score()).isEqualTo(8);

        // 카드 1 을 다시 열었어요 → 완료·검증 줄이 사라지면 점수도 사라져요
        activities(file(ME, 7, at(TODAY, 10)));
        assertThat(service.contribution(TEAM, 7, ME).members().get(0).score()).isEqualTo(3);
    }

    @Test
    void 기간은_활동이_일어난_날로_나누고_오늘을_포함해_며칠_전부터_센다() {
        // 7일 = 11/19 0시(한국)부터. 11/18 23시 활동은 빠져요
        activities(done(ME, 1, at(LocalDate.of(2026, 11, 18), 23)), done(ME, 2, at(LocalDate.of(2026, 11, 19), 0)));

        ContributionDtos.Contribution week = service.contribution(TEAM, 7, ME);

        assertThat(week.period().from()).isEqualTo(LocalDate.of(2026, 11, 19));
        assertThat(week.members().get(0).tasksDone()).isEqualTo(1);

        ContributionDtos.Contribution all = service.contribution(TEAM, 0, ME);
        assertThat(all.period().from()).isNull();
        assertThat(all.members().get(0).tasksDone()).isEqualTo(2);
        verify(repo).activities(eq(TEAM), isNull(), eq(true));
    }

    @Test
    void 짧은_기간이어도_주별_흐름_8주치를_함께_읽는다() {
        activities();
        ArgumentCaptor<OffsetDateTime> since = ArgumentCaptor.forClass(OffsetDateTime.class);

        service.contribution(TEAM, 7, ME);

        verify(repo).activities(eq(TEAM), since.capture(), eq(true));
        // 이번 주 월요일(11/23)에서 7주 전 월요일
        assertThat(since.getValue().atZoneSameInstant(SEOUL).toLocalDate()).isEqualTo(LocalDate.of(2026, 10, 5));
    }

    @Test
    void 주별_흐름은_최근_8주를_빠짐없이_채우고_점수를_더한다() {
        LocalDate thisMonday = LocalDate.of(2026, 11, 23);
        activities(
                done(ME, 1, at(thisMonday, 10)), review(ME, MATE, 2, at(thisMonday.plusDays(1), 10)), // 이번 주 7점
                file(MATE, 3, at(thisMonday.minusWeeks(2), 10)),                                       // 2주 전 3점
                done(ME, 4, at(thisMonday.minusWeeks(20), 10)));                                       // 8주 밖이면 무시

        List<ContributionDtos.WeekPoint> weeks = service.contribution(TEAM, 0, ME).weeks();

        assertThat(weeks).hasSize(8);
        assertThat(weeks.get(0).weekStart()).isEqualTo(thisMonday.minusWeeks(7));
        assertThat(weeks.get(7).weekStart()).isEqualTo(thisMonday);
        assertThat(weeks.get(7).scores()).containsEntry(ME, 7).containsEntry(MATE, 0);
        assertThat(weeks.get(5).scores()).containsEntry(MATE, 3);
        assertThat(weeks.get(1).scores()).containsEntry(ME, 0);
    }

    @Test
    void 바로_앞_같은_길이_기간과_비교할_점수를_준다() {
        // 7일 = 11/19~11/25, 앞 기간 = 11/12~11/18
        activities(
                done(ME, 1, at(LocalDate.of(2026, 11, 20), 10)),                   // 이번 5
                done(ME, 2, at(LocalDate.of(2026, 11, 13), 10)),                   // 앞 5
                review(ME, MATE, 2, at(LocalDate.of(2026, 11, 18), 23)),           // 앞 2 (끝날 밤)
                done(MATE, 3, at(LocalDate.of(2026, 11, 11), 23)),                 // 앞 기간보다 전이라 빠져요
                done(LEFT, 4, at(LocalDate.of(2026, 11, 14), 10)));                // 나간 사람은 빼요

        ContributionDtos.Contribution c = service.contribution(TEAM, 7, ME);

        assertThat(c.previous().from()).isEqualTo(LocalDate.of(2026, 11, 12));
        assertThat(c.previous().to()).isEqualTo(LocalDate.of(2026, 11, 18));
        assertThat(c.previous().total()).isEqualTo(7);
        assertThat(c.previous().points()).isEqualTo(new ContributionDtos.Parts(5, 0, 0, 2, 0, 0));
        MemberContribution me = c.members().stream().filter(m -> m.userId() == ME).findFirst().orElseThrow();
        assertThat(me.score()).isEqualTo(5);
        assertThat(me.prevScore()).isEqualTo(7);
        assertThat(c.members().stream().filter(m -> m.userId() == MATE).findFirst().orElseThrow().prevScore()).isZero();
    }

    @Test
    void 짧은_기간이면_앞_기간까지_한_번에_읽는다() {
        activities();
        ArgumentCaptor<OffsetDateTime> since = ArgumentCaptor.forClass(OffsetDateTime.class);

        service.contribution(TEAM, 28, ME); // 이번 10/29~, 앞 10/1~ (8주 흐름 10/5 보다 이르다)

        verify(repo).activities(eq(TEAM), since.capture(), eq(true));
        assertThat(since.getValue().atZoneSameInstant(SEOUL).toLocalDate()).isEqualTo(LocalDate.of(2026, 10, 1));
    }

    @Test
    void 전체_기간이면_비교하지_않는다() {
        activities(done(ME, 1, at(TODAY, 9)));

        ContributionDtos.Contribution c = service.contribution(TEAM, 0, ME);

        assertThat(c.previous()).isNull();
        assertThat(c.members()).allSatisfy(m -> assertThat(m.prevScore()).isNull());
    }

    @Test
    void 기한_준수는_기한이_있던_완료_카드만_세고_점수는_그대로다() {
        activities(
                done(ME, 1, at(TODAY, 9), true),
                done(ME, 2, at(TODAY, 9), false),
                done(ME, 3, at(TODAY, 9), null),   // 기한 없음: 세지 않아요
                done(MATE, 4, at(TODAY, 9), true));

        MemberContribution me = service.contribution(TEAM, 7, ME).members().stream()
                .filter(m -> m.userId() == ME).findFirst().orElseThrow();

        assertThat(me.dueDone()).isEqualTo(2);
        assertThat(me.onTime()).isEqualTo(1);
        assertThat(me.score()).isEqualTo(15); // 늦어도 완료 점수는 그대로

        ContributionDtos.MemberDetail detail = service.memberDetail(TEAM, ME, 7, ME);
        assertThat(detail.dueDone()).isEqualTo(2);
        assertThat(detail.onTime()).isEqualTo(1);
        assertThat(detail.activities()).extracting(ContributionDtos.ActivityItem::onTime).contains(true, false, null);
    }

    @Test
    void 팀을_나간_사람의_활동은_세지_않는다() {
        activities(done(LEFT, 1, at(TODAY, 9)), done(ME, 2, at(TODAY, 9)));

        List<MemberContribution> members = service.contribution(TEAM, 7, ME).members();

        assertThat(members).extracting(MemberContribution::userId).doesNotContain(LEFT);
        assertThat(members.get(0).share()).isEqualTo(100);
    }

    @Test
    void 파일_검토_표가_없으면_파일만_빼고_나머지는_그대로_계산한다() {
        when(fileTable.ready()).thenReturn(false);
        activities(done(ME, 1, at(TODAY, 9)));

        ContributionDtos.Contribution c = service.contribution(TEAM, 7, ME);

        assertThat(c.fileReviewReady()).isFalse();
        assertThat(c.members().get(0).score()).isEqualTo(5);
        verify(repo).activities(eq(TEAM), any(), eq(false));
    }

    @Test
    void 팀원_상세는_최근_활동부터_보여_주고_검증이면_카드_담당자_이름을_준다() {
        activities(done(MATE, 1, at(TODAY.minusDays(2), 9)), review(ME, MATE, 1, at(TODAY.minusDays(2), 9)),
                created(ME, 5, at(TODAY, 9)));

        ContributionDtos.MemberDetail detail = service.memberDetail(TEAM, ME, 28, ME);

        assertThat(detail.counts()).isEqualTo(new ContributionDtos.Parts(0, 1, 0, 1, 0, 0));
        assertThat(detail.points()).isEqualTo(new ContributionDtos.Parts(0, 1, 0, 2, 0, 0));
        assertThat(detail.score()).isEqualTo(3);
        assertThat(detail.share()).isEqualTo(38); // 3 / 8
        assertThat(detail.activities()).extracting(ContributionDtos.ActivityItem::kind)
                .containsExactly("TASK_CREATED", "REVIEW");
        assertThat(detail.activities().get(1).counterpartName()).isEqualTo("동료");
        assertThat(detail.activities().get(1).taskId()).isEqualTo(1L);
    }

    @Test
    void 팀원이_아닌_사람의_상세는_404() {
        activities();
        assertThatThrownBy(() -> service.memberDetail(TEAM, LEFT, 28, ME))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.TEAM_MEMBER_NOT_FOUND);
    }

    @Test
    void 아무도_활동하지_않았으면_몫은_모두_0() {
        activities();

        assertThat(service.contribution(TEAM, 7, ME).members()).extracting(MemberContribution::share).containsOnly(0);
    }

    @Test
    void 팀원이_아니면_볼_수_없다() {
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(TEAM, LEFT);

        assertThatThrownBy(() -> service.contribution(TEAM, 28, LEFT)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.memberDetail(TEAM, ME, 28, LEFT)).isInstanceOf(BusinessException.class);
        verify(repo, never()).activities(anyLong(), any(), anyBoolean());
    }

    @Test
    void 기간이_음수면_400() {
        assertThatThrownBy(() -> service.contribution(TEAM, -1, ME))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
    }
}
