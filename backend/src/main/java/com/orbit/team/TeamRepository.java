package com.orbit.team;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.orbit.common.TableCheck;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.template.StarterCards;

/** 팀 만들기·내 팀 목록·팀 정보 수정용 SQL (B 담당). teams, team_members, task_columns 를 읽고 써요 */
@Repository
public class TeamRepository {

    private final JdbcTemplate jdbc;

    private final TeamMenuRepository menuRepository;

    /** teams.personal 칸(V77)이 있는지. 없는 DB 에서는 모든 팀을 보통 팀으로 읽어요 */
    private final TableCheck personalColumn;

    public TeamRepository(JdbcTemplate jdbc, TeamMenuRepository menuRepository) {
        this.jdbc = jdbc;
        this.menuRepository = menuRepository;
        this.personalColumn = new TableCheck("orbit.teams.personal", "개인 공간", () -> {
            Integer n = jdbc.queryForObject("""
                    select count(*) from pg_attribute
                     where attrelid = to_regclass('orbit.teams') and attname = 'personal' and not attisdropped
                    """, Integer.class);
            return n != null && n == 1;
        }, Clock.systemDefaultZone());
    }

    /** 개인 공간 칸(V77)이 있는 DB 인지 */
    public boolean personalReady() {
        return personalColumn.ready();
    }

    /** SQL 에서 t.personal 대신 써요 (칸이 없는 DB 에서는 false) */
    private String personalOf(String alias) {
        return personalReady() ? alias + ".personal" : "false";
    }

    // ── 쓰기 ──────────────────────────────────────────

    /** teams 에 한 행 넣고, 새로 생긴 id 를 돌려줘요 */
    public Long insertTeam(TeamDto.CreateRequest req, Long creatorId, String slug) {
        return jdbc.queryForObject("""
                insert into teams (name, project_name, intro, template, final_deadline, created_by, slug)
                values (?, ?, ?, ?, ?, ?, ?)
                returning id
                """, Long.class,
                req.name().trim(), blankToNull(req.projectName()), blankToNull(req.intro()),
                req.template(), req.finalDeadline(), creatorId, slug);
    }

    /** 개인 공간 팀 한 행. 처음부터 personal = true 로 넣어요 (V77 이 있어야 해요) */
    public Long insertPersonalTeam(TeamDto.CreateRequest req, Long creatorId, String slug) {
        return jdbc.queryForObject("""
                insert into teams (name, project_name, intro, template, final_deadline, created_by, slug, personal)
                values (?, ?, ?, ?, ?, ?, ?, true)
                returning id
                """, Long.class,
                req.name().trim(), blankToNull(req.projectName()), blankToNull(req.intro()),
                req.template(), req.finalDeadline(), creatorId, slug);
    }

    /**
     * 사람 단위 잠금 (트랜잭션이 끝나면 풀려요). 개인 공간 만들기 · 발사가 트랜잭션 맨 처음에 잡아요.
     * users 행 for update 는 외래 키의 key share 잠금과 부딪혀서 쓰지 않아요 (설계 6-1)
     */
    public void lockPerson(Long userId) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
        }, "community-follow:" + userId);
    }

    /** team_members 에 한 행 넣어요 */
    public void insertMember(Long teamId, Long userId, String role) {
        jdbc.update("insert into team_members (team_id, user_id, role) values (?, ?, ?)", teamId, userId, role);
    }

    /** 템플릿의 기본 보드 칸(template_columns)을 이 팀의 task_columns 로 복사하고, 몇 칸 만들었는지 돌려줘요 */
    public int copyTemplateColumns(Long teamId, String templateCode) {
        return jdbc.update("""
                insert into task_columns (team_id, name, position, is_done, stage)
                select ?, c.name, c.position, c.is_done, c.stage
                  from template_columns c
                  join templates t on t.id = c.template_id
                 where t.code = ?
                 order by c.position
                """, teamId, templateCode);
    }

    /**
     * 새로 만든 팀의 할 일 칸에 시작 카드를 차례로 넣어요 (카드 번호도 이어서). 갓 만든 빈 팀에만 불러요.
     * 만든 사람은 비워 둬요: 자동으로 생긴 카드가 기여도의 '업무 생성' 점수가 되지 않게
     */
    public void insertStarterCards(Long teamId, List<StarterCards.Card> cards) {
        for (int i = 0; i < cards.size(); i++) {
            StarterCards.Card card = cards.get(i);
            jdbc.update("""
                    with made as (
                        insert into tasks (team_id, number, column_id, position, title, description)
                        select c.team_id, ?, c.id, ?, ?, ?
                          from task_columns c where c.team_id = ? and c.stage = 'TODO'
                        returning id)
                    insert into task_events (task_id, kind, message) select id, 'CREATED', '템플릿' from made
                    """, i + 1, i, card.title(), card.description(), teamId);
        }
        jdbc.update("update teams set next_task_number = ? where id = ?", cards.size() + 1, teamId);
    }

    /** 팀 정보 수정. 여행 팀의 마감일은 여행 정보의 "돌아오는 날"이라 여기서 바꾸지 않아요 (둘이 어긋나지 않게) */
    public void updateTeam(Long teamId, TeamDto.UpdateRequest req) {
        jdbc.update("""
                update teams
                   set name = ?, project_name = ?, intro = ?,
                       final_deadline = case when template = 'TRAVEL' then final_deadline else ?::date end
                 where id = ?
                """,
                req.name().trim(), blankToNull(req.projectName()), blankToNull(req.intro()),
                req.finalDeadline(), teamId);
    }

    /** 보관 / 다시 꺼내기 */
    public void setArchived(Long teamId, boolean archived) {
        jdbc.update("update teams set archived_at = case when ? then coalesce(archived_at, now()) end where id = ?",
                archived, teamId);
    }

    public void updateSlug(Long teamId, String slug) {
        jdbc.update("update teams set slug = ? where id = ?", slug, teamId);
    }

    /**
     * 팀 삭제 전에 팀원 행을 모두 잠그고 user id → 역할을 돌려줘요.
     * 다른 잠금(팀장 넘기기·내보내기·할 일 배정)과 같은 순서(user id 오름차순)라서 교착이 안 생겨요.
     */
    public Map<Long, String> lockMembers(Long teamId) {
        Map<Long, String> roles = new LinkedHashMap<>();
        jdbc.query("select user_id, role from team_members where team_id = ? order by user_id for update",
                rs -> {
                    roles.put(rs.getLong("user_id"), rs.getString("role"));
                }, teamId);
        return roles;
    }

    /** 내 팀원 행 하나를 잠가요. 팀 삭제와 같은 순서(팀원 행 → 팀 행)라서 교착이 안 생겨요. 팀원이 아니면 거절 */
    public void lockMember(Long teamId, Long userId) {
        if (jdbc.queryForList("select role from team_members where team_id = ? and user_id = ? for update",
                String.class, teamId, userId).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_TEAM_MEMBER);
        }
    }

    /** 팀원 행 다음에 팀 행을 잠가요. 그 뒤로는 이 팀에 새 파일·사진이 붙지 않아요 */
    public void lockTeam(Long teamId) {
        jdbc.queryForList("select id from teams where id = ? for update", Long.class, teamId);
    }

    /**
     * 발사가 팀 행을 잠가요 (FOR NO KEY UPDATE: 폴더 만들기 · 업로드가 쥔 KEY SHARE 와 부딪히지 않아요).
     * 팀이 없으면 false
     */
    public boolean lockTeamForFollow(Long teamId) {
        return !jdbc.queryForList("select id from teams where id = ? for no key update", Long.class, teamId)
                .isEmpty();
    }

    /** 팀을 지우기 전에 폴더 → 파일 행을 번호순으로 잠가요 (휴지통 비우기와 같은 순서라 서로 기다리지 않아요) */
    public void lockCloud(Long teamId) {
        jdbc.queryForList("select id from folders where team_id = ? order by id for update", Long.class, teamId);
        jdbc.queryForList("select id from files where team_id = ? order by id for update", Long.class, teamId);
    }

    /** 이 팀 파일의 id (휴지통 포함) */
    public List<Long> fileIds(Long teamId) {
        return jdbc.queryForList("select id from files where team_id = ?", Long.class, teamId);
    }

    /** 파일 버전·회의 녹화·여행 사진·1대1 대화 파일·프로젝트 프로필 사진의 저장 위치. 문서 미리보기 것은 DocumentPreviewService 가 알려 줘요 */
    public List<String> storageKeys(Long teamId) {
        List<String> keys = new ArrayList<>(jdbc.queryForList("""
                select v.storage_key from file_versions v join files f on f.id = v.file_id where f.team_id = ?
                union all
                select r.storage_key from meeting_recordings r join meetings m on m.id = r.meeting_id where m.team_id = ?""",
                String.class, teamId, teamId));
        // 여행 표는 아직 없는 DB 도 있어요
        if (TableCheck.exists(jdbc, "trip_info")) {
            keys.addAll(jdbc.queryForList(
                    "select cover_storage_key from trip_info where team_id = ? and cover_storage_key is not null",
                    String.class, teamId));
        }
        if (TableCheck.exists(jdbc, "trip_photos")) {
            keys.addAll(jdbc.queryForList("select storage_key from trip_photos where team_id = ?",
                    String.class, teamId));
        }
        // 1대1 대화로 보낸 파일 (대화는 팀을 지우면 같이 지워져요)
        if (TableCheck.hasColumn(jdbc, "dm_threads", "team_id")) {
            keys.addAll(jdbc.queryForList("""
                    select m.file_key from dm_messages m join dm_threads t on t.id = m.thread_id
                     where t.team_id = ? and m.file_key is not null""", String.class, teamId));
        }
        if (TableCheck.exists(jdbc, "team_member_profiles")) {
            keys.addAll(jdbc.queryForList("""
                    select avatar_storage_key from team_member_profiles
                     where team_id = ? and avatar_storage_key is not null""", String.class, teamId));
        }
        return keys;
    }

    /** 팀 삭제 (팀원·보드 칸·카드 등은 on delete cascade 로 같이 지워져요) */
    public void deleteTeam(Long teamId) {
        jdbc.update("delete from teams where id = ?", teamId);
    }

    // ── 읽기 ──────────────────────────────────────────

    public boolean templateExists(String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from templates where code = ?)", Boolean.class, code));
    }

    public boolean slugExists(String slug) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from teams where slug = ?)", Boolean.class, slug));
    }

    /** 내 개인 공간 (내가 만든 personal 팀). 칸이 없는 DB 면 없음 */
    public Optional<TeamBrief> findPersonal(Long userId) {
        if (!personalReady()) {
            return Optional.empty();
        }
        return jdbc.query("select id, name from teams where created_by = ? and personal",
                (rs, i) -> new TeamBrief(rs.getLong("id"), rs.getString("name")), userId).stream().findFirst();
    }

    /** 개인 공간인지 (없는 팀이면 false) */
    /**
     * 보관한 팀인지. 팀 행을 share 로 잠가서, 가입 신청을 넣는 동안 보관하기가 기다려요 (신청끼리는 서로 막지 않아요).
     * 쓰기 트랜잭션 안에서만 부르세요
     */
    public boolean lockArchived(Long teamId) {
        return jdbc.queryForList("select archived_at is not null from teams where id = ? for share", Boolean.class, teamId)
                .contains(true);
    }

    /** 보관한 팀인지 (잠그지 않아요) */
    public boolean isArchived(Long teamId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from teams where id = ? and archived_at is not null)", Boolean.class, teamId));
    }

    public boolean isPersonal(Long teamId) {
        if (!personalReady()) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from teams where id = ? and personal)", Boolean.class, teamId));
    }

    /** 발사로 카드를 넣을 수 있는 팀의 조건 (me = 내 team_members 행, t = teams) */
    private String followTargetWhere() {
        return "me.user_id = ? and me.role in ('LEADER', 'MANAGER') and t.archived_at is null"
                + " and t.template <> 'TRAVEL' and not " + personalOf("t")
                + " and not exists (select 1 from contracts c where c.workspace_team_id = t.id)";
    }

    /**
     * 발사로 카드를 넣을 수 있는 내 팀: 내가 팀장 · 관리자이고, 보관 · 여행 · 외주 작업 공간 · 개인 공간이 아닌 팀.
     * 개인 공간은 화면에 따로 보여요. 외주 작업 공간(contracts.workspace_team_id)은 커뮤니티가 직접 읽지 않고 여기서만 봐요
     */
    public List<TeamBrief> findFollowTargets(Long userId) {
        return jdbc.query("select t.id, t.name from team_members me join teams t on t.id = me.team_id where "
                        + followTargetWhere() + " order by t.id desc",
                (rs, i) -> new TeamBrief(rs.getLong("id"), rs.getString("name")), userId);
    }

    /** 이 팀이 위 조건에 맞는지 (없는 팀이면 false) */
    public boolean isFollowTarget(Long teamId, Long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from team_members me "
                        + "join teams t on t.id = me.team_id where " + followTargetWhere() + " and t.id = ?)",
                Boolean.class, userId, teamId));
    }

    /** 팀 id 와 이름만 */
    public record TeamBrief(long id, String name) {
    }

    public String findSlug(Long teamId) {
        return jdbc.queryForObject("select slug from teams where id = ?", String.class, teamId);
    }

    public boolean userExists(Long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from users where id = ?)", Boolean.class, userId));
    }

    /** 내가 속한 팀 목록 (최근 만든 팀이 위) */
    public List<TeamDto.MyTeam> findByMember(Long userId) {
        return jdbc.query("""
                select t.id, t.name, t.project_name, t.intro, t.template, tp.name as template_name,
                       t.final_deadline, t.created_at, me.role as my_role, %s as personal,
                       t.features -> 'menus' as menus, me.hidden_menus, t.slug, t.image_url, t.archived_at,
                       (select c.id from contracts c where c.workspace_team_id = t.id order by c.id desc limit 1) as contract_id,
                       (select count(*) from team_members m where m.team_id = t.id) as member_count,
                       (select count(*) from task_columns c where c.team_id = t.id) as column_count
                  from team_members me
                  join teams t on t.id = me.team_id
                  left join templates tp on tp.code = t.template
                 where me.user_id = ?
                 order by personal desc, t.id desc
                """.formatted(personalOf("t")), (rs, i) -> new TeamDto.MyTeam(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("project_name"),
                rs.getString("intro"),
                rs.getString("template"),
                rs.getString("template_name"),
                rs.getObject("final_deadline", LocalDate.class),
                rs.getString("my_role"),
                rs.getInt("member_count"),
                rs.getInt("column_count"),
                rs.getObject("created_at", OffsetDateTime.class),
                menuRepository.parseMenus(rs.getString("menus"), TeamMenus.kindOf(rs.getString("template"), rs.getBoolean("personal"))),
                menuRepository.parseHidden(rs.getString("hidden_menus"), TeamMenus.kindOf(rs.getString("template"), rs.getBoolean("personal"))),
                rs.getString("slug"),
                rs.getString("image_url"),
                rs.getObject("archived_at", OffsetDateTime.class),
                rs.getObject("contract_id", Long.class),
                rs.getBoolean("personal")), userId);
    }

    /** 팀 한 행 (없으면 빈 목록) */
    public List<TeamDto.TeamRow> findTeam(Long teamId) {
        return jdbc.query("""
                select t.id, t.name, t.project_name, t.intro, t.template, tp.name as template_name,
                       t.final_deadline, t.sprint_length_days, t.next_task_number, t.created_by, t.created_at,
                       t.slug, %s as personal
                  from teams t
                  left join templates tp on tp.code = t.template
                 where t.id = ?
                """.formatted(personalOf("t")), (rs, i) -> toTeamRow(rs), teamId);
    }

    public List<TeamDto.MemberRow> findMembers(Long teamId) {
        return jdbc.query("""
                select m.team_id, m.user_id, member_name(m.team_id, u.id) as user_name, m.role, m.joined_at
                  from team_members m
                  join users u on u.id = m.user_id
                 where m.team_id = ?
                 order by case m.role when 'LEADER' then 0 else 1 end, m.joined_at
                """, (rs, i) -> new TeamDto.MemberRow(
                rs.getLong("team_id"),
                rs.getLong("user_id"),
                rs.getString("user_name"),
                rs.getString("role"),
                rs.getObject("joined_at", OffsetDateTime.class)), teamId);
    }

    public List<TeamDto.ColumnRow> findColumns(Long teamId) {
        return jdbc.query("""
                select id, team_id, name, position, is_done
                  from task_columns
                 where team_id = ?
                 order by position, id
                """, (rs, i) -> new TeamDto.ColumnRow(
                rs.getLong("id"),
                rs.getLong("team_id"),
                rs.getString("name"),
                rs.getInt("position"),
                rs.getBoolean("is_done")), teamId);
    }

    private static TeamDto.TeamRow toTeamRow(ResultSet rs) throws SQLException {
        return new TeamDto.TeamRow(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("project_name"),
                rs.getString("intro"),
                rs.getString("template"),
                rs.getString("template_name"),
                rs.getObject("final_deadline", LocalDate.class),
                rs.getInt("sprint_length_days"),
                rs.getInt("next_task_number"),
                rs.getObject("created_by", Long.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("slug"),
                rs.getBoolean("personal"));
    }


    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
