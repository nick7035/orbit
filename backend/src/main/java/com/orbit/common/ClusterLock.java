package com.orbit.common;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 서버 여러 대 중 한 대만 일하게 하는 잠금 (PostgreSQL advisory lock).
 *
 * <p>팀원마다 서버를 켜고 같은 DB 에 붙으면 정기 작업(@Scheduled)이 서버 수만큼 동시에 돌아요.
 * 정기 작업을 이 잠금 안에서 돌리면, 잠금을 먼저 잡은 서버만 일하고 나머지는 이번 차례를 건너뛰어요.
 *
 * <ul>
 *   <li>잠금은 DB 연결에 붙어 있어서, 일하던 서버가 꺼지거나 연결이 끊기면 저절로 풀려요 (다음 차례에 다른 서버가 이어받아요)</li>
 *   <li>기다리지 않아요 (try). 이미 누가 하고 있으면 바로 false</li>
 *   <li>Redis 없이 지금 DB 만으로 돼요</li>
 * </ul>
 */
@Component
public class ClusterLock {

    private static final Logger log = LoggerFactory.getLogger(ClusterLock.class);

    /** 다른 프로그램이 같은 DB 에서 advisory lock 을 써도 겹치지 않게 Orbit 전용 번호를 앞에 붙여요 */
    static final int NAMESPACE = 0x0B17;

    /** 잠금 이름. 번호는 바꾸지 마세요 (서버 버전이 섞여 있을 때 같은 일을 같은 번호로 잠가야 해요) */
    public enum Job {
        WEEKLY_REPORT(1),
        DEADLINE_ALERT(2),
        MARKET_AUTO_APPROVE(3),
        IDLE_TEAM_ALERT(4),
        RETIRED_BLOBS(5);

        final int id;

        Job(int id) {
            this.id = id;
        }
    }

    private final DataSource dataSource;

    public ClusterLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * 잠금을 잡으면 work 를 실행하고 true, 다른 서버가 하고 있으면 실행하지 않고 false.
     * work 가 던진 예외는 그대로 밖으로 나가요 (잠금은 풀어요).
     */
    public boolean runIfFree(Job job, Runnable work) {
        try (Connection conn = dataSource.getConnection()) {
            if (!call(conn, "select pg_try_advisory_lock(?, ?)", job)) {
                log.debug("{}: 다른 서버가 하고 있어서 이번 차례는 건너뛰어요", job);
                return false;
            }
            try {
                work.run();
                return true;
            } finally {
                unlock(conn, job);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(job + " 잠금을 잡지 못했어요", e);
        }
    }

    private static void unlock(Connection conn, Job job) {
        try {
            call(conn, "select pg_advisory_unlock(?, ?)", job);
        } catch (SQLException e) {
            // 커넥션 풀은 연결을 닫지 않고 재사용해서 잠금이 남을 수 있어요 → 이 연결을 버려서(abort) 확실히 풀어요
            log.warn("{} 잠금을 풀지 못해서 연결을 버려요", job, e);
            try {
                conn.abort(Runnable::run);
            } catch (SQLException ignored) {
                // 버리지도 못하면 DB 쪽에서 연결이 끊길 때 풀려요
            }
        }
    }

    private static boolean call(Connection conn, String sql, Job job) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, NAMESPACE);
            ps.setInt(2, job.id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }
}
