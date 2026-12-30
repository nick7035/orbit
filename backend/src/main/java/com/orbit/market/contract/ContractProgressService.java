package com.orbit.market.contract;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 외주 작업 현황 (의뢰인도 보는 읽기 전용).
 * 의뢰인은 팀 공간에 들어가지 않지만, 작업자 팀이 할 일 보드에서 어디까지 했는지는 볼 수 있어야 믿고 맡길 수 있어요.
 * 카드 제목·단계·담당자·마감·체크리스트 진행과 최근 움직임만 보여 주고, 카드 설명·댓글·채팅·파일은 보여 주지 않아요.
 */
@Service
public class ContractProgressService {

    private static final int RECENT = 8;

    private final ContractRepository contracts;
    private final JdbcTemplate jdbc;

    public ContractProgressService(ContractRepository contracts, JdbcTemplate jdbc) {
        this.contracts = contracts;
        this.jdbc = jdbc;
    }

    public record Card(int number, String title, String stage, String assigneeName, LocalDate dueDate, boolean overdue,
                       String priority, int checklistDone, int checklistTotal, OffsetDateTime completedAt,
                       Integer step, boolean handIn) { // step: 몇 단계의 할 일인지 (라벨 "n단계", 없으면 null), handIn: 작업물 보내기 카드
    }

    public record Column(String name, String stage, List<Card> cards) {
    }

    public record Activity(String kind, int number, String title, String actorName, OffsetDateTime at) {
    }

    public record Stats(int total, int done, int review, int inProgress, int todo, int overdue, int pct) {
    }

    public record Progress(boolean available, String teamName, Stats stats, List<Column> columns, List<Activity> recent,
                           OffsetDateTime lastActivityAt) {
        static Progress none() {
            return new Progress(false, null, null, List.of(), List.of(), null);
        }
    }

    @Transactional(readOnly = true)
    public Progress get(long contractId, long userId) {
        ContractRepository.ContractRow c = contracts.findContract(contractId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
        // 의뢰인·작업자가 아니면 외주가 없는 것처럼
        contracts.roleOf(c, userId).orElseThrow(() -> new BusinessException(ErrorCode.CONTRACT_NOT_FOUND));
        Long teamId = contracts.workspaceTeamOf(contractId).orElse(null);
        if (teamId == null) {
            return Progress.none();
        }
        String teamName = jdbc.query("select name from teams where id = ?", (rs, i) -> rs.getString(1), teamId)
                .stream().findFirst().orElse(null);

        Map<Long, Column> columns = new LinkedHashMap<>();
        jdbc.query("select id, name, stage from task_columns where team_id = ? order by position, id", rs -> {
            columns.put(rs.getLong("id"), new Column(rs.getString("name"), rs.getString("stage"), new ArrayList<>()));
        }, teamId);
        jdbc.query("""
                select t.column_id, t.number, t.title, c.stage, coalesce(nullif(a.nickname, ''), a.name) as assignee_name,
                       (t.due_at at time zone 'Asia/Seoul')::date as due_date,
                       (t.completed_at is null
                        and t.due_at < coalesce(case when c.stage = 'REVIEW' then t.submitted_at end, now())) as overdue,
                       t.priority, t.completed_at,
                       (select count(*) filter (where i.done) from task_checklist_items i where i.task_id = t.id) as checklist_done,
                       (select count(*) from task_checklist_items i where i.task_id = t.id) as checklist_total,
                       (select min(substring(l.name from '^([0-9]{1,3})단계$')::int) from task_labels l where l.task_id = t.id) as step,
                       exists (select 1 from task_labels l where l.task_id = t.id and l.name = '작업물') as hand_in
                  from tasks t
                  join task_columns c on c.id = t.column_id
                  left join users a on a.id = t.assignee_id
                 where t.team_id = ?
                 order by c.position, t.position, t.number
                """, rs -> {
            Column col = columns.get(rs.getLong("column_id"));
            if (col != null) {
                col.cards().add(new Card(rs.getInt("number"), rs.getString("title"), rs.getString("stage"),
                        rs.getString("assignee_name"), rs.getObject("due_date", LocalDate.class), rs.getBoolean("overdue"),
                        rs.getString("priority"), rs.getInt("checklist_done"), rs.getInt("checklist_total"),
                        rs.getObject("completed_at", OffsetDateTime.class), (Integer) rs.getObject("step"),
                        rs.getBoolean("hand_in")));
            }
        }, teamId);

        int total = 0;
        int done = 0;
        int review = 0;
        int doing = 0;
        int todo = 0;
        int overdue = 0;
        for (Column col : columns.values()) {
            for (Card card : col.cards()) {
                total++;
                if (card.overdue()) {
                    overdue++;
                }
                switch (card.stage()) {
                    case "DONE" -> done++;
                    case "REVIEW" -> review++;
                    case "IN_PROGRESS" -> doing++;
                    default -> todo++;
                }
            }
        }
        int pct = total == 0 ? 0 : Math.round(done * 100f / total);

        List<Activity> recent = jdbc.query("""
                select e.kind, t.number, t.title, coalesce(nullif(u.nickname, ''), u.name) as actor_name, e.created_at
                  from task_events e
                  join tasks t on t.id = e.task_id
                  left join users u on u.id = e.actor_id
                 where t.team_id = ? and e.kind in ('CREATED', 'STARTED', 'SUBMITTED', 'APPROVED', 'REJECTED', 'REOPENED')
                 order by e.created_at desc, e.id desc
                 limit ?
                """, (rs, i) -> new Activity(rs.getString("kind"), rs.getInt("number"), rs.getString("title"),
                rs.getString("actor_name"), rs.getObject("created_at", OffsetDateTime.class)), teamId, RECENT);

        return new Progress(true, teamName, new Stats(total, done, review, doing, todo, overdue, pct),
                List.copyOf(columns.values()), recent, recent.isEmpty() ? null : recent.getFirst().at());
    }
}
