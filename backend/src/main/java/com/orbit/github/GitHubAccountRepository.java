package com.orbit.github;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 팀원의 GitHub 계정 (user_oauth_accounts 의 provider = 'GITHUB' 행) */
@Repository
public class GitHubAccountRepository {

    /** 저장된 계정. tokenEnc 는 암호화된 토큰이에요 */
    public record Account(long userId, long githubId, String login, String avatarUrl, String tokenEnc,
                          String scopes, OffsetDateTime connectedAt) {
    }

    private static final String COLUMNS = """
            user_id, provider_user_id, login, avatar_url, access_token_enc, scopes, created_at""";

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public GitHubAccountRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    public Optional<Account> find(long userId) {
        return jdbc.query("select " + COLUMNS + " from user_oauth_accounts where provider = 'GITHUB' and user_id = ?",
                (rs, i) -> map(rs), userId).stream().findFirst();
    }

    /** 여러 사람 한 번에 (연결 안 한 사람은 결과에 없어요) */
    public List<Account> findAll(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        return named.query("select " + COLUMNS + " from user_oauth_accounts where provider = 'GITHUB' and user_id in (:ids)",
                new MapSqlParameterSource("ids", userIds), (rs, i) -> map(rs));
    }

    /** 이 GitHub 계정을 이미 다른 사람이 연결했으면 그 사람 id */
    public Optional<Long> ownerOfGithubId(long githubId) {
        return jdbc.query("select user_id from user_oauth_accounts where provider = 'GITHUB' and provider_user_id = ?",
                (rs, i) -> rs.getLong(1), Long.toString(githubId)).stream().findFirst();
    }

    /** 연결하거나 (이미 있으면) 새 토큰으로 바꿔요 */
    public void upsert(long userId, long githubId, String login, String avatarUrl, String tokenEnc, String scopes) {
        jdbc.update("""
                insert into user_oauth_accounts (user_id, provider, provider_user_id, login, avatar_url, access_token_enc, scopes)
                values (?, 'GITHUB', ?, ?, ?, ?, ?)
                on conflict (user_id, provider) do update
                   set provider_user_id = excluded.provider_user_id,
                       login            = excluded.login,
                       avatar_url       = excluded.avatar_url,
                       access_token_enc = excluded.access_token_enc,
                       scopes           = excluded.scopes,
                       updated_at       = now()
                """, userId, Long.toString(githubId), login, avatarUrl, tokenEnc, scopes);
    }

    public int delete(long userId) {
        return jdbc.update("delete from user_oauth_accounts where provider = 'GITHUB' and user_id = ?", userId);
    }

    /** 이 회원의 소셜 로그인 연결을 모두 지워요 (GitHub·카카오). 미인증 계정을 되찾을 때 */
    public void deleteAllLinks(long userId) {
        jdbc.update("delete from user_oauth_accounts where user_id = ?", userId);
    }

    private static Account map(java.sql.ResultSet rs) throws java.sql.SQLException {
        long githubId;
        try {
            githubId = Long.parseLong(rs.getString("provider_user_id"));
        } catch (NumberFormatException e) {
            githubId = 0;
        }
        return new Account(rs.getLong("user_id"), githubId, rs.getString("login"), rs.getString("avatar_url"),
                rs.getString("access_token_enc"), rs.getString("scopes"),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
