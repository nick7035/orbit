package com.orbit.common.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** 출입증(JWT) 만들기·확인 규칙 */
class JwtProviderTest {

    static final String SECRET = "test-secret-0123456789-0123456789-abcdef";
    static final Instant NOW = Instant.parse("2026-11-24T00:00:00Z");

    static JwtProvider at(Instant instant) {
        return new JwtProvider(SECRET, Duration.ofHours(24), Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    void 만든_출입증으로_회원_id를_돌려받는다() {
        JwtProvider jwt = at(NOW);

        JwtProvider.Token token = jwt.issue(42L, null);

        assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
        assertThat(jwt.verify(token.value())).contains(new JwtProvider.Verified(42L, 0, token.expiresAt()));
    }

    @Test
    void 로그인_상태_유지면_긴_유효기간으로_만든다() {
        JwtProvider jwt = new JwtProvider(SECRET, Duration.ofHours(24), Duration.ofDays(7),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(jwt.issue(42L, 1, false).expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
        assertThat(jwt.issue(42L, 1).expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
        JwtProvider.Token kept = jwt.issue(42L, 1, true);
        assertThat(kept.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
        assertThat(jwt.verify(kept.value())).contains(new JwtProvider.Verified(42L, 1, kept.expiresAt()));
    }

    @Test
    void 따로_정하지_않으면_유지_기간은_30일이고_validity_가_더_길면_그만큼이다() {
        assertThat(at(NOW).issue(42L, null, true).expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        JwtProvider longer = new JwtProvider(SECRET, Duration.ofDays(60), Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(longer.issue(42L, null, true).expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(60)));
    }

    @Test
    void 유지_기간이_보통_기간보다_짧으면_서버가_켜지지_않는다() {
        assertThatThrownBy(() -> new JwtProvider(SECRET, Duration.ofHours(24), Duration.ofHours(23),
                Clock.fixed(NOW, ZoneOffset.UTC)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_REMEMBER_VALIDITY");
    }

    @Test
    void 유효기간이_지나면_거절한다() {
        String token = at(NOW).issue(42L, null).value();

        assertThat(at(NOW.plus(Duration.ofHours(23))).verify(token)).contains(new JwtProvider.Verified(42L, 0, NOW.plus(Duration.ofHours(24))));
        assertThat(at(NOW.plus(Duration.ofHours(25))).verify(token)).isEmpty();
    }

    @Test
    void 내용을_바꾸거나_다른_비밀키로_만든_출입증은_거절한다() {
        String token = at(NOW).issue(42L, null).value();
        String[] parts = token.split("\\.");
        String tampered = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "xx." + parts[2];
        JwtProvider other = new JwtProvider("another-secret-0123456789-0123456789-xyz", Duration.ofHours(24),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(at(NOW).verify(tampered)).isEmpty();
        assertThat(other.verify(token)).isEmpty();
        assertThat(at(NOW).verify("not-a-jwt")).isEmpty();
        assertThat(at(NOW).verify("")).isEmpty();
        assertThat(at(NOW).verify(null)).isEmpty();
    }

    @Test
    void 버전을_넣으면_그대로_돌려받는다() {
        String token = at(NOW).issue(42L, 3).value();

        assertThat(at(NOW).verify(token)).contains(new JwtProvider.Verified(42L, 3, NOW.plus(Duration.ofHours(24))));
    }

    @Test
    void 끝나는_시각이_없는_출입증은_거절한다() {
        String token = io.jsonwebtoken.Jwts.builder().subject("42")
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                        SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .compact();

        assertThat(at(NOW).verify(token)).isEmpty();
    }

    @Test
    void 연결한_뒤_끝난_로그인은_버전_칸이_없어도_거절한다() {
        var jdbc = org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class); // 버전 칸 없음
        UserTokens before = new UserTokens(at(NOW), jdbc, null);
        UserTokens.Session session = before.verify(at(NOW).issue(42L, null).value()).orElseThrow();
        UserTokens after = new UserTokens(at(NOW.plus(Duration.ofHours(24))), jdbc, null);

        assertThat(before.matches(session)).isTrue();
        assertThat(after.matches(session)).isFalse();
        assertThat(after.matches(new UserTokens.Session(42L, 0, null))).isTrue(); // 개발용 헤더
    }

    @Test
    void 비밀키가_32자보다_짧으면_서버가_켜지지_않는다() {
        assertThatThrownBy(() -> new JwtProvider("short", Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32자");
    }
}
