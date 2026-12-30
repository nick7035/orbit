package com.orbit.task;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** tasks, task_columns, task_events 테이블을 읽고 써요 */
@Repository
public class TaskRepository {

    /**
     * 카드 조회. 담당자 이름(별명 우선)과 마감일(한국 날짜), 마감 지남 여부, 단계를 같이 읽어요.
     * 마감일은 그날 23:59:59(한국 시간)로 저장해 두고, 읽을 때 한국 날짜로 바꿔요.
     * 검토 중인 카드는 제출한 시각으로 마감을 따져요 (마감 전에 냈으면 지남이 아니에요).
     */
    private static final String TASK_SELECT = """
            select t.id, t.number, t.title, t.description, t.column_id, t.position,
                   t.assignee_id, member_name(t.team_id, a.id) as assignee_name,
                   (t.due_at at time zone 'Asia/Seoul')::date as due_date,
                   (t.completed_at is null
                    and t.due_at < coalesce(case when c.stage = 'REVIEW' then t.submitted_at end, now())) as overdue,
                   t.created_by, t.created_at, t.completed_at,
                   c.stage, t.submitted_at, t.approved_at, t.reject_count,
                   t.priority, t.start_date, t.stage_changed_at,
                   (select coalesce(array_agg(l.name order by l.name), '{}') from task_labels l where l.task_id = t.id) as labels,
                   (select count(*) filter (where i.done) from task_checklist_items i where i.task_id = t.id) as checklist_done,
                   (select count(*) from task_checklist_items i where i.task_id = t.id) as checklist_total,
                   (select count(*) from task_comments m where m.task_id = t.id and m.deleted_at is null) as comment_count,
                   (select count(*) from task_event_files ef join task_events e on e.id = ef.event_id
                     where e.task_id = t.id) as file_count,
                   (exists (select 1 from task_events e
                             where e.task_id = t.id and e.kind = 'CREATED' and e.message = '제안')
                    and not exists (select 1 from task_events e
                                     where e.task_id = t.id and e.kind <> 'CREATED')) as proposal,
                   case when c.stage = 'REVIEW' then (select max(e.id) from task_events e
                     where e.task_id = t.id and e.kind = 'SUBMITTED') end as submission_id
              from tasks t
              join task_columns c on c.id = t.column_id
              left join users a on a.id = t.assignee_id
            """;

    /** 날짜(yyyy-mm-dd)를 그날 23:59:59 한국 시간으로 바꾸는 SQL 조각. 날짜가 null 이면 null */
    private static final String DUE_AT_FROM_DATE =
            "((cast(? as date) + time '23:59:59') at time zone 'Asia/Seoul')";

    private final JdbcTemplate jdbc;
    /** task_event_files.file_version_id 칸(V111)이 있는지. 없는 DB 에서는 파일의 지금 버전을 보여 줘요 */
    private final TableCheck fileVersionColumn;

    public TaskRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.fileVersionColumn = new TableCheck("orbit.task_event_files.file_version_id", "제출한 때의 파일 버전",
                () -> TableCheck.hasColumn(jdbc, "orbit.task_event_files", "file_version_id"), Clock.systemDefaultZone());
    }

    // ── 칸 ──────────────────────────────────────────

    /** 보드 위에 보여 줄 팀 정보 */
    public Optional<TaskDtos.TeamInfo> findTeam(Long teamId) {
        return jdbc.query("select id, name from teams where id = ?",
                (rs, i) -> new TaskDtos.TeamInfo(rs.getLong("id"), rs.getString("name")), teamId).stream().findFirst();
    }

    public List<TaskDtos.Column> findColumns(Long teamId) {
        return jdbc.query("""
                select id, name, position, is_done, stage
                  from task_columns
                 where team_id = ?
                 order by position, id
                """, (rs, i) -> toColumn(rs), teamId);
    }

    /** 칸 이름 바꾸기. 바꾼 칸을 돌려줘요 (그 팀의 칸이 아니면 비어 있어요) */
    public Optional<TaskDtos.Column> renameColumn(Long teamId, Long columnId, String name) {
        return jdbc.query("""
                update task_columns set name = ?
                 where id = ? and team_id = ?
                returning id, name, position, is_done, stage
                """, (rs, i) -> toColumn(rs), name, columnId, teamId).stream().findFirst();
    }

    /** 그 단계의 칸 (팀마다 단계별로 하나) */
    public Optional<TaskDtos.Column> findColumn(Long teamId, TaskStage stage) {
        return jdbc.query("""
                select id, name, position, is_done, stage
                  from task_columns
                 where team_id = ? and stage = ?
                """, (rs, i) -> toColumn(rs), teamId, stage.name()).stream().findFirst();
    }

    // ── 카드 ──────────────────────────────────────────

    public List<TaskDtos.Task> findTasks(Long teamId) {
        return jdbc.query(TASK_SELECT + " where t.team_id = ? order by c.position, t.position, t.number",
                (rs, i) -> toTask(rs), teamId);
    }

    public Optional<TaskDtos.Task> findTask(Long teamId, Long taskId) {
        return jdbc.query(TASK_SELECT + " where t.team_id = ? and t.id = ?",
                (rs, i) -> toTask(rs), teamId, taskId).stream().findFirst();
    }

    /**
     * 담당자로 정할 수 있는지: 이 팀의 팀원인가. 팀원 행을 잡아 둬서, 정하는 동안에는 내보내기·팀 삭제가 기다려요.
     * 잠금 순서(팀원 → 팀 → 할 일) 때문에 팀·할 일 행을 잠그기 전에 불러요.
     */
    public boolean holdMember(Long teamId, Long userId) {
        return !jdbc.queryForList("select 1 from team_members where team_id = ? and user_id = ? for key share",
                Integer.class, teamId, userId).isEmpty();
    }

    /** 카드를 바꾸기 전에 잠가요. 잠근 뒤에 다시 읽은 값으로 권한·담당자·단계를 확인해요 */
    public void lockTask(Long teamId, Long taskId) {
        jdbc.queryForList("select id from tasks where team_id = ? and id = ? for update", Long.class, teamId, taskId);
    }

    /** 담당자 고르기 목록: 팀원 (화면에 보일 이름 순) */
    public List<TaskDtos.Member> findMembers(Long teamId) {
        return jdbc.query("""
                select u.id, member_name(m.team_id, u.id) as name
                  from team_members m
                  join users u on u.id = m.user_id
                 where m.team_id = ?
                 order by name, u.id
                """, (rs, i) -> new TaskDtos.Member(rs.getLong("id"), rs.getString("name")), teamId);
    }

    /** 검토할 수 있는 사람 (팀장·관리자) */
    public List<Long> findReviewerIds(Long teamId) {
        return jdbc.queryForList("""
                select user_id from team_members
                 where team_id = ? and role in ('LEADER', 'MANAGER')
                 order by user_id
                """, Long.class, teamId);
    }

    /**
     * 다음 카드 번호를 받아 오고 1 올려요.
     * 팀 행을 잠가서(for update) 두 명이 동시에 만들어도 번호가 겹치지 않아요. 트랜잭션 안에서 불러야 해요.
     * 팀이 없으면 빈 값.
     */
    public Optional<Integer> takeNextTaskNumber(Long teamId) {
        Optional<Integer> number = jdbc.query("select next_task_number from teams where id = ? for update",
                (rs, i) -> rs.getInt(1), teamId).stream().findFirst();
        number.ifPresent(n -> jdbc.update("update teams set next_task_number = ? where id = ?", n + 1, teamId));
        return number;
    }

    /** 칸의 맨 아래 순서 (비어 있으면 0) */
    public int nextPosition(Long columnId) {
        Integer position = jdbc.queryForObject(
                "select coalesce(max(position) + 1, 0) from tasks where column_id = ?", Integer.class, columnId);
        return position == null ? 0 : position;
    }

    public Long insertTask(Long teamId, int number, Long columnId, int position, String title, String description,
                           Long assigneeId, LocalDate dueDate, Long createdBy) {
        return jdbc.queryForObject("""
                insert into tasks (team_id, number, column_id, position, title, description, assignee_id, due_at, created_by)
                values (?, ?, ?, ?, ?, ?, ?, %s, ?)
                returning id
                """.formatted(DUE_AT_FROM_DATE), Long.class,
                teamId, number, columnId, position, title, description, assigneeId, dueDate, createdBy);
    }

    /** 만들 때 정한 시작일 (타임라인 막대의 시작) */
    public void setStartDate(Long taskId, LocalDate startDate) {
        jdbc.update("update tasks set start_date = ? where id = ?", startDate, taskId);
    }

    public int updateTask(Long teamId, Long taskId, String title, String description, Long assigneeId, LocalDate dueDate) {
        return jdbc.update("""
                update tasks
                   set title = ?,
                       description = ?,
                       assignee_id = ?,
                       due_at = %s,
                       updated_at = now()
                 where team_id = ? and id = ?
                """.formatted(DUE_AT_FROM_DATE), title, description, assigneeId, dueDate, teamId, taskId);
    }

    /** 우선순위·시작일·마감일을 바꾸고 라벨을 통째로 바꿔요 */
    public int updateProperties(Long teamId, Long taskId, TaskPriority priority, LocalDate startDate,
                                LocalDate dueDate, List<String> labels) {
        int rows = jdbc.update("""
                update tasks
                   set priority = ?, start_date = ?, due_at = %s, updated_at = now()
                 where team_id = ? and id = ?
                """.formatted(DUE_AT_FROM_DATE), priority.name(), startDate, dueDate, teamId, taskId);
        if (rows > 0) {
            jdbc.update("delete from task_labels where task_id = ?", taskId);
            for (String label : labels) {
                jdbc.update("insert into task_labels (task_id, name) values (?, ?) on conflict do nothing", taskId, label);
            }
        }
        return rows;
    }

    /** 팀에서 쓰고 있는 라벨 (많이 쓴 순) */
    public List<String> findTeamLabels(Long teamId) {
        return jdbc.queryForList("""
                select l.name from task_labels l join tasks t on t.id = l.task_id
                 where t.team_id = ? group by l.name order by count(*) desc, l.name limit 50
                """, String.class, teamId);
    }

    public int deleteTask(Long teamId, Long taskId) {
        return jdbc.update("delete from tasks where team_id = ? and id = ?", teamId, taskId);
    }

    // ── 단계 바꾸기 ──────────────────────────────────────────
    // 모두 "지금 from 칸에 있을 때만" 바꿔요. 두 사람이 동시에 눌러도 하나만 되고, 나머지는 0 을 돌려줘요.

    /** 할 일 → 진행 중 */
    public int start(Long teamId, Long taskId, Long fromColumnId, Long toColumnId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId, "");
    }

    /** 할 일·진행 중 → 검토 중. 제출 시각을 남겨요 */
    public int submit(Long teamId, Long taskId, Long fromColumnId, Long toColumnId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId, ", submitted_at = now()");
    }

    /** 검토 중 → 진행 중 (제출 취소) */
    public int cancelSubmit(Long teamId, Long taskId, Long fromColumnId, Long toColumnId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId, ", submitted_at = null");
    }

    /** 검토 중 → 완료. 완료 시각 = 승인된 제출의 제출 시각 */
    public int approve(Long teamId, Long taskId, Long fromColumnId, Long toColumnId, Long reviewerId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId,
                ", completed_at = coalesce(submitted_at, now()), approved_at = now(), reviewer_id = ?", reviewerId);
    }

    /** 검토 중 → 진행 중 (반려). 반려 횟수 +1 */
    public int reject(Long teamId, Long taskId, Long fromColumnId, Long toColumnId, Long reviewerId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId,
                ", submitted_at = null, reject_count = reject_count + 1, reviewer_id = ?", reviewerId);
    }

    /** 완료 → 진행 중·할 일 (다시 열기). 완료·제출 기록을 지워요 */
    public int reopen(Long teamId, Long taskId, Long fromColumnId, Long toColumnId) {
        return changeColumn(teamId, taskId, fromColumnId, toColumnId,
                ", completed_at = null, approved_at = null, submitted_at = null");
    }

    /**
     * 담당자가 정해지거나 바뀌면 진행 중으로, 빠지면 할 일로 옮겨요. 제출 기록은 지워요 (새 담당자가 새로 해요).
     * 완료된 카드와 이미 그 칸에 있는 카드는 그대로예요.
     */
    public int moveForAssignee(Long teamId, Long taskId, Long toColumnId) {
        return jdbc.update("""
                update tasks t
                   set column_id = ?, position = ?, submitted_at = null, updated_at = now(), stage_changed_at = now()
                  from task_columns c
                 where c.id = t.column_id and c.stage <> 'DONE'
                   and t.team_id = ? and t.id = ? and t.column_id <> ?
                """, toColumnId, nextPosition(toColumnId), teamId, taskId, toColumnId);
    }

    /** 담당자 정하기만 (커밋으로 제출할 때 담당자가 없으면 커밋한 사람으로) */
    public int assign(Long teamId, Long taskId, Long assigneeId) {
        return jdbc.update("update tasks set assignee_id = ?, updated_at = now() where team_id = ? and id = ?",
                assigneeId, teamId, taskId);
    }

    /** set 은 이 클래스의 상수 조각만 넘겨요 (사용자 입력 아님) */
    private int changeColumn(Long teamId, Long taskId, Long fromColumnId, Long toColumnId, String set,
                             Object... setParams) {
        Object[] params = new Object[setParams.length + 5];
        params[0] = toColumnId;
        params[1] = nextPosition(toColumnId);
        System.arraycopy(setParams, 0, params, 2, setParams.length);
        params[setParams.length + 2] = teamId;
        params[setParams.length + 3] = taskId;
        params[setParams.length + 4] = fromColumnId;
        return jdbc.update("""
                update tasks
                   set column_id = ?, position = ?, updated_at = now(), stage_changed_at = now()%s
                 where team_id = ? and id = ? and column_id = ?
                """.formatted(set), params);
    }

    // ── 기록 ──────────────────────────────────────────

    public void insertEvent(Long taskId, Long actorId, String kind, Long targetUserId, String message,
                            List<String> links) {
        insertEvent(taskId, actorId, kind, targetUserId, message, links, null);
    }

    /** @return 기록 id */
    public Long insertEvent(Long taskId, Long actorId, String kind, Long targetUserId, String message,
                            List<String> links, String branch) {
        String joined = links == null || links.isEmpty() ? null : String.join("\n", links);
        return jdbc.queryForObject("""
                insert into task_events (task_id, actor_id, kind, target_user_id, message, links, branch)
                values (?, ?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class, taskId, actorId, kind, targetUserId, message, joined, branch);
    }

    /** 제출 기록에 파일 붙이기. 나중에 새 버전이 올라와도 그때 낸 내용을 볼 수 있게 지금 버전도 적어요 */
    public void attachFiles(Long eventId, List<Long> fileIds) {
        String sql = fileVersionColumn.ready()
                ? "insert into task_event_files (event_id, file_id, file_version_id) "
                        + "select ?, f.id, f.current_version_id from files f where f.id = ? on conflict do nothing"
                : "insert into task_event_files (event_id, file_id) values (?, ?) on conflict do nothing";
        for (Long fileId : fileIds) {
            jdbc.update(sql, eventId, fileId);
        }
    }

    /** 이 팀 클라우드에 있는(휴지통 아님) 파일 중 몇 개인지. 다른 팀 파일을 붙이지 못하게 확인해요 */
    public int countTeamFiles(Long teamId, List<Long> fileIds) {
        if (fileIds.isEmpty()) {
            return 0;
        }
        Integer n = jdbc.queryForObject(
                "select count(*) from files where team_id = ? and deleted_at is null and id = any(?)",
                Integer.class, teamId, fileIds.toArray(Long[]::new));
        return n == null ? 0 : n;
    }

    /** 카드 기록 (오래된 것부터). 제출에 붙은 파일도 같이 */
    public List<TaskDtos.Event> findEvents(Long teamId, Long taskId) {
        Map<Long, List<TaskDtos.EventFile>> files = jdbc.query("""
                select ef.event_id, f.id, f.name, f.deleted_at is not null as deleted, %s as version_id
                  from task_event_files ef
                  join task_events e on e.id = ef.event_id
                  join files f on f.id = ef.file_id
                 where e.task_id = ? and f.team_id = ?
                 order by f.name, f.id
                """.formatted(fileVersionColumn.ready() ? "ef.file_version_id" : "cast(null as bigint)"),
                (rs, i) -> Map.entry(rs.getLong("event_id"),
                new TaskDtos.EventFile(rs.getLong("id"), rs.getString("name"), rs.getBoolean("deleted"),
                        rs.getObject("version_id", Long.class))),
                taskId, teamId).stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        return jdbc.query("""
                select e.id, e.kind, e.actor_id,
                       member_name(t.team_id, a.id) as actor_name,
                       member_name(t.team_id, g.id) as target_name,
                       e.message, e.links, e.branch, e.created_at
                  from task_events e
                  join tasks t on t.id = e.task_id
                  left join users a on a.id = e.actor_id
                  left join users g on g.id = e.target_user_id
                 where t.team_id = ? and e.task_id = ?
                 order by e.created_at, e.id
                """, (rs, i) -> new TaskDtos.Event(
                rs.getLong("id"),
                rs.getString("kind"),
                rs.getObject("actor_id", Long.class),
                rs.getString("actor_name"),
                rs.getString("target_name"),
                rs.getString("message"),
                splitLinks(rs.getString("links")),
                rs.getString("branch"),
                files.getOrDefault(rs.getLong("id"), List.of()),
                rs.getObject("created_at", OffsetDateTime.class)), teamId, taskId);
    }

    // ── 변환 ──────────────────────────────────────────

    private static List<String> splitLinks(String links) {
        return links == null || links.isBlank() ? List.of() : Arrays.asList(links.split("\n"));
    }

    private static TaskDtos.Column toColumn(ResultSet rs) throws SQLException {
        return new TaskDtos.Column(rs.getLong("id"), rs.getString("name"), rs.getInt("position"),
                rs.getBoolean("is_done"), TaskStage.valueOf(rs.getString("stage")));
    }

    private static TaskDtos.Task toTask(ResultSet rs) throws SQLException {
        return new TaskDtos.Task(
                rs.getLong("id"),
                rs.getInt("number"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getLong("column_id"),
                rs.getInt("position"),
                rs.getObject("assignee_id", Long.class),
                rs.getString("assignee_name"),
                rs.getObject("due_date", LocalDate.class),
                rs.getBoolean("overdue"),
                rs.getObject("created_by", Long.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("completed_at", OffsetDateTime.class),
                TaskStage.valueOf(rs.getString("stage")),
                rs.getObject("submitted_at", OffsetDateTime.class),
                rs.getObject("approved_at", OffsetDateTime.class),
                rs.getInt("reject_count"),
                TaskPriority.valueOf(rs.getString("priority")),
                rs.getObject("start_date", LocalDate.class),
                Arrays.asList((String[]) rs.getArray("labels").getArray()),
                rs.getInt("checklist_done"),
                rs.getInt("checklist_total"),
                rs.getInt("comment_count"),
                rs.getInt("file_count"),
                rs.getObject("stage_changed_at", OffsetDateTime.class),
                rs.getBoolean("proposal"),
                rs.getObject("submission_id", Long.class));
    }
}
