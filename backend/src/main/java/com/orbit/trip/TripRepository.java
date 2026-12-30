package com.orbit.trip;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;

/** trip_* 표 읽고 쓰기 (여행 템플릿) */
@Repository
public class TripRepository {

    private final JdbcTemplate jdbc;
    private final TableCheck tables;
    /** 2차 마이그레이션(V60): 각자 챙기기 등. 없으면 그 기능만 꺼요 */
    private final TableCheck v2;
    /** 3차 마이그레이션(V67): 예상 경비 */
    private final TableCheck estimateTable;

    public TripRepository(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.tables = new TableCheck("trip_info", "여행 템플릿",
                () -> TableCheck.exists(jdbc, "trip_packing_items"), clock);
        this.v2 = new TableCheck("trip_packing_checks", "여행 2차 (준비물 각자 챙기기)",
                () -> TableCheck.exists(jdbc, "trip_packing_checks"), clock);
        this.estimateTable = new TableCheck("trip_expense_estimates", "여행 경비 · 예상 경비",
                () -> TableCheck.exists(jdbc, "trip_expense_estimates"), clock);
    }

    /** 예상 경비 표(V67)가 있는지. 없으면 예상 경비만 꺼요 */
    public boolean estimatesReady() {
        return estimateTable.ready();
    }

    /** 2차 마이그레이션(V60)을 적용했는지 */
    public boolean v2Ready() {
        return v2.ready();
    }

    /** 마이그레이션(V58)을 적용했는지. 아니면 여행 기능만 꺼요 */
    public boolean ready() {
        return tables.ready();
    }

    public String teamName(long teamId) {
        return jdbc.query("select name from teams where id = ?", (rs, i) -> rs.getString(1), teamId)
                .stream().findFirst().orElse(null);
    }

    public String teamTemplate(long teamId) {
        return jdbc.query("select template from teams where id = ?", (rs, i) -> rs.getString(1), teamId)
                .stream().findFirst().orElse(null);
    }

    // ── 여행 정보 ─────────────────────────────────────

    /** 대표 사진 정보까지 담은 행 */
    public record InfoRow(long teamId, String destination, String regionCode, LocalDate startDate, LocalDate endDate,
                          long budget, String coverToken, String coverStorageKey, boolean packingSeeded,
                          boolean autoDone) {

        public InfoRow(long teamId, String destination, String regionCode, LocalDate startDate, LocalDate endDate,
                       long budget, String coverToken, String coverStorageKey, boolean packingSeeded) {
            this(teamId, destination, regionCode, startDate, endDate, budget, coverToken, coverStorageKey,
                    packingSeeded, false);
        }
    }

    /** 행이 없으면 빈 행을 만들어요 (여러 사람이 동시에 열어도 하나만) */
    public InfoRow info(long teamId) {
        jdbc.update("insert into trip_info (team_id) values (?) on conflict (team_id) do nothing", teamId);
        return jdbc.queryForObject("""
                select team_id, destination, region_code, start_date, end_date, budget,
                       cover_token, cover_storage_key, packing_seeded,\s""" + (v2Ready() ? "auto_done " : "false as auto_done ") + """
                  from trip_info where team_id = ?""", (rs, i) -> new InfoRow(
                rs.getLong("team_id"), rs.getString("destination"), rs.getString("region_code"),
                rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
                rs.getLong("budget"), rs.getString("cover_token"), rs.getString("cover_storage_key"),
                rs.getBoolean("packing_seeded"), rs.getBoolean("auto_done")), teamId);
    }

    /** 자동 완료 켜기·끄기 (팀 전체) */
    public void setAutoDone(long teamId, boolean on) {
        jdbc.update("update trip_info set auto_done = ?, updated_at = now() where team_id = ?", on, teamId);
    }

    /**
     * 끝난 일정을 완료로 바꿔요 (자동 완료가 켜진 팀만). 끝 = 시작 + 소요 시간, 소요 시간이 없으면 시작 시간,
     * 시간이 없으면 그날이 지나면 (한국 시간). 사람이 직접 푼 일정(auto_skip)은 빼요.
     * 한 번의 update 라 여러 사람이 동시에 불러도 같은 일정은 한 번만 바뀌어요 (먼저 바꾼 쪽이 done = true 로 만들면
     * 뒤에 온 쪽은 where done = false 에 걸려서 건너뛰어요). 바뀐 일정 수를 돌려줘요.
     */
    public int autoComplete(long teamId, LocalDate today, java.time.LocalDateTime now) {
        if (!v2Ready()) {
            return 0;
        }
        return jdbc.update("""
                update trip_schedule_items s
                   set done = true, auto_checked = true
                 where s.team_id = ? and s.done = false and s.auto_skip = false
                   and exists (select 1 from trip_info i where i.team_id = s.team_id and i.auto_done)
                   and ((s.start_time is null and s.day < ?)
                     or (s.start_time is not null
                         and s.day + s.start_time + make_interval(mins => coalesce(s.duration_minutes, 0)) <= ?))""",
                teamId, today, java.sql.Timestamp.valueOf(now));
    }

    public void updateInfo(long teamId, String destination, String regionCode, LocalDate start, LocalDate end,
                           Long budget) {
        jdbc.update("""
                update trip_info set destination = ?, region_code = ?, start_date = ?, end_date = ?,
                       budget = coalesce(?::bigint, budget), updated_at = now()
                 where team_id = ?""", destination, regionCode, start, end, budget, teamId);
        // 휴대폰 홈 · 캘린더 · 마감 위젯은 팀의 최종 마감일을 "돌아오는 날"로 보여 줘요. 둘이 어긋나지 않게 같이 바꿔요
        jdbc.update("update teams set final_deadline = ? where id = ? and final_deadline is distinct from ?",
                end, teamId, end);
    }

    /** 날씨 지역만 바꿔요. 여행지는 비어 있을 때만 채워요 (기간·예산은 건드리지 않아요) */
    public void updateRegion(long teamId, String regionCode, String destination) {
        jdbc.update("""
                update trip_info set region_code = ?, destination = coalesce(destination, ?), updated_at = now()
                 where team_id = ?""", regionCode, blank(destination), teamId);
    }

    /** 대표 사진을 바꾸기 전에 여행 정보 행을 잠그고 지금 사진의 저장 위치를 읽어요 (없으면 null) */
    public String lockCover(long teamId) {
        jdbc.update("insert into trip_info (team_id) values (?) on conflict (team_id) do nothing", teamId);
        return jdbc.queryForObject("select cover_storage_key from trip_info where team_id = ? for update",
                String.class, teamId);
    }

    public void updateCover(long teamId, String token, String storageKey, String mime) {
        jdbc.update("""
                update trip_info set cover_token = ?, cover_storage_key = ?, cover_mime_type = ?, updated_at = now()
                 where team_id = ?""", token, storageKey, mime, teamId);
    }

    public record Cover(String storageKey, String mimeType) {
    }

    public Optional<Cover> cover(String token) {
        return jdbc.query("select cover_storage_key, cover_mime_type from trip_info where cover_token = ?",
                (rs, i) -> new Cover(rs.getString(1), rs.getString(2)), token).stream().findFirst();
    }

    // ── 일정 ───────────────────────────────────────

    private static final String SCHEDULE_COLUMNS = """
            id, day, position, start_time, duration_minutes, title, place_name, place_id, kind, memo, done""";

    private String scheduleColumns() {
        return SCHEDULE_COLUMNS + (v2Ready() ? ", auto_checked, kind_label" : ", false as auto_checked, null as kind_label");
    }

    /** 날짜 → 시작 시간 순. 시간이 없는 일정은 그날 맨 뒤에, 그것들끼리는 손으로 정한 순서(position)대로 */
    private static final String SCHEDULE_ORDER = " order by day, start_time nulls last, position, id";

    public List<TripDtos.ScheduleItem> schedule(long teamId) {
        return jdbc.query("select " + scheduleColumns() + " from trip_schedule_items where team_id = ?" + SCHEDULE_ORDER,
                this::scheduleRow, teamId);
    }

    public List<TripDtos.ScheduleItem> scheduleOfDay(long teamId, LocalDate day) {
        return jdbc.query("select " + scheduleColumns() + " from trip_schedule_items where team_id = ? and day = ?"
                + SCHEDULE_ORDER, this::scheduleRow, teamId, day);
    }

    /** 같은 팀·같은 날짜의 일정 저장을 한 번에 하나씩 (두 사람이 동시에 겹치는 시간을 넣지 못하게). 트랜잭션이 끝나면 풀려요 */
    public void lockScheduleDay(long teamId, LocalDate day) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
                "orbit-trip-schedule:" + teamId + ":" + day);
    }

    /** 고치는 동안 이 일정을 잠가요 (두 사람이 서로 다른 칸을 동시에 고쳐도 둘 다 남게). 트랜잭션이 끝나면 풀려요 */
    public void lockScheduleItem(long teamId, long id) {
        jdbc.query("select id from trip_schedule_items where team_id = ? and id = ? for update",
                (RowCallbackHandler) rs -> { }, teamId, id);
    }

    public Optional<TripDtos.ScheduleItem> scheduleItem(long teamId, long id) {
        return jdbc.query("select " + scheduleColumns() + " from trip_schedule_items where team_id = ? and id = ?",
                this::scheduleRow, teamId, id).stream().findFirst();
    }

    public long insertSchedule(long teamId, long userId, TripDtos.ScheduleRequest r, String kind) {
        long id = insertScheduleRow(teamId, userId, r, kind);
        setKindLabel(teamId, id, r.kindLabel());
        return id;
    }

    /** (V60) 직접 입력한 종류 */
    private void setKindLabel(long teamId, long id, String label) {
        if (v2Ready()) {
            jdbc.update("update trip_schedule_items set kind_label = ? where team_id = ? and id = ?", blank(label), teamId, id);
        }
    }

    private long insertScheduleRow(long teamId, long userId, TripDtos.ScheduleRequest r, String kind) {
        return jdbc.queryForObject("""
                insert into trip_schedule_items
                       (team_id, day, position, start_time, duration_minutes, title, place_name, place_id, kind, memo,
                        created_by)
                values (?, ?, (select coalesce(max(position), 0) + 1 from trip_schedule_items where team_id = ? and day = ?),
                        ?, ?, ?, ?, ?, ?, ?, ?)
                returning id""", Long.class,
                teamId, r.day(), teamId, r.day(), time(r.startTime()), r.durationMinutes(), r.title().strip(),
                blank(r.placeName()), r.placeId(), kind, blank(r.memo()), userId);
    }

    /**
     * 날짜가 바뀌면 그 날짜의 맨 뒤로 옮겨요.
     * (V60) 날짜·시간·소요 시간이 바뀌면 자동 완료 대상으로 되돌리고, 자동으로 완료됐던 일정이면 다시 안 한 일정으로 돌려요
     */
    public void updateSchedule(long teamId, long id, TripDtos.ScheduleRequest r, String kind, boolean dayChanged) {
        if (v2Ready()) {
            Time start = time(r.startTime());
            jdbc.update("""
                    update trip_schedule_items
                       set auto_skip = case when changed then false else auto_skip end,
                           done = case when changed and auto_checked then false else done end,
                           auto_checked = case when changed then false else auto_checked end
                      from (select (day is distinct from ? or start_time is distinct from ?
                                    or duration_minutes is distinct from ?) as changed
                              from trip_schedule_items where team_id = ? and id = ?) c
                     where team_id = ? and id = ?""",
                    r.day(), start, r.durationMinutes(), teamId, id, teamId, id);
        }
        jdbc.update("""
                update trip_schedule_items
                   set day = ?, start_time = ?, duration_minutes = ?, title = ?, place_name = ?, place_id = ?, kind = ?,
                       memo = ?,
                       position = case when ? then (select coalesce(max(position), 0) + 1 from trip_schedule_items
                                                     where team_id = ? and day = ?) else position end
                 where team_id = ? and id = ?""",
                r.day(), time(r.startTime()), r.durationMinutes(), r.title().strip(), blank(r.placeName()),
                r.placeId(), kind, blank(r.memo()), dayChanged, teamId, r.day(), teamId, id);
        setKindLabel(teamId, id, r.kindLabel());
    }

    /** 사람이 직접 체크·해제. (V60) 직접 푼 일정은 자동 완료에서 빼요 */
    public void setScheduleDone(long teamId, long id, boolean done) {
        if (v2Ready()) {
            jdbc.update("update trip_schedule_items set done = ?, auto_checked = false, auto_skip = ? where team_id = ? and id = ?",
                    done, !done, teamId, id);
            return;
        }
        jdbc.update("update trip_schedule_items set done = ? where team_id = ? and id = ?", done, teamId, id);
    }

    public void deleteSchedule(long teamId, long id) {
        jdbc.update("delete from trip_schedule_items where team_id = ? and id = ?", teamId, id);
    }

    public List<Long> scheduleIdsOfDay(long teamId, LocalDate day) {
        return jdbc.queryForList("select id from trip_schedule_items where team_id = ? and day = ?"
                + " order by start_time nulls last, position, id",
                Long.class, teamId, day);
    }

    public void setSchedulePosition(long teamId, long id, int position) {
        jdbc.update("update trip_schedule_items set position = ? where team_id = ? and id = ?", position, teamId, id);
    }

    /** 있으면 일정을 저장할 때까지 지우지 못하게 잡아 둬요 */
    public boolean placeExists(long teamId, long placeId) {
        return !jdbc.queryForList("select id from trip_places where team_id = ? and id = ? for key share", Long.class,
                teamId, placeId).isEmpty();
    }

    private TripDtos.ScheduleItem scheduleRow(ResultSet rs, int i) throws SQLException {
        Time t = rs.getTime("start_time");
        return new TripDtos.ScheduleItem(
                rs.getLong("id"), rs.getObject("day", LocalDate.class), rs.getInt("position"),
                t == null ? null : t.toLocalTime(), (Integer) rs.getObject("duration_minutes"),
                rs.getString("title"), rs.getString("place_name"), (Long) rs.getObject("place_id"),
                rs.getString("kind"), rs.getString("memo"), rs.getBoolean("done"), rs.getBoolean("auto_checked"),
                rs.getString("kind_label"));
    }

    // ── 경비 ───────────────────────────────────────

    /** 낸 사람 이름은 서비스에서 붙여요 */
    public List<TripDtos.Expense> expenses(long teamId) {
        return jdbc.query("""
                select id, spent_on, category, title, amount, paid_by, memo
                  from trip_expenses where team_id = ? order by spent_on desc, id desc""",
                (rs, i) -> new TripDtos.Expense(rs.getLong("id"), rs.getObject("spent_on", LocalDate.class),
                        rs.getString("category"), rs.getString("title"), rs.getLong("amount"),
                        (Long) rs.getObject("paid_by"), null, rs.getString("memo")), teamId);
    }

    /** 고치려는 지출을 잠그고 지금 값을 읽어요 */
    public Optional<TripDtos.Expense> lockExpense(long teamId, long id) {
        return jdbc.query("""
                select id, spent_on, category, title, amount, paid_by, memo
                  from trip_expenses where team_id = ? and id = ? for update""",
                (rs, i) -> new TripDtos.Expense(rs.getLong("id"), rs.getObject("spent_on", LocalDate.class),
                        rs.getString("category"), rs.getString("title"), rs.getLong("amount"),
                        (Long) rs.getObject("paid_by"), null, rs.getString("memo")), teamId, id).stream().findFirst();
    }

    /** 지출의 지금 낸 사람. 지출이 없으면 빈 값, 낸 사람이 없으면 Optional.of(Optional.empty()) */
    public Optional<Optional<Long>> expensePaidBy(long teamId, long id) {
        return jdbc.query("select paid_by from trip_expenses where team_id = ? and id = ?",
                (rs, i) -> Optional.ofNullable((Long) rs.getObject("paid_by")), teamId, id).stream().findFirst();
    }

    public boolean expenseExists(long teamId, long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from trip_expenses where team_id = ? and id = ?)", Boolean.class, teamId, id));
    }

    public long insertExpense(long teamId, long userId, TripDtos.ExpenseRequest r) {
        return jdbc.queryForObject("""
                insert into trip_expenses (team_id, spent_on, category, title, amount, paid_by, memo, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                teamId, r.spentOn(), r.category(), r.title().strip(), r.amount(), r.paidBy(), blank(r.memo()), userId);
    }

    public void updateExpense(long teamId, long id, TripDtos.ExpenseRequest r) {
        jdbc.update("""
                update trip_expenses set spent_on = ?, category = ?, title = ?, amount = ?, paid_by = ?, memo = ?
                 where team_id = ? and id = ?""",
                r.spentOn(), r.category(), r.title().strip(), r.amount(), r.paidBy(), blank(r.memo()), teamId, id);
    }

    public void deleteExpense(long teamId, long id) {
        jdbc.update("delete from trip_expenses where team_id = ? and id = ?", teamId, id);
    }

    // ── 예상 경비 ──────────────────────────────────

    public List<TripDtos.Estimate> estimates(long teamId) {
        return jdbc.query("""
                select id, category, title, amount, memo
                  from trip_expense_estimates where team_id = ? order by id""",
                (rs, i) -> new TripDtos.Estimate(rs.getLong("id"), rs.getString("category"), rs.getString("title"),
                        rs.getLong("amount"), rs.getString("memo")), teamId);
    }

    /** 고치려는 예상 경비를 잠그고 지금 값을 읽어요 */
    public Optional<TripDtos.Estimate> lockEstimate(long teamId, long id) {
        return jdbc.query("""
                select id, category, title, amount, memo
                  from trip_expense_estimates where team_id = ? and id = ? for update""",
                (rs, i) -> new TripDtos.Estimate(rs.getLong("id"), rs.getString("category"), rs.getString("title"),
                        rs.getLong("amount"), rs.getString("memo")), teamId, id).stream().findFirst();
    }

    public boolean estimateExists(long teamId, long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from trip_expense_estimates where team_id = ? and id = ?)", Boolean.class,
                teamId, id));
    }

    public long insertEstimate(long teamId, long userId, TripDtos.EstimateRequest r) {
        return jdbc.queryForObject("""
                insert into trip_expense_estimates (team_id, category, title, amount, memo, created_by)
                values (?, ?, ?, ?, ?, ?) returning id""", Long.class,
                teamId, r.category(), r.title().strip(), r.amount(), blank(r.memo()), userId);
    }

    public void updateEstimate(long teamId, long id, TripDtos.EstimateRequest r) {
        jdbc.update("""
                update trip_expense_estimates set category = ?, title = ?, amount = ?, memo = ?
                 where team_id = ? and id = ?""",
                r.category(), r.title().strip(), r.amount(), blank(r.memo()), teamId, id);
    }

    public void deleteEstimate(long teamId, long id) {
        jdbc.update("delete from trip_expense_estimates where team_id = ? and id = ?", teamId, id);
    }

    public long spent(long teamId) {
        Long n = jdbc.queryForObject("select coalesce(sum(amount), 0) from trip_expenses where team_id = ?",
                Long.class, teamId);
        return n == null ? 0 : n;
    }

    // ── 준비물 ─────────────────────────────────────

    /** 준비물 행. personal 이면 done 은 쓰지 않고, 챙긴 사람은 {@link #packingChecks} 로 따로 읽어요 */
    public List<TripDtos.PackingItem> packing(long teamId) {
        if (!v2Ready()) {
            return jdbc.query("""
                    select id, category, name, done, assignee_id
                      from trip_packing_items where team_id = ? order by position, id""",
                    (rs, i) -> new TripDtos.PackingItem(rs.getLong("id"), rs.getString("category"), rs.getString("name"),
                            rs.getBoolean("done"), (Long) rs.getObject("assignee_id"), null), teamId);
        }
        return jdbc.query("""
                select id, category, name, done, assignee_id, personal
                  from trip_packing_items where team_id = ? order by position, id""",
                (rs, i) -> new TripDtos.PackingItem(rs.getLong("id"), rs.getString("category"), rs.getString("name"),
                        rs.getBoolean("done"), (Long) rs.getObject("assignee_id"), null,
                        rs.getBoolean("personal"), List.of()), teamId);
    }

    /** 각자 챙기기: 준비물 id → 챙긴 사람 id 들 */
    public java.util.Map<Long, List<Long>> packingChecks(long teamId) {
        java.util.Map<Long, List<Long>> result = new java.util.HashMap<>();
        if (!v2Ready()) {
            return result;
        }
        jdbc.query("""
                select c.item_id, c.user_id
                  from trip_packing_checks c join trip_packing_items p on p.id = c.item_id
                 where p.team_id = ? order by c.checked_at""",
                (ResultSet rs) -> {
                    result.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>()).add(rs.getLong(2));
                }, teamId);
        return result;
    }

    /** 각자 챙기기: 내 챙김 켜기·끄기 (여러 번 눌러도 한 행) */
    public void setPackingCheck(long itemId, long userId, boolean checked) {
        if (checked) {
            jdbc.update("insert into trip_packing_checks (item_id, user_id) values (?, ?) on conflict do nothing", itemId, userId);
        } else {
            jdbc.update("delete from trip_packing_checks where item_id = ? and user_id = ?", itemId, userId);
        }
    }

    /** 예전에 만든 "각자 챙기기" 준비물을 함께 챙기기로 바꿔요. 한 사람이라도 챙겼으면 챙긴 것으로 (바꿀 것이 없으면 아무 일도 안 해요) */
    public void sharePersonalPacking(long teamId) {
        if (!v2Ready()) {
            return;
        }
        jdbc.update("""
                update trip_packing_items p
                   set personal = false,
                       done = exists (select 1 from trip_packing_checks c where c.item_id = p.id)
                 where p.team_id = ? and p.personal""", teamId);
    }

    /** 각자 ↔ 함께 바꾸기: 챙김·담당자를 비우고, 사람마다 챙긴 기록도 지워요 */
    public void setPackingPersonal(long teamId, long id, boolean personal) {
        jdbc.update("update trip_packing_items set personal = ?, done = false, assignee_id = null where team_id = ? and id = ?",
                personal, teamId, id);
        jdbc.update("delete from trip_packing_checks where item_id = ?", id);
    }

    public Optional<TripDtos.PackingItem> packingItem(long teamId, long id) {
        return packing(teamId).stream().filter(p -> p.id() == id).findFirst();
    }

    /** 기본 준비물: 처음 한 번만 (packing_seeded 를 먼저 바꿔서 동시에 열어도 한 번만 들어가요) */
    public void seedPackingOnce(long teamId, List<String[]> defaults) {
        int changed = jdbc.update(
                "update trip_info set packing_seeded = true where team_id = ? and packing_seeded = false", teamId);
        if (changed == 0) {
            return;
        }
        boolean personalReady = v2Ready();
        int position = 1;
        for (String[] item : defaults) {
            boolean personal = item.length > 2 && "P".equals(item[2]);
            if (personalReady) {
                jdbc.update("insert into trip_packing_items (team_id, category, name, position, personal) values (?, ?, ?, ?, ?)",
                        teamId, item[0], item[1], position++, personal);
            } else {
                jdbc.update("insert into trip_packing_items (team_id, category, name, position) values (?, ?, ?, ?)",
                        teamId, item[0], item[1], position++);
            }
        }
    }

    public long insertPacking(long teamId, String category, String name, Long assigneeId) {
        return insertPacking(teamId, category, name, assigneeId, false);
    }

    public long insertPacking(long teamId, String category, String name, Long assigneeId, boolean personal) {
        if (personal && v2Ready()) {
            return jdbc.queryForObject("""
                    insert into trip_packing_items (team_id, category, name, position, personal)
                    values (?, ?, ?, (select coalesce(max(position), 0) + 1 from trip_packing_items where team_id = ?), true)
                    returning id""", Long.class, teamId, category, name, teamId);
        }
        return jdbc.queryForObject("""
                insert into trip_packing_items (team_id, category, name, assignee_id, position)
                values (?, ?, ?, ?, (select coalesce(max(position), 0) + 1 from trip_packing_items where team_id = ?))
                returning id""", Long.class, teamId, category, name, assigneeId, teamId);
    }

    public void updatePacking(long teamId, long id, boolean done, Long assigneeId) {
        jdbc.update("update trip_packing_items set done = ?, assignee_id = ? where team_id = ? and id = ?",
                done, assigneeId, teamId, id);
    }

    public void deletePacking(long teamId, long id) {
        jdbc.update("delete from trip_packing_items where team_id = ? and id = ?", teamId, id);
    }

    private static Time time(LocalTime t) {
        return t == null ? null : Time.valueOf(t.withSecond(0).withNano(0));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
