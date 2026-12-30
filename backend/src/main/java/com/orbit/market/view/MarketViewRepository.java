package com.orbit.market.view;

import java.time.LocalDate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 조회 기록 (service_views · request_views) 과 누적 조회수 (view_count) */
@Repository
public class MarketViewRepository {

    /** 조회수를 세는 글 종류. 표 이름은 여기 적힌 것만 써요 */
    public enum Kind {
        SERVICE("services", "service_views", "service_id"),
        REQUEST("client_requests", "request_views", "request_id");

        private final String table;
        private final String log;
        private final String key;

        Kind(String table, String log, String key) {
            this.table = table;
            this.log = log;
            this.key = key;
        }
    }

    private final JdbcTemplate jdbc;

    public MarketViewRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 그날 처음 본 사람이면 기록하고 조회수를 1 올려요. 이미 본 사람이면 아무것도 안 해요 */
    public void record(Kind kind, long id, LocalDate day, String viewer) {
        int added = jdbc.update("insert into %s (%s, viewed_on, viewer) values (?, ?, ?) on conflict do nothing"
                .formatted(kind.log, kind.key), id, day, viewer);
        if (added > 0) {
            jdbc.update("update %s set view_count = view_count + 1 where id = ?".formatted(kind.table), id);
        }
    }

    public long count(Kind kind, long id) {
        Long n = jdbc.queryForObject("select view_count from %s where id = ?".formatted(kind.table), Long.class, id);
        return n == null ? 0 : n;
    }

    /** 이날보다 오래된 기록 지우기 (누적 조회수는 그대로) */
    public int deleteBefore(LocalDate day) {
        int n = 0;
        for (Kind kind : Kind.values()) {
            n += jdbc.update("delete from %s where viewed_on < ?".formatted(kind.log), day);
        }
        return n;
    }
}
