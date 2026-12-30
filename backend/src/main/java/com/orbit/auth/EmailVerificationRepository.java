package com.orbit.auth;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * users.email_verified_at 과 email_verifications (V38). User 엔티티에는 연결하지 않아서
 * V38 를 아직 실행하지 않은 DB 에서도 서버가 켜져요. 시각은 모두 DB 의 now() 로 비교해요 (서버마다 시계가 달라요).
 */
@Repository
public class EmailVerificationRepository {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationRepository.class);
    private static final long RECHECK_MS = 60_000;

    /** 아직 안 쓴 최신 코드 */
    public record Code(long id, String codeHash, int attempts, boolean expired) {
    }

    private final JdbcTemplate jdbc;
    private volatile boolean ready;
    private volatile long checkedAt;

    public EmailVerificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** V38 의 칸과 테이블이 둘 다 있는지. 있으면 계속 기억하고, 없으면 1분마다 다시 확인해요 */
    public boolean ready() {
        if (ready) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - checkedAt < RECHECK_MS) {
            return false;
        }
        Boolean exists = jdbc.queryForObject("""
                select exists (select 1 from information_schema.columns
                                where table_schema = current_schema() and table_name = 'users'
                                  and column_name = 'email_verified_at')
                   and exists (select 1 from information_schema.tables
                                where table_schema = current_schema() and table_name = 'email_verifications')
                """, Boolean.class);
        ready = Boolean.TRUE.equals(exists);
        // 확인이 끝난 뒤에 적어야, 확인하는 동안 들어온 요청이 "없음"으로 넘어가지 않아요
        checkedAt = now;
        if (!ready) {
            log.warn("DB 에 이메일 인증 칸이 없어서 이메일 인증을 쉬어요. V38__email_verification.sql 을 실행하면 1분 안에 켜져요");
        }
        return ready;
    }

    public boolean isVerified(long userId) {
        return !jdbc.queryForList("select 1 from users where id = ? and email_verified_at is not null",
                Integer.class, userId).isEmpty();
    }

    public void markVerified(long userId) {
        jdbc.update("update users set email_verified_at = now() where id = ? and email_verified_at is null", userId);
    }

    /** 같은 키의 발송은 한 번에 하나씩 (트랜잭션이 끝나면 풀려요) */
    public void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { }, key);
    }

    public void deleteOld() {
        jdbc.update("delete from email_verifications where created_at < now() - interval '7 days'");
    }

    /** 마지막으로 보낸 지 60초가 안 됐으면 남은 초 */
    public Optional<Integer> secondsUntilResend(String email, String purpose) {
        return jdbc.queryForList("""
                select ceil(extract(epoch from (created_at + interval '60 seconds' - now())))::int
                  from email_verifications
                 where email = ? and purpose = ? and created_at > now() - interval '60 seconds'
                 order by created_at desc limit 1
                """, Integer.class, email, purpose).stream().findFirst().map(s -> Math.max(1, Math.min(60, s)));
    }

    public int sentTodayTo(String email) {
        return jdbc.queryForObject("""
                select count(*)::int from email_verifications
                 where email = ? and created_at > now() - interval '24 hours'
                """, Integer.class, email);
    }

    public int sentToday() {
        return jdbc.queryForObject(
                "select count(*)::int from email_verifications where created_at > now() - interval '24 hours'",
                Integer.class);
    }

    /** 새 코드를 보낸 뒤, 같은 이메일·목적의 다른 안 쓴 코드를 못 쓰게 해요 */
    public void consumeOthers(String email, String purpose, long keepId) {
        jdbc.update("update email_verifications set consumed_at = now() "
                + "where email = ? and purpose = ? and consumed_at is null and id <> ?", email, purpose, keepId);
    }

    public long insert(String email, String purpose, Long userId, String codeHash) {
        return jdbc.queryForObject("""
                insert into email_verifications (email, purpose, user_id, code_hash, expires_at)
                values (?, ?, ?, ?, now() + interval '10 minutes') returning id
                """, Long.class, email, purpose, userId, codeHash);
    }

    /** 행을 잠그고 읽어요. userId 가 있으면(내 이메일 인증) 그 회원이 받은 코드만 */
    public Optional<Code> latestForUpdate(String email, String purpose, Long userId) {
        String sql = "select id, code_hash, attempts, expires_at <= now() as expired from email_verifications "
                + "where email = ? and purpose = ? and consumed_at is null"
                + (userId == null ? "" : " and user_id = ?")
                + " order by created_at desc, id desc limit 1 for update";
        Object[] args = userId == null ? new Object[] {email, purpose} : new Object[] {email, purpose, userId};
        return jdbc.query(sql, (rs, i) -> new Code(rs.getLong("id"), rs.getString("code_hash"),
                rs.getInt("attempts"), rs.getBoolean("expired")), args).stream().findFirst();
    }

    public void addAttempt(long id) {
        jdbc.update("update email_verifications set attempts = attempts + 1 where id = ?", id);
    }

    public void consume(long id) {
        jdbc.update("update email_verifications set consumed_at = now() where id = ?", id);
    }
}
