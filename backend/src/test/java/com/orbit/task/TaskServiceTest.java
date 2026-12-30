package com.orbit.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.notification.TaskNotifier;
import com.orbit.team.TeamAccess;
import com.orbit.team.TeamMember;
import com.orbit.team.TeamRepository;

/** 할 일 보드 규칙: 배정 → 시작 → 제출 → 검토(승인·반려) → 완료 (DB 없이 돌아가요) */
class TaskServiceTest {

    static final long TEAM = 1L;
    static final long SUBMISSION = 900L;
    static final long LEADER = 10L, MANAGER = 11L, MEMBER = 20L, OTHER = 30L;

    static final TaskDtos.Column TODO = new TaskDtos.Column(100L, "할 일", 1, false, TaskStage.TODO);
    static final TaskDtos.Column DOING = new TaskDtos.Column(101L, "진행 중", 2, false, TaskStage.IN_PROGRESS);
    static final TaskDtos.Column REVIEW = new TaskDtos.Column(102L, "검토 중", 3, false, TaskStage.REVIEW);
    static final TaskDtos.Column DONE = new TaskDtos.Column(103L, "완료", 4, true, TaskStage.DONE);

    TaskRepository repo;
    TeamAccess teamAccess;
    TeamRepository teams;
    TaskNotifier notifier;
    TaskService service;

    @BeforeEach
    void setUp() {
        repo = mock(TaskRepository.class);
        teamAccess = mock(TeamAccess.class);
        notifier = mock(TaskNotifier.class);
        teams = mock(TeamRepository.class);
        service = new TaskService(repo, teamAccess, notifier, teams);

        when(teamAccess.requireMember(TEAM, LEADER)).thenReturn(member(LEADER, TeamMember.LEADER));
        when(teamAccess.requireMember(TEAM, MANAGER)).thenReturn(member(MANAGER, TeamMember.MANAGER));
        when(teamAccess.requireMember(TEAM, MEMBER)).thenReturn(member(MEMBER, TeamMember.MEMBER));
        when(teamAccess.requireMember(TEAM, OTHER)).thenReturn(member(OTHER, TeamMember.MEMBER));
        for (TaskDtos.Column c : List.of(TODO, DOING, REVIEW, DONE)) {
            when(repo.findColumn(TEAM, c.stage())).thenReturn(Optional.of(c));
        }
        when(repo.findReviewerIds(TEAM)).thenReturn(List.of(LEADER, MANAGER));
        when(repo.holdMember(eq(TEAM), anyLong())).thenReturn(true);
    }

    static TeamMember member(long userId, String role) {
        TeamMember m = TeamMember.newMember(TEAM, userId);
        m.changeRole(role);
        return m;
    }

    /** 카드 #7 (id 55). 만든 사람은 팀장 */
    static TaskDtos.Task task(TaskDtos.Column column, Long assigneeId) {
        return task(column, assigneeId, LEADER);
    }

    /** createdBy 가 팀원이면 제안한 카드로 봐요 */
    static TaskDtos.Task task(TaskDtos.Column column, Long assigneeId, long createdBy) {
        return new TaskDtos.Task(55L, 7, "로그인 화면", null, column.id(), 0, assigneeId, null, null, false,
                createdBy, null, null, column.stage(), null, null, 0, TaskPriority.NONE, null, List.of(), 0, 0, 0, 0, null,
                createdBy == MEMBER, column.stage() == TaskStage.REVIEW ? SUBMISSION : null);
    }

    void given(TaskDtos.Task task) {
        when(repo.findTask(TEAM, 55L)).thenReturn(Optional.of(task));
    }

    static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }

    // ── 만들기·고치기·지우기 ──────────────────────────────

    @Test
    void 담당자를_정해_만들면_바로_진행_중_칸에_들어간다() {
        when(repo.takeNextTaskNumber(TEAM)).thenReturn(Optional.of(7));
        when(repo.nextPosition(DOING.id())).thenReturn(3);
        when(repo.insertTask(eq(TEAM), eq(7), eq(DOING.id()), eq(3), eq("로그인 화면"), isNull(), eq(MEMBER), isNull(),
                eq(LEADER))).thenReturn(55L);
        given(task(DOING, MEMBER));

        service.create(TEAM, new TaskDtos.CreateRequest("  로그인 화면 ", "  ", MEMBER, null), LEADER);

        verify(repo).insertEvent(55L, LEADER, "ASSIGNED", MEMBER, null, null);
        verify(notifier).created(55L, MEMBER, LEADER);
    }

    @Test
    void 팀원은_담당자_없이_제안만_할_수_있다() {
        when(repo.takeNextTaskNumber(TEAM)).thenReturn(Optional.of(8));
        when(repo.insertTask(anyLong(), anyInt(), anyLong(), anyInt(), any(), any(), any(), any(), anyLong()))
                .thenReturn(55L);
        given(task(TODO, null, MEMBER));

        service.create(TEAM, new TaskDtos.CreateRequest("발표 자료", null, null, null), MEMBER);
        verify(repo).insertEvent(55L, MEMBER, "CREATED", null, "제안", null);

        assertError(() -> service.create(TEAM, new TaskDtos.CreateRequest("발표 자료", null, MEMBER, null), MEMBER),
                ErrorCode.TASK_MANAGER_ONLY);
    }

    @Test
    void 팀원이_아니면_아무것도_하지_않는다() {
        doThrow(new BusinessException(ErrorCode.NOT_TEAM_MEMBER)).when(teamAccess).requireMember(TEAM, 99L);

        assertThatThrownBy(() -> service.create(TEAM, new TaskDtos.CreateRequest("제목", null, null, null), 99L))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.board(TEAM, 99L)).isInstanceOf(BusinessException.class);
        verify(repo, never()).takeNextTaskNumber(anyLong());
        verify(repo, never()).findTasks(anyLong());
    }

    @Test
    void 팀원이_아닌_사람은_담당자로_정할_수_없다() {
        when(repo.holdMember(TEAM, 99L)).thenReturn(false);
        given(task(TODO, null));

        assertError(() -> service.update(TEAM, 55L, new TaskDtos.UpdateRequest("제목", null, 99L, null), LEADER),
                ErrorCode.ASSIGNEE_NOT_TEAM_MEMBER);
        assertError(() -> service.create(TEAM, new TaskDtos.CreateRequest("제목", null, 99L, null), LEADER),
                ErrorCode.ASSIGNEE_NOT_TEAM_MEMBER);
        verify(repo, never()).updateTask(anyLong(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void 팀원은_배정된_카드를_고치거나_지울_수_없다() {
        given(task(DOING, MEMBER));

        assertError(() -> service.update(TEAM, 55L, new TaskDtos.UpdateRequest("제목", null, MEMBER, null), MEMBER),
                ErrorCode.TASK_MANAGER_ONLY);
        assertError(() -> service.delete(TEAM, 55L, MEMBER), ErrorCode.TASK_MANAGER_ONLY);
        verify(repo, never()).deleteTask(anyLong(), anyLong());
    }

    @Test
    void 내가_제안한_카드는_배정_전까지_고치고_지울_수_있지만_담당자는_못_정한다() {
        given(task(TODO, null, MEMBER));
        when(repo.updateTask(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(repo.deleteTask(TEAM, 55L)).thenReturn(1);

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("발표 자료 (수정)", null, null, null), MEMBER);
        service.delete(TEAM, 55L, MEMBER);
        assertError(() -> service.update(TEAM, 55L, new TaskDtos.UpdateRequest("제목", null, MEMBER, null), MEMBER),
                ErrorCode.TASK_MANAGER_ONLY);
    }

    @Test
    void 검토_중에_담당자를_바꾸면_새_담당자의_진행_중으로_가고_기록이_남는다() {
        given(task(REVIEW, MEMBER));
        when(repo.updateTask(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("로그인 화면", null, OTHER, null), MANAGER);

        verify(repo).moveForAssignee(TEAM, 55L, DOING.id());
        verify(repo).insertEvent(55L, MANAGER, "ASSIGNED", OTHER, null, null);
        verify(notifier).updated(55L, MEMBER, OTHER, false, MANAGER);
    }

    @Test
    void 담당자를_비워도_할_일_칸으로_돌아간다() {
        given(task(DOING, MEMBER));
        when(repo.updateTask(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("로그인 화면", null, null, null), LEADER);

        verify(repo).moveForAssignee(TEAM, 55L, TODO.id());
        verify(repo).insertEvent(55L, LEADER, "UNASSIGNED", MEMBER, null, null);
    }

    @Test
    void 팀장_관리자가_할_일_칸에서_배정하면_진행_중으로_가고_알림이_간다() {
        given(task(TODO, null));

        service.assign(TEAM, 55L, MEMBER, MANAGER);

        verify(repo).assign(TEAM, 55L, MEMBER);
        verify(repo).moveForAssignee(TEAM, 55L, DOING.id());
        verify(repo).insertEvent(55L, MANAGER, "ASSIGNED", MEMBER, null, null);
        verify(notifier).updated(55L, null, MEMBER, false, MANAGER);
    }

    @Test
    void 팀원은_담당자를_못_정하고_완료된_일은_못_바꾼다() {
        given(task(TODO, null));
        assertError(() -> service.assign(TEAM, 55L, MEMBER, MEMBER), ErrorCode.TASK_MANAGER_ONLY);

        given(task(DONE, MEMBER));
        assertError(() -> service.assign(TEAM, 55L, OTHER, LEADER), ErrorCode.TASK_WRONG_STAGE);
        verify(repo, never()).assign(anyLong(), anyLong(), any());
    }

    @Test
    void 같은_담당자면_아무것도_안_한다() {
        given(task(DOING, MEMBER));

        service.assign(TEAM, 55L, MEMBER, LEADER);

        verify(repo, never()).assign(anyLong(), anyLong(), any());
        verify(repo, never()).moveForAssignee(anyLong(), anyLong(), anyLong());
    }

    @Test
    void 팀장은_우선순위_라벨_날짜를_정하고_라벨은_다듬어서_저장한다() {
        given(task(DOING, MEMBER));
        LocalDate start = LocalDate.of(2026, 12, 1), due = LocalDate.of(2026, 12, 5);
        when(repo.updateProperties(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.updateProperties(TEAM, 55L, new TaskDtos.PropertiesRequest(TaskPriority.HIGH,
                List.of(" 자료조사 ", "", "자료조사", "발표"), start, due), LEADER);

        verify(repo).updateProperties(TEAM, 55L, TaskPriority.HIGH, start, due, List.of("자료조사", "발표"));
        verify(notifier).updated(55L, MEMBER, MEMBER, true, LEADER);
    }

    @Test
    void 시작일이_마감일보다_늦으면_막고_팀원은_속성을_못_바꾼다() {
        given(task(DOING, MEMBER));
        assertError(() -> service.updateProperties(TEAM, 55L, new TaskDtos.PropertiesRequest(null, null,
                LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 5)), LEADER), ErrorCode.TASK_BAD_DATES);
        assertError(() -> service.updateProperties(TEAM, 55L, new TaskDtos.PropertiesRequest(TaskPriority.LOW, null,
                null, null), MEMBER), ErrorCode.TASK_MANAGER_ONLY);
        verify(repo, never()).updateProperties(anyLong(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void 제목만_고치면_단계는_그대로다() {
        given(task(DOING, MEMBER));
        when(repo.updateTask(TEAM, 55L, "새 제목", null, MEMBER, null)).thenReturn(1);

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("  새 제목 ", "   ", MEMBER, null), LEADER);

        verify(repo, never()).moveForAssignee(anyLong(), anyLong(), anyLong());
    }

    @Test
    void 없는_카드는_TASK_NOT_FOUND() {
        when(repo.findTask(TEAM, 404L)).thenReturn(Optional.empty());

        assertError(() -> service.get(TEAM, 404L, LEADER), ErrorCode.TASK_NOT_FOUND);
        assertError(() -> service.delete(TEAM, 404L, LEADER), ErrorCode.TASK_NOT_FOUND);
        assertError(() -> service.start(TEAM, 404L, MEMBER), ErrorCode.TASK_NOT_FOUND);
    }

    // ── 시작·제출·취소 (담당자) ──────────────────────────────

    @Test
    void 담당자만_시작할_수_있다() {
        given(task(TODO, MEMBER));
        when(repo.start(TEAM, 55L, TODO.id(), DOING.id())).thenReturn(1);

        service.start(TEAM, 55L, MEMBER);
        verify(repo).insertEvent(55L, MEMBER, "STARTED", null, null, null);

        assertError(() -> service.start(TEAM, 55L, OTHER), ErrorCode.TASK_ASSIGNEE_ONLY);
        assertError(() -> service.start(TEAM, 55L, LEADER), ErrorCode.TASK_ASSIGNEE_ONLY);
    }

    @Test
    void 제출하면_검토_중으로_가고_한_일_파일_브랜치_링크를_남기고_팀장_관리자에게_알린다() {
        given(task(DOING, MEMBER));
        when(repo.submit(TEAM, 55L, DOING.id(), REVIEW.id())).thenReturn(1);
        when(repo.countTeamFiles(TEAM, List.of(12L, 13L))).thenReturn(2);
        when(repo.insertEvent(eq(55L), eq(MEMBER), eq("SUBMITTED"), isNull(), any(), any(), any())).thenReturn(900L);

        service.submit(TEAM, 55L, new TaskDtos.SubmitRequest(" 자료 조사해서 엑셀로 정리했어요 ", List.of(12L, 13L, 12L),
                " feature/login ", List.of(" https://github.com/t/r/pull/1 ", "", "/teams/1/cloud")), MEMBER);

        verify(repo).insertEvent(55L, MEMBER, "SUBMITTED", null, "자료 조사해서 엑셀로 정리했어요",
                List.of("https://github.com/t/r/pull/1", "/teams/1/cloud"), "feature/login");
        verify(repo).attachFiles(900L, List.of(12L, 13L));
        verify(notifier).submitted(55L, MEMBER, List.of(LEADER, MANAGER));
    }

    @Test
    void 다른_팀_파일이나_휴지통_파일은_붙일_수_없다() {
        given(task(DOING, MEMBER));
        when(repo.countTeamFiles(TEAM, List.of(77L))).thenReturn(0);

        assertError(() -> service.submit(TEAM, 55L, new TaskDtos.SubmitRequest("한 일", List.of(77L), null, null), MEMBER),
                ErrorCode.TASK_BAD_FILE);
        verify(repo, never()).submit(anyLong(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void 이상한_링크는_막는다() {
        given(task(DOING, MEMBER));

        for (String bad : List.of("javascript:alert(1)", "//evil.com", "ftp://a", "https://a b")) {
            assertError(() -> service.submit(TEAM, 55L, new TaskDtos.SubmitRequest("한 일", null, null, List.of(bad)), MEMBER),
                    ErrorCode.TASK_BAD_LINK);
        }
        verify(repo, never()).submit(anyLong(), anyLong(), anyLong(), anyLong());
    }

    @Test
    void 검토_중이거나_완료된_일은_다시_제출할_수_없다() {
        given(task(REVIEW, MEMBER));
        assertError(() -> service.submit(TEAM, 55L, new TaskDtos.SubmitRequest("한 일", null, null, null), MEMBER),
                ErrorCode.TASK_WRONG_STAGE);
        given(task(DONE, MEMBER));
        assertError(() -> service.submit(TEAM, 55L, new TaskDtos.SubmitRequest("한 일", null, null, null), MEMBER),
                ErrorCode.TASK_WRONG_STAGE);
    }

    @Test
    void 검토_중일_때_담당자는_제출을_취소할_수_있다() {
        given(task(REVIEW, MEMBER));
        when(repo.cancelSubmit(TEAM, 55L, REVIEW.id(), DOING.id())).thenReturn(1);

        service.cancelSubmit(TEAM, 55L, MEMBER);

        verify(repo).insertEvent(55L, MEMBER, "CANCELED", null, null, null);
        assertError(() -> service.cancelSubmit(TEAM, 55L, OTHER), ErrorCode.TASK_ASSIGNEE_ONLY);
    }

    @Test
    void 그_사이_다른_사람이_먼저_바꿨으면_TASK_WRONG_STAGE() {
        given(task(DOING, MEMBER));
        when(repo.submit(anyLong(), anyLong(), anyLong(), anyLong())).thenReturn(0);

        assertError(() -> service.submit(TEAM, 55L, new TaskDtos.SubmitRequest("한 일", null, null, null), MEMBER),
                ErrorCode.TASK_WRONG_STAGE);
        verify(notifier, never()).submitted(anyLong(), anyLong(), any());
    }

    // ── 검토 (팀장·관리자) ──────────────────────────────

    @Test
    void 팀장_관리자가_승인하면_완료되고_담당자에게_알린다() {
        given(task(REVIEW, MEMBER));
        when(repo.approve(TEAM, 55L, REVIEW.id(), DONE.id(), MANAGER)).thenReturn(1);

        service.approve(TEAM, 55L, new TaskDtos.ReviewRequest(" 좋아요 "), MANAGER);

        verify(repo).insertEvent(55L, MANAGER, "APPROVED", null, "좋아요", null);
        verify(notifier).approved(55L, MEMBER, MANAGER, "좋아요");
    }

    @Test
    void 팀원은_검토할_수_없다() {
        given(task(REVIEW, MEMBER));

        assertError(() -> service.approve(TEAM, 55L, null, OTHER), ErrorCode.TASK_MANAGER_ONLY);
        assertError(() -> service.reject(TEAM, 55L, new TaskDtos.RejectRequest("다시"), OTHER),
                ErrorCode.TASK_MANAGER_ONLY);
        assertError(() -> service.approve(TEAM, 55L, null, MEMBER), ErrorCode.TASK_MANAGER_ONLY);
    }

    @Test
    void 반려하면_진행_중으로_돌아가고_피드백을_담당자에게_보낸다() {
        given(task(REVIEW, MEMBER));
        when(repo.reject(TEAM, 55L, REVIEW.id(), DOING.id(), LEADER)).thenReturn(1);

        service.reject(TEAM, 55L, new TaskDtos.RejectRequest(" 오류 문구가 시안과 달라요 "), LEADER);

        verify(repo).insertEvent(55L, LEADER, "REJECTED", null, "오류 문구가 시안과 달라요", null);
        verify(notifier).rejected(55L, MEMBER, LEADER, "오류 문구가 시안과 달라요");
    }

    @Test
    void 검토_중이_아니면_승인_반려할_수_없다() {
        given(task(DOING, MEMBER));

        assertError(() -> service.approve(TEAM, 55L, null, LEADER), ErrorCode.TASK_WRONG_STAGE);
        assertError(() -> service.reject(TEAM, 55L, new TaskDtos.RejectRequest("다시"), LEADER),
                ErrorCode.TASK_WRONG_STAGE);
    }

    @Test
    void 내가_맡은_일은_다른_팀장_관리자가_검토한다() {
        given(task(REVIEW, MANAGER));

        assertError(() -> service.approve(TEAM, 55L, null, MANAGER), ErrorCode.TASK_SELF_REVIEW);

        when(repo.approve(TEAM, 55L, REVIEW.id(), DONE.id(), LEADER)).thenReturn(1);
        service.approve(TEAM, 55L, null, LEADER);
    }

    @Test
    void 팀장_관리자가_나_혼자면_내_일도_스스로_승인한다() {
        when(repo.findReviewerIds(TEAM)).thenReturn(List.of(LEADER));
        given(task(REVIEW, LEADER));
        when(repo.approve(TEAM, 55L, REVIEW.id(), DONE.id(), LEADER)).thenReturn(1);

        service.approve(TEAM, 55L, null, LEADER);

        verify(repo).insertEvent(55L, LEADER, "APPROVED", null, null, null);
    }

    @Test
    void 완료된_일을_다시_열면_담당자가_있으면_진행_중_없으면_할_일로() {
        given(task(DONE, MEMBER));
        when(repo.reopen(anyLong(), anyLong(), anyLong(), anyLong())).thenReturn(1);
        service.reopen(TEAM, 55L, new TaskDtos.ReviewRequest("버그가 있어요"), LEADER);
        verify(repo).reopen(TEAM, 55L, DONE.id(), DOING.id());
        verify(notifier).reopened(55L, MEMBER, LEADER, "버그가 있어요");

        given(task(DONE, null));
        service.reopen(TEAM, 55L, null, LEADER);
        verify(repo).reopen(TEAM, 55L, DONE.id(), TODO.id());

        assertError(() -> service.reopen(TEAM, 55L, null, MEMBER), ErrorCode.TASK_MANAGER_ONLY);
    }

    // ── 커밋으로 제출 ──────────────────────────────

    @Test
    void 커밋으로_제출하면_검토_중이_되고_담당자가_없으면_커밋한_사람이_맡는다() {
        given(task(TODO, null));
        when(repo.submit(TEAM, 55L, TODO.id(), REVIEW.id())).thenReturn(1);

        boolean submitted = service.submitFromCommit(TEAM, 55L, MEMBER, "https://github.com/t/r/commit/abc",
                "로그인 화면 완성 closes #7\n\n본문");

        assertThat(submitted).isTrue();
        verify(repo).assign(TEAM, 55L, MEMBER);
        verify(repo).insertEvent(55L, MEMBER, "SUBMITTED", null, "커밋으로 제출: 로그인 화면 완성 closes #7",
                List.of("https://github.com/t/r/commit/abc"));
        verify(notifier).submitted(55L, MEMBER, List.of(LEADER, MANAGER));
    }

    @Test
    void 다른_사람이_맡은_카드나_팀을_나간_사람의_커밋은_제출하지_않는다() {
        given(task(DOING, OTHER));
        assertThat(service.submitFromCommit(TEAM, 55L, MANAGER, "https://x", "closes #7")).isFalse();

        when(repo.holdMember(TEAM, MEMBER)).thenReturn(false);
        given(task(DOING, MEMBER));
        assertThat(service.submitFromCommit(TEAM, 55L, MEMBER, "https://x", "closes #7")).isFalse();

        verify(repo, never()).submit(anyLong(), anyLong(), anyLong(), anyLong());
        verify(repo, never()).insertEvent(any(), any(), any(), any(), any(), any());
    }

    @Test
    void 커밋이_가리키는_카드는_팀원_다음에_번호와_상관없이_늘_같은_순서로_잠근다() {
        service.lockForCommit(TEAM, MEMBER, List.of(9L, 3L, 9L, 5L));
        var order = org.mockito.Mockito.inOrder(repo);
        order.verify(repo).holdMember(TEAM, MEMBER);
        order.verify(repo).lockTask(TEAM, 3L);
        order.verify(repo).lockTask(TEAM, 5L);
        order.verify(repo).lockTask(TEAM, 9L);
    }

    // ── 오래 열어 둔 창 ──────────────────────────────

    @Test
    void 고치기_창을_연_때의_값이_오면_고친_칸만_바꾸고_담당자는_그대로_둔다() {
        // 창을 연 뒤 담당자가 생기고 마감일이 바뀌었어요 (지금 카드: 담당자 MEMBER, 마감 없음)
        given(task(DOING, MEMBER));
        when(repo.updateTask(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);
        var base = new TaskDtos.UpdateBase("로그인 화면", null, LocalDate.of(2026, 12, 1));

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("새 제목", null, null, LocalDate.of(2026, 12, 1), base), LEADER);

        verify(repo).updateTask(TEAM, 55L, "새 제목", null, MEMBER, null);
        verify(repo, never()).moveForAssignee(anyLong(), anyLong(), anyLong());
    }

    @Test
    void 같은_칸을_다른_사람이_먼저_고쳤으면_덮지_않는다() {
        given(task(DOING, MEMBER)); // 지금 제목: 로그인 화면
        var base = new TaskDtos.UpdateBase("옛 제목", null, null);

        assertError(() -> service.update(TEAM, 55L, new TaskDtos.UpdateRequest("내 제목", null, null, null, base), LEADER),
                ErrorCode.TASK_CHANGED);
        verify(repo, never()).updateTask(anyLong(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void 보던_제출과_지금_제출이_다르면_승인도_반려도_하지_않는다() {
        given(task(REVIEW, MEMBER));

        assertError(() -> service.approve(TEAM, 55L, new TaskDtos.ReviewRequest(null, SUBMISSION - 1), LEADER),
                ErrorCode.TASK_SUBMISSION_CHANGED);
        assertError(() -> service.reject(TEAM, 55L, new TaskDtos.RejectRequest("다시", SUBMISSION - 1), LEADER),
                ErrorCode.TASK_SUBMISSION_CHANGED);

        when(repo.approve(TEAM, 55L, REVIEW.id(), DONE.id(), LEADER)).thenReturn(1);
        service.approve(TEAM, 55L, new TaskDtos.ReviewRequest(null, SUBMISSION), LEADER);
        verify(repo).insertEvent(55L, LEADER, "APPROVED", null, null, null);
    }

    @Test
    void 관리자였을_때_만든_카드는_담당자가_비어도_만든_팀원이_지울_수_없다() {
        TaskDtos.Task made = task(TODO, null, OTHER); // 제안이 아닌 카드 (proposal = false)
        given(made);
        assertError(() -> service.delete(TEAM, 55L, OTHER), ErrorCode.TASK_MANAGER_ONLY);
        assertError(() -> service.updateProperties(TEAM, 55L, new TaskDtos.PropertiesRequest(null, null, null, null), OTHER),
                ErrorCode.TASK_MANAGER_ONLY);
        verify(repo, never()).deleteTask(anyLong(), anyLong());
    }

    @Test
    void 이미_검토_중이거나_완료면_커밋으로_제출하지_않는다() {
        given(task(DONE, MEMBER));
        assertThat(service.submitFromCommit(TEAM, 55L, MEMBER, null, "closes #7")).isFalse();
        verify(repo, never()).submit(anyLong(), anyLong(), anyLong(), anyLong());
    }

    @ParameterizedTest
    @EnumSource(value = TaskStage.class, names = {"TODO", "IN_PROGRESS", "REVIEW"})
    void 개인_공간은_바로_완료하고_기록만_하나_남겨요(TaskStage stage) {
        when(teams.isPersonal(TEAM)).thenReturn(true);
        TaskDtos.Column from = repo.findColumn(TEAM, stage).orElseThrow();
        given(task(from, from == TODO ? null : LEADER));
        when(repo.approve(TEAM, 55L, from.id(), DONE.id(), LEADER)).thenReturn(1);

        service.complete(TEAM, 55L, LEADER);

        if (from == TODO) verify(repo).assign(TEAM, 55L, LEADER);
        else verify(repo, never()).assign(any(), any(), any());
        verify(repo).insertEvent(55L, LEADER, "APPROVED", null, null, null);
        verify(repo).insertEvent(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(notifier);
    }

    @Test
    void 일반_팀은_혼자여도_바로_완료할_수_없어요() {
        assertError(() -> service.complete(TEAM, 55L, LEADER), ErrorCode.FORBIDDEN);
        when(repo.findReviewerIds(TEAM)).thenReturn(List.of(LEADER));
        assertError(() -> service.complete(TEAM, 55L, LEADER), ErrorCode.FORBIDDEN);
        when(teams.isPersonal(TEAM)).thenReturn(true);
        assertError(() -> service.complete(TEAM, 55L, MEMBER), ErrorCode.TASK_MANAGER_ONLY);
        verifyNoInteractions(repo, notifier);
    }

    @Test
    void 이미_완료했거나_그_사이_바뀌면_완료_기록을_남기지_않아요() {
        when(teams.isPersonal(TEAM)).thenReturn(true);
        given(task(DONE, LEADER));
        assertError(() -> service.complete(TEAM, 55L, LEADER), ErrorCode.TASK_WRONG_STAGE);
        verify(repo, never()).approve(any(), any(), any(), any(), any());
        given(task(TODO, null));
        assertError(() -> service.complete(TEAM, 55L, LEADER), ErrorCode.TASK_WRONG_STAGE);
        verify(repo).approve(TEAM, 55L, TODO.id(), DONE.id(), LEADER);
        verify(repo, never()).assign(any(), any(), any());
        verify(repo, never()).insertEvent(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(notifier);
    }

    @Test
    void 개인_공간은_커밋으로_바로_완료하고_첫_줄과_링크를_남겨요() {
        when(teams.isPersonal(TEAM)).thenReturn(true);
        given(task(TODO, null));
        when(repo.approve(TEAM, 55L, TODO.id(), DONE.id(), LEADER)).thenReturn(1);
        assertThat(service.submitFromCommit(TEAM, 55L, LEADER, "https://x", "closes #7\n본문")).isTrue();
        verify(repo).assign(TEAM, 55L, LEADER);
        verify(repo).insertEvent(55L, LEADER, "APPROVED", null, "커밋으로 완료: closes #7", List.of("https://x"));
        verify(repo).insertEvent(any(), any(), any(), any(), any(), any());
        verify(repo, never()).submit(any(), any(), any(), any());
        verifyNoInteractions(notifier);
    }

    @Test
    void 개인_공간에서_커밋으로_완료할_수_없으면_건너뛰어요() {
        when(teams.isPersonal(TEAM)).thenReturn(true);
        for (var from : List.of(REVIEW, DONE)) {
            given(task(from, LEADER));
            assertThat(service.submitFromCommit(TEAM, 55L, LEADER, null, "closes #7")).isFalse();
        }
        when(repo.holdMember(TEAM, OTHER)).thenReturn(false);
        given(task(DOING, OTHER));
        assertThat(service.submitFromCommit(TEAM, 55L, OTHER, null, "closes #7")).isFalse();
        verify(repo, never()).approve(any(), any(), any(), any(), any());
        given(task(TODO, null));
        assertThat(service.submitFromCommit(TEAM, 55L, LEADER, null, "closes #7")).isFalse();
        verify(repo).approve(TEAM, 55L, TODO.id(), DONE.id(), LEADER);
        verify(repo, never()).submit(any(), any(), any(), any());
        verify(repo, never()).assign(any(), any(), any());
        verify(repo, never()).insertEvent(any(), any(), any(), any(), any(), any());
        verifyNoInteractions(notifier);
    }

    // ── 보드 ──────────────────────────────

    @Test
    void 보드는_4칸과_카드_팀원_목록_내_권한을_한_번에_준다() {
        when(repo.findTeam(TEAM)).thenReturn(Optional.of(new TaskDtos.TeamInfo(TEAM, "캡스톤 7조")));
        when(repo.findColumns(TEAM)).thenReturn(List.of(TODO, DOING, REVIEW, DONE));
        when(repo.findTasks(TEAM)).thenReturn(List.of(task(TODO, null), task(REVIEW, MEMBER)));
        when(repo.findMembers(TEAM)).thenReturn(List.of(new TaskDtos.Member(MEMBER, "김오빗")));

        TaskDtos.Board board = service.board(TEAM, LEADER);

        assertThat(board.columns()).extracting(TaskDtos.BoardColumn::stage)
                .containsExactly(TaskStage.TODO, TaskStage.IN_PROGRESS, TaskStage.REVIEW, TaskStage.DONE);
        assertThat(board.columns().get(2).tasks()).hasSize(1);
        assertThat(board.members()).extracting(TaskDtos.Member::name).containsExactly("김오빗");
        assertThat(board.me().canManage()).isTrue();
        assertThat(board.me().canSelfReview()).isFalse(); // 관리자가 한 명 더 있어요

        assertThat(service.board(TEAM, MEMBER).me().canManage()).isFalse();
        assertThat(board.me().personal()).isFalse();
        when(teams.isPersonal(TEAM)).thenReturn(true);
        assertThat(service.board(TEAM, LEADER).me().personal()).isTrue();
    }

    @Test
    void 마감일을_바꾸면_알림_쪽에_알린다() {
        LocalDate due = LocalDate.of(2026, 12, 5);
        given(task(TODO, MEMBER));
        when(repo.updateTask(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);

        service.update(TEAM, 55L, new TaskDtos.UpdateRequest("로그인 화면", null, MEMBER, due), LEADER);

        verify(notifier).updated(55L, MEMBER, MEMBER, true, LEADER);
    }

    // ── 보드 칸 이름 바꾸기 ──

    @Test
    void 팀장은_칸_이름을_바꿔요_앞뒤_공백은_빼요() {
        TaskDtos.Column col = new TaskDtos.Column(3L, "개발 중", 2, false, TaskStage.IN_PROGRESS);
        when(repo.renameColumn(TEAM, 3L, "개발 중")).thenReturn(Optional.of(col));

        assertThat(service.renameColumn(TEAM, 3L, "  개발 중 ", LEADER)).isEqualTo(col);
    }

    @Test
    void 팀원은_칸_이름을_못_바꿔요() {
        assertThatThrownBy(() -> service.renameColumn(TEAM, 3L, "개발 중", MEMBER))
                .isInstanceOf(BusinessException.class);
        verify(repo, never()).renameColumn(any(), any(), any());
    }

    @Test
    void 다른_팀_칸이면_찾을_수_없어요() {
        when(repo.renameColumn(TEAM, 99L, "리뷰")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.renameColumn(TEAM, 99L, "리뷰", MANAGER))
                .isInstanceOf(BusinessException.class);
    }
}
