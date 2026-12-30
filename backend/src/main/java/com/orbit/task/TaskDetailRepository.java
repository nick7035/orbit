package com.orbit.task;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 할 일 체크리스트(task_checklist_items)와 댓글(task_comments, 멘션, 반응)을 읽고 써요 */
@Repository
public class TaskDetailRepository {

    private final JdbcTemplate jdbc;

    public TaskDetailRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── 체크리스트 ──────────────────────────────────────────

    public List<TaskDtos.ChecklistItem> findChecklist(Long teamId, Long taskId) {
        return jdbc.query("""
                select i.id, i.title, i.done, i.position, member_name(?, u.id) as done_by_name, i.done_at
                  from task_checklist_items i
                  left join users u on u.id = i.done_by
                 where i.task_id = ?
                 order by i.position, i.id
                """, (rs, n) -> new TaskDtos.ChecklistItem(rs.getLong("id"), rs.getString("title"), rs.getBoolean("done"),
                rs.getInt("position"), rs.getString("done_by_name"), rs.getObject("done_at", OffsetDateTime.class)), teamId, taskId);
    }

    public Long insertChecklistItem(Long taskId, String title, Long userId) {
        return jdbc.queryForObject("""
                insert into task_checklist_items (task_id, title, position, created_by)
                values (?, ?, (select coalesce(max(position) + 1, 0) from task_checklist_items where task_id = ?), ?)
                returning id
                """, Long.class, taskId, title, taskId, userId);
    }

    public boolean checklistItemExists(Long taskId, Long itemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from task_checklist_items where task_id = ? and id = ?)",
                Boolean.class, taskId, itemId));
    }

    public void renameChecklistItem(Long itemId, String title) {
        jdbc.update("update task_checklist_items set title = ? where id = ?", title, itemId);
    }

    public void checkChecklistItem(Long itemId, boolean done, Long userId) {
        jdbc.update("""
                update task_checklist_items
                   set done = ?, done_by = case when ? then ? end, done_at = case when ? then now() end
                 where id = ?
                """, done, done, userId, done, itemId);
    }

    public void deleteChecklistItem(Long itemId) {
        jdbc.update("delete from task_checklist_items where id = ?", itemId);
    }

    // ── 댓글 ──────────────────────────────────────────

    public record CommentRow(Long id, Long authorId, boolean deleted) {
    }

    /** 고치기·지우기·반응 전에 댓글 행을 잠가요 (확인한 뒤에 다른 사람이 지우지 못하게) */
    public Optional<CommentRow> findCommentRow(Long taskId, Long commentId) {
        return jdbc.query("select id, author_id, deleted_at is not null as deleted from task_comments where task_id = ? and id = ? for update",
                (rs, n) -> new CommentRow(rs.getLong("id"), rs.getObject("author_id", Long.class), rs.getBoolean("deleted")),
                taskId, commentId).stream().findFirst();
    }

    public Long insertComment(Long taskId, Long authorId, String body) {
        return jdbc.queryForObject("insert into task_comments (task_id, author_id, body) values (?, ?, ?) returning id",
                Long.class, taskId, authorId, body);
    }

    public void updateComment(Long commentId, String body) {
        jdbc.update("update task_comments set body = ?, updated_at = now() where id = ?", body, commentId);
    }

    public void deleteComment(Long commentId) {
        jdbc.update("update task_comments set deleted_at = now() where id = ?", commentId);
        jdbc.update("delete from task_comment_mentions where comment_id = ?", commentId);
        jdbc.update("delete from task_comment_reactions where comment_id = ?", commentId);
    }

    /** 멘션을 통째로 바꾸고, 새로 불린 사람만 돌려줘요 (알림용) */
    public List<Long> replaceMentions(Long commentId, List<Long> userIds) {
        List<Long> before = jdbc.queryForList("select user_id from task_comment_mentions where comment_id = ?",
                Long.class, commentId);
        jdbc.update("delete from task_comment_mentions where comment_id = ?", commentId);
        for (Long userId : userIds) {
            jdbc.update("insert into task_comment_mentions (comment_id, user_id) values (?, ?) on conflict do nothing",
                    commentId, userId);
        }
        return userIds.stream().filter(id -> !before.contains(id)).toList();
    }

    /** 반응 누르기·취소. @return 눌렀으면 true, 취소했으면 false */
    public boolean toggleReaction(Long commentId, Long userId, String emoji) {
        int removed = jdbc.update("delete from task_comment_reactions where comment_id = ? and user_id = ? and emoji = ?",
                commentId, userId, emoji);
        if (removed > 0) {
            return false;
        }
        jdbc.update("insert into task_comment_reactions (comment_id, user_id, emoji) values (?, ?, ?) on conflict do nothing",
                commentId, userId, emoji);
        return true;
    }

    /** 이 팀의 팀원만 걸러요 (멘션 확인용) */
    public List<Long> filterTeamMembers(Long teamId, List<Long> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("select user_id from team_members where team_id = ? and user_id = any(?) order by user_id",
                Long.class, teamId, userIds.toArray(Long[]::new));
    }

    /** 댓글 목록 (오래된 것부터). 지운 댓글은 내용 없이 자리만 남겨요 */
    public List<TaskDtos.Comment> findComments(Long teamId, Long taskId, Long viewerId) {
        Map<Long, List<TaskDtos.Member>> mentions = jdbc.query("""
                select m.comment_id, u.id, member_name(?, u.id) as name
                  from task_comment_mentions m
                  join task_comments c on c.id = m.comment_id
                  join users u on u.id = m.user_id
                 where c.task_id = ?
                 order by name
                """, (rs, n) -> Map.entry(rs.getLong("comment_id"), new TaskDtos.Member(rs.getLong("id"), rs.getString("name"))),
                teamId, taskId).stream().collect(Collectors.groupingBy(Map.Entry::getKey,
                Collectors.mapping(Map.Entry::getValue, Collectors.toList())));

        Map<Long, List<TaskDtos.Reaction>> reactions = new LinkedHashMap<>();
        jdbc.query("""
                select r.comment_id, r.emoji, count(*) as cnt, bool_or(r.user_id = ?) as mine,
                       array_agg(member_name(?, u.id) order by r.created_at) as names
                  from task_comment_reactions r
                  join task_comments c on c.id = r.comment_id
                  join users u on u.id = r.user_id
                 where c.task_id = ?
                 group by r.comment_id, r.emoji
                 order by min(r.created_at)
                """, rs -> {
            reactions.computeIfAbsent(rs.getLong("comment_id"), k -> new ArrayList<>()).add(new TaskDtos.Reaction(
                    rs.getString("emoji"), rs.getInt("cnt"), rs.getBoolean("mine"),
                    Arrays.asList((String[]) rs.getArray("names").getArray())));
        }, viewerId, teamId, taskId);

        return jdbc.query("""
                select c.id, c.author_id, member_name(?, u.id) as author_name,
                       c.body, c.created_at, c.updated_at, c.deleted_at is not null as deleted
                  from task_comments c
                  left join users u on u.id = c.author_id
                 where c.task_id = ?
                 order by c.created_at, c.id
                """, (rs, n) -> {
            long id = rs.getLong("id");
            boolean deleted = rs.getBoolean("deleted");
            return new TaskDtos.Comment(id, rs.getObject("author_id", Long.class), rs.getString("author_name"),
                    deleted ? null : rs.getString("body"), rs.getObject("created_at", OffsetDateTime.class),
                    rs.getObject("updated_at", OffsetDateTime.class), deleted,
                    mentions.getOrDefault(id, List.of()), reactions.getOrDefault(id, List.of()));
        }, teamId, taskId);
    }
}
