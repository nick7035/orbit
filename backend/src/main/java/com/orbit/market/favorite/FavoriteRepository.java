package com.orbit.market.favorite;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 찜 (favorites) */
@Repository
public class FavoriteRepository {

    /** 찜할 수 있는 것. 칸 이름은 여기 적힌 것만 써요 */
    public enum Kind {
        PROFILE("profile_id"), SERVICE("service_id"), REQUEST("request_id");

        private final String column;

        Kind(String column) {
            this.column = column;
        }
    }

    private final JdbcTemplate jdbc;

    public FavoriteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 이미 찜했으면 그대로 둬요 */
    public void add(long userId, Kind kind, long id) {
        jdbc.update("insert into favorites (user_id, %s) values (?, ?) on conflict do nothing".formatted(kind.column), userId, id);
    }

    public void remove(long userId, Kind kind, long id) {
        jdbc.update("delete from favorites where user_id = ? and %s = ?".formatted(kind.column), userId, id);
    }

    /** 찜한 번호들 (나중에 찜한 것 먼저) */
    public List<Long> ids(long userId, Kind kind) {
        return jdbc.queryForList("select %1$s from favorites where user_id = ? and %1$s is not null order by id desc"
                .formatted(kind.column), Long.class, userId);
    }
}
