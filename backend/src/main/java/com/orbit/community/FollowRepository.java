package com.orbit.community;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 발사 기록(community.recipe_follows). 하루 횟수 · 10분 중복 · 발사한 사람 수에 써요 */
@Repository
public class FollowRepository {

    private final JdbcTemplate jdbc;

    public FollowRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 앞의 발사 결과 */
    public record Previous(long id, long teamId, Long milestoneId, int taskCount, Long folderId, int fileCount) {
    }

    public record History(long id, long teamId, long userId, Long milestoneId, Long folderId, Instant createdAt) {
    }

    public List<History> history(long recipeId, List<Long> teamIds) {
        Long[] ids = teamIds.stream().filter(Objects::nonNull).distinct().toArray(Long[]::new);
        if (ids.length == 0) {
            return List.of();
        }
        return jdbc.query("""
                select id, team_id, user_id, milestone_id, folder_id, created_at
                  from community.recipe_follows where recipe_id = ? and team_id = any (?) order by id desc
                """, (rs, i) -> new History(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getObject(4, Long.class), rs.getObject(5, Long.class), rs.getTimestamp(6).toInstant()), recipeId, ids);
    }

    /** 파일을 넣은 발사들: 어느 팀에 누가 언제. 거절된 설정 파일을 받은 팀을 찾을 때 써요 */
    public List<History> withFiles(long recipeId) {
        return jdbc.query("""
                select id, team_id, user_id, milestone_id, folder_id, created_at
                  from community.recipe_follows where recipe_id = ? and folder_id is not null order by id
                """, (rs, i) -> new History(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getObject(4, Long.class), rs.getObject(5, Long.class), rs.getTimestamp(6).toInstant()), recipeId);
    }

    /** 지난 24시간 동안 이 사람이 발사한 수 */
    public int countLastDay(long userId) {
        Integer n = jdbc.queryForObject("select count(*) from community.recipe_follows "
                + "where user_id = ? and created_at > now() - interval '24 hours'", Integer.class, userId);
        return n == null ? 0 : n;
    }

    /**
     * 10분 안에 같은 설계도를 같은 팀에, 고른 것(카드 · 파일)까지 같게 발사한 가장 최근 기록.
     * 고른 조합은 SQL 조건에 넣고 그다음 limit 1 이에요
     */
    public Optional<Previous> recent(long userId, long recipeId, long teamId, boolean cards, boolean files) {
        return jdbc.query("select id, team_id, milestone_id, task_count, folder_id, file_count "
                        + "from community.recipe_follows "
                        + "where user_id = ? and recipe_id = ? and team_id = ? "
                        + "and milestone_id is " + (cards ? "not " : "") + "null "
                        + "and folder_id is " + (files ? "not " : "") + "null "
                        + "and created_at > now() - interval '10 minutes' order by id desc limit 1",
                (rs, i) -> new Previous(rs.getLong(1), rs.getLong(2), rs.getObject(3, Long.class), rs.getInt(4),
                        rs.getObject(5, Long.class), rs.getInt(6)), userId, recipeId, teamId)
                .stream().findFirst();
    }

    /** 이 폴더를 만든 발사의 설계도. 숨긴 설계도는 빼요 (시작 묶음이 404 라 번호를 줘도 못 써요) */
    public Optional<Long> recipeOfFolder(long folderId) {
        return jdbc.query("""
                select f.recipe_id from community.recipe_follows f
                  join community.recipes r on r.id = f.recipe_id
                 where f.folder_id = ? and r.hidden_at is null order by f.id desc limit 1
                """, (rs, i) -> rs.getLong(1), folderId).stream().findFirst();
    }

    /** 고르지 않은 쪽은 milestoneId · folderId 가 null, taskCount · fileCount 가 0 */
    public void insert(long recipeId, long userId, long teamId, Long milestoneId, int taskCount, Long folderId,
                       int fileCount) {
        jdbc.update("insert into community.recipe_follows (recipe_id, user_id, team_id, milestone_id, task_count, "
                + "folder_id, file_count) values (?, ?, ?, ?, ?, ?, ?)",
                recipeId, userId, teamId, milestoneId, taskCount, folderId, fileCount);
    }

    /** 발사한 사람 수 (한 사람이 여러 번 해도 1명) */
    public long followerCount(long recipeId) {
        Long n = jdbc.queryForObject("select count(distinct user_id) from community.recipe_follows where recipe_id = ?",
                Long.class, recipeId);
        return n == null ? 0 : n;
    }
}
