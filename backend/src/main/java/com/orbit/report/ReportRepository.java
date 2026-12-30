package com.orbit.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

import com.orbit.report.ReportDtos.CardRef;
import com.orbit.report.ReportDtos.MemberStat;
import com.orbit.report.ReportDtos.StoredReport;
import com.orbit.report.ReportDtos.TaskRow;

/**
 * 주간 리포트 조회와 저장(weekly_reports).
 * - 기간(from, to)은 [from, to) 예요. 서비스가 한국 시간 월요일 00:00 으로 계산해서 줘요.
 * - "완료" = 지금 완료 칸(task_columns.is_done)에 있는 카드. 보드·대시보드와 같은 기준이에요.
 * - 마감(due_at)은 마감일 23:59:59 한국 시간으로 저장돼 있어서, 날짜는 한국 날짜로 바꿔서 읽어요.
 */
@Repository
public class ReportRepository {

    private final JdbcTemplate jdbc;
    /** teams.personal 칸(V77)이 있는지. 없는 DB 에는 개인 공간이 없어요 */
    private final TableCheck personalColumn;

    public ReportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.personalColumn = new TableCheck("orbit.teams.personal", "개인 공간",
                () -> TableCheck.hasColumn(jdbc, "orbit.teams", "personal"), Clock.systemDefaultZone());
    }

    /** 완료를 센 때: 승인한 때 (승인 기록이 없는 예전 카드는 완료 시각). 기여도와 같은 기준이에요 */
    private static final String DONE_AT = "coalesce(t.approved_at, t.completed_at)";

    private static final String TASK_SELECT = taskSelect("t.completed_at");

    private static String taskSelect(String completedAt) {
        return """
                select t.id, t.number, t.title, t.assignee_id,
                       member_name(t.team_id, a.id) as assignee_name,
                       (t.due_at at time zone 'Asia/Seoul')::date as due_date,
                       c.is_done, %s as completed_at
                  from tasks t
                  join task_columns c on c.id = t.column_id
                  left join users a on a.id = t.assignee_id
                 where t.team_id = ?
                """.formatted(completedAt);
    }

    /** 마감이 [from, to) 안인 카드 (완료 여부 상관없이). 목표 계산용. 마감 빠른 순 */
    public List<TaskRow> findDueBetween(long teamId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query(TASK_SELECT + """
                   and t.due_at >= ? and t.due_at < ?
                 order by t.due_at, t.number
                """, (rs, i) -> toRow(rs), teamId, from, to);
    }

    /** [from, to) 안에 완료한(승인한) 카드. 완료한 순. completedAt 은 승인한 때예요 */
    public List<TaskRow> findCompletedBetween(long teamId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query(taskSelect(DONE_AT) + """
                   and c.is_done
                   and %1$s >= ? and %1$s < ?
                 order by %1$s, t.number
                """.formatted(DONE_AT), (rs, i) -> toRow(rs), teamId, from, to);
    }

    /** 아직 완료 안 됐고 마감이 before 전인 카드 (밀린 일). 마감 빠른 순 */
    public List<TaskRow> findOpenDueBefore(long teamId, OffsetDateTime before) {
        return jdbc.query(TASK_SELECT + """
                   and not c.is_done
                   and t.due_at < ?
                 order by t.due_at, t.number
                """, (rs, i) -> toRow(rs), teamId, before);
    }

    /** 아직 완료 안 됐고 마감이 [from, to) 안인 카드 (다음 주 마감). 마감 빠른 순 */
    public List<TaskRow> findOpenDueBetween(long teamId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query(TASK_SELECT + """
                   and not c.is_done
                   and t.due_at >= ? and t.due_at < ?
                 order by t.due_at, t.number
                """, (rs, i) -> toRow(rs), teamId, from, to);
    }

    /** [from, to) 안에 새로 만든 카드 수 */
    public int countCreatedBetween(long teamId, OffsetDateTime from, OffsetDateTime to) {
        Integer n = jdbc.queryForObject(
                "select count(*) from tasks where team_id = ? and created_at >= ? and created_at < ?",
                Integer.class, teamId, from, to);
        return n == null ? 0 : n;
    }

    /** 팀 전체 카드 수와 완료 수 (지금 기준). [total, done] */
    public int[] countProgress(long teamId) {
        return jdbc.queryForObject("""
                select count(*) as total,
                       count(*) filter (where c.is_done) as done
                  from tasks t
                  join task_columns c on c.id = t.column_id
                 where t.team_id = ?
                """, (rs, i) -> new int[] {rs.getInt("total"), rs.getInt("done")}, teamId);
    }

    /**
     * 팀원마다 [from, to) 안에 완료한 카드 수, 업로드 수. 이름 순.
     * 업로드는 activity_logs (CloudService 가 남겨요).
     */
    public List<MemberStat> memberStats(long teamId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query("""
                select u.id, member_name(m.team_id, u.id) as name,
                       (select count(*)
                          from tasks t
                          join task_columns c on c.id = t.column_id
                         where t.team_id = m.team_id and t.assignee_id = u.id and c.is_done
                           and coalesce(t.approved_at, t.completed_at) >= ?
                           and coalesce(t.approved_at, t.completed_at) < ?) as done,
                       (select count(*) from activity_logs l
                         where l.team_id = m.team_id and l.user_id = u.id and l.type = 'UPLOAD'
                           and l.created_at >= ? and l.created_at < ?) as uploads
                  from team_members m
                  join users u on u.id = m.user_id
                 where m.team_id = ?
                 order by name, u.id
                """, (rs, i) -> new MemberStat(rs.getLong("id"), rs.getString("name"),
                rs.getInt("done"), rs.getInt("uploads")),
                from, to, from, to, teamId);
    }

    public Optional<String> teamName(long teamId) {
        return jdbc.queryForList("select name from teams where id = ?", String.class, teamId).stream().findFirst();
    }

    // ── AI 에게 줄 신호의 재료 (ReportSignals) ─────────────────────────

    /** 마감이 before 전인데 안 끝났고, 뒤에서 기다리는 할 일이 있는 선행 작업. 많이 막은 순 */
    List<ReportSignals.Blocker> findBlockers(long teamId, OffsetDateTime before) {
        Map<Long, ReportSignals.Blocker> found = new LinkedHashMap<>();
        jdbc.query("""
                select p.id, p.number, p.title, (p.due_at at time zone 'Asia/Seoul')::date as due_date,
                       w.id as w_id, w.number as w_number, w.title as w_title
                  from task_dependencies d
                  join tasks p on p.id = d.depends_on_id
                  join task_columns pc on pc.id = p.column_id
                  join tasks w on w.id = d.task_id
                  join task_columns wc on wc.id = w.column_id
                 where p.team_id = ? and w.team_id = p.team_id and not pc.is_done and not wc.is_done and p.due_at < ?
                 order by p.due_at, p.number, w.number
                """, rs -> {
            found.computeIfAbsent(rs.getLong("id"), id -> blocker(rs)).waiting()
                    .add(new CardRef(rs.getLong("w_id"), rs.getInt("w_number"), rs.getString("w_title")));
        }, teamId, before);
        return found.values().stream()
                .sorted(Comparator.comparingInt((ReportSignals.Blocker b) -> b.waiting().size()).reversed()).limit(3).toList();
    }

    private static ReportSignals.Blocker blocker(ResultSet rs) {
        try {
            return new ReportSignals.Blocker(new CardRef(rs.getLong("id"), rs.getInt("number"), rs.getString("title")),
                    rs.getObject("due_date", LocalDate.class), new ArrayList<>());
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** before 전에 검토 칸으로 넘어와 아직 기다리는 카드. 오래 기다린 순 */
    List<ReportSignals.Waiting> findWaitingReviews(long teamId, OffsetDateTime before) {
        return jdbc.query("""
                select t.id, t.number, t.title, (t.stage_changed_at at time zone 'Asia/Seoul')::date as since
                  from tasks t join task_columns c on c.id = t.column_id
                 where t.team_id = ? and c.stage = 'REVIEW' and t.stage_changed_at < ?
                 order by t.stage_changed_at, t.number
                """, (rs, i) -> new ReportSignals.Waiting(
                new CardRef(rs.getLong("id"), rs.getInt("number"), rs.getString("title")),
                rs.getObject("since", LocalDate.class)), teamId, before);
    }

    /** 끝나는 날이 until 까지인데 (지난 지 2주 안) 할 일이 남은 마일스톤. 빨리 끝나는 순 */
    List<ReportSignals.Milestone> findEndingMilestones(long teamId, LocalDate asOf, LocalDate until) {
        Map<Long, ReportSignals.Milestone> found = new LinkedHashMap<>();
        jdbc.query("""
                select m.id as m_id, m.title as m_title, m.end_date, t.id, t.number, t.title
                  from task_milestones m
                  join tasks t on t.milestone_id = m.id
                  join task_columns c on c.id = t.column_id
                 where m.team_id = ? and m.end_date between ? and ? and not c.is_done
                 order by m.end_date, m.position, m.id, t.due_at nulls last, t.number
                """, rs -> {
            ReportSignals.Milestone m = found.get(rs.getLong("m_id"));
            if (m == null) {
                m = new ReportSignals.Milestone(rs.getString("m_title"), rs.getObject("end_date", LocalDate.class),
                        new ArrayList<>());
                found.put(rs.getLong("m_id"), m);
            }
            m.open().add(new CardRef(rs.getLong("id"), rs.getInt("number"), rs.getString("title")));
        }, teamId, asOf.minusWeeks(2), until);
        return found.values().stream().limit(3).toList();
    }

    /** 그 주 회의의 AI 회의록에서 '더 이야기할 것' 으로 남은 것. 최근 회의부터 */
    List<ReportSignals.OpenTopic> findOpenTopics(long teamId, OffsetDateTime from, OffsetDateTime to) {
        return jdbc.query("""
                select m.id, m.title, left(d.topic, 200) as topic
                  from meetings m
                  join meeting_minutes n on n.meeting_id = m.id
                 cross join lateral jsonb_array_elements_text(
                       case when jsonb_typeof(n.summary -> 'discussing') = 'array'
                            then n.summary -> 'discussing' else '[]'::jsonb end) with ordinality d(topic, ord)
                 where m.team_id = ? and m.started_at >= ? and m.started_at < ? and btrim(d.topic) <> ''
                 order by m.started_at desc, m.id, d.ord
                 limit 5
                """, (rs, i) -> new ReportSignals.OpenTopic(rs.getLong("id"), rs.getString("title"),
                rs.getString("topic")), teamId, from, to);
    }

    // ── weekly_reports (저장된 리포트) ─────────────────────────

    /**
     * 리포트를 저장해요. 그 팀·그 주 리포트가 이미 있으면 아무것도 안 하고 빈 값을 돌려줘요.
     * 같은 DB 를 쓰는 서버가 여러 대여도 리포트는 하나만 생겨요 (unique (team_id, week_start)).
     */
    public Optional<Long> insert(long teamId, LocalDate weekStart, String contentJson) {
        return jdbc.query("""
                insert into weekly_reports (team_id, week_start, content)
                values (?, ?, cast(? as jsonb))
                on conflict (team_id, week_start) do nothing
                returning id
                """, (rs, i) -> rs.getLong("id"), teamId, weekStart, contentJson).stream().findFirst();
    }

    /** 저장한 리포트에 AI 글(한마디와 짚은 것)만 채워요 */
    public void setAiNote(long reportId, String aiComment, String insightsJson) {
        jdbc.update("""
                update weekly_reports
                   set content = content || jsonb_build_object('aiComment', cast(? as text), 'insights', cast(? as jsonb))
                 where id = ?
                """, aiComment, insightsJson, reportId);
    }

    /** 채팅에 올린 메시지를 리포트에 연결 */
    public void setMessageId(long reportId, long messageId) {
        jdbc.update("update weekly_reports set message_id = ? where id = ?", messageId, reportId);
    }

    public boolean exists(long teamId, LocalDate weekStart) {
        Boolean b = jdbc.queryForObject(
                "select exists (select 1 from weekly_reports where team_id = ? and week_start = ?)",
                Boolean.class, teamId, weekStart);
        return Boolean.TRUE.equals(b);
    }

    private static final String REPORT_SELECT =
            "select id, week_start, created_at, content::text as content from weekly_reports ";

    /** 최신 주부터 limit 개 */
    public List<StoredReport> list(long teamId, int limit) {
        return jdbc.query(REPORT_SELECT + "where team_id = ? order by week_start desc limit ?",
                (rs, i) -> toStored(rs), teamId, limit);
    }

    /** 다른 팀 리포트는 못 찾아요 (team_id 로 같이 걸러요) */
    public Optional<StoredReport> find(long teamId, long reportId) {
        return jdbc.query(REPORT_SELECT + "where team_id = ? and id = ?", (rs, i) -> toStored(rs), teamId, reportId)
                .stream().findFirst();
    }

    public Optional<StoredReport> findByWeek(long teamId, LocalDate weekStart) {
        return jdbc.query(REPORT_SELECT + "where team_id = ? and week_start = ?",
                (rs, i) -> toStored(rs), teamId, weekStart).stream().findFirst();
    }

    /**
     * 그 주 리포트가 아직 없는 팀. 그 주가 끝나기 전에 만든 팀이고, 카드가 하나라도 있는 팀만.
     * 리포트 메뉴가 없는 개인 공간과 보관한 팀은 빼요 (개인 할 일을 AI 에 보내거나 없는 대화방을 만들지 않게).
     * @param weekEnd 그 주 다음 월요일 00:00 (한국 시간)
     */
    public List<Long> findTeamsWithoutReport(LocalDate weekStart, OffsetDateTime weekEnd) {
        return jdbc.queryForList("""
                select t.id
                  from teams t
                 where t.created_at < ? and t.archived_at is null%s
                   and exists (select 1 from tasks k where k.team_id = t.id)
                   and not exists (select 1 from weekly_reports r where r.team_id = t.id and r.week_start = ?)
                 order by t.id
                """.formatted(personalColumn.ready() ? " and not t.personal" : ""), Long.class, weekEnd, weekStart);
    }

    private static StoredReport toStored(ResultSet rs) throws SQLException {
        return new StoredReport(rs.getLong("id"), rs.getObject("week_start", LocalDate.class),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("content"));
    }

    private static TaskRow toRow(ResultSet rs) throws SQLException {
        return new TaskRow(
                rs.getLong("id"),
                rs.getInt("number"),
                rs.getString("title"),
                rs.getObject("assignee_id", Long.class),
                rs.getString("assignee_name"),
                rs.getObject("due_date", LocalDate.class),
                rs.getBoolean("is_done"),
                rs.getObject("completed_at", OffsetDateTime.class));
    }
}
