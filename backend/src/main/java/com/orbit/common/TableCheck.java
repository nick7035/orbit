package com.orbit.common;

import java.time.Clock;
import java.time.Instant;
import java.util.function.BooleanSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * DB 에 표가 있는지 확인해요.
 * 공용 DB 는 develop 에 머지된 뒤에 표를 만들어서, 그 전에는 새 표가 없을 수 있어요.
 * 표가 없는데 그대로 쓰면 SQL 오류로 트랜잭션 전체가 실패해서, 그 기능만 끄고 나머지는 돌아가게 할 때 써요.
 * 있으면 계속 기억하고, 없으면 1분에 한 번만 다시 확인해요 (표가 생기면 서버를 다시 켜지 않아도 돼요).
 */
public final class TableCheck {

    private static final Logger log = LoggerFactory.getLogger(TableCheck.class);
    private static final long RECHECK_SECONDS = 60;

    private final String table;
    private final String feature;
    private final BooleanSupplier probe;
    private final Clock clock;

    private volatile boolean ready;
    private volatile Instant nextCheck;
    private volatile boolean warned;

    /**
     * @param table   표 이름 (로그용)
     * @param feature 표가 없을 때 꺼지는 기능 이름 (로그용)
     * @param probe   표가 있는지 실제로 확인하는 방법
     */
    public TableCheck(String table, String feature, BooleanSupplier probe, Clock clock) {
        this.table = table;
        this.feature = feature;
        this.probe = probe;
        this.clock = clock;
    }

    /** 표가 있는지 (트랜잭션 안에서 불러도 안전해요: 표가 없어도 오류가 나지 않는 쿼리예요) */
    public static boolean exists(JdbcTemplate jdbc, String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, table));
    }

    public static boolean hasColumn(JdbcTemplate jdbc, String table, String column) {
        Integer n = jdbc.queryForObject("select count(*) from pg_attribute "
                + "where attrelid = to_regclass(?) and attname = ? and not attisdropped", Integer.class, table, column);
        return n != null && n == 1;
    }

    public boolean ready() {
        return check(false);
    }

    /**
     * 권한을 가르는 표에 써요. 확인하다 오류가 나면 "표가 없다" 로 보지 않고 오류를 그대로 던져요.
     * 없는 것으로 보면 비공개 채팅방 같은 곳의 검사가 통째로 빠져서, 잠깐의 DB 오류로 문이 열려요
     */
    public boolean readyOrThrow() {
        return check(true);
    }

    private boolean check(boolean strict) {
        if (ready) {
            return true;
        }
        // 확인하는 동안 들어온 다른 요청은 여기서 기다렸다가 같은 결과를 받아요 (표가 있는데 false 를 받지 않게)
        synchronized (this) {
            if (ready) {
                return true;
            }
            if (nextCheck != null && clock.instant().isBefore(nextCheck)) {
                return false;
            }
            try {
                ready = probe.getAsBoolean();
            } catch (RuntimeException e) {
                if (strict) {
                    throw e; // 다음 요청이 바로 다시 확인하게 아무것도 기억하지 않아요
                }
                ready = false;
            }
            // 다음 확인 시각은 확인을 마친 뒤부터 세요
            nextCheck = clock.instant().plusSeconds(RECHECK_SECONDS);
            if (!ready && !warned) {
                warned = true;
                log.warn("DB 에 {} 표가 없어서 {} 기능을 꺼 둬요 (마이그레이션이 필요해요)", table, feature);
            }
            return ready;
        }
    }
}
