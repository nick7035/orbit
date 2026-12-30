package com.orbit.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

class PersonalScanTest {
    @Test
    void 한글과_붙어도_찾고_같은_줄은_종류마다_한_번이에요() {
        String text = "연락처010-0000-2746로 011.000.2746 봇@invalid.test lab42@orbit.invalid로";
        var found = PersonalScan.scan(List.of(new SecretScan.Text("title", text)));
        assertThat(found).extracting(SecretScan.Finding::kind).containsExactlyInAnyOrder("전화번호", "이메일 주소");
        assertThat(found).allMatch(f -> f.level() == SecretScan.Level.WARN && f.line() == 1);
        for (String phone : List.of("01000002746", "+82 10 0000 2746", "+82-010-0000-2746",
                "02-000-2746", "064-0000-2746", "019 000 2746")) {
            assertThat(PersonalScan.mask(phone)).isEqualTo("(가림)");
        }
        assertThat(SecretScan.scan(List.of(new SecretScan.Text("content", text)))).isEmpty();
        assertThat(SetupRisk.scan(null, null, text, null, null)).isEmpty();
    }

    @Test
    void 예시와_주소_안의_이름은_건너뛰어요() {
        String text = """
                010-0000-0000 010-1234-5678 01022222222 031 000 2746 020002746
                a01000002746 01000002746x 3.01000002746 01000002746.5 -01000002746
                bot@example.net bot@example.org bot@example.com bot@test.com bot@localhost
                git@orbit.invalid yourbot@orbit.invalid noreply@orbit.invalid no-reply@orbit.invalid
                bot@users.noreply.github.com https://bot@orbit.invalid https://010-0000-2746@orbit.invalid
                """;
        assertThat(PersonalScan.mask(text)).isEqualTo(text);
        for (String field : List.of("siteUrl", "repoUrl", "setups[1].url")) {
            assertThat(PersonalScan.scan(List.of(new SecretScan.Text(field, "010-0000-2746")))).isEmpty();
        }
    }

    @Test
    void 긴_글도_끝까지_가려요() {
        String text = "010-0000-2746\n".repeat(150);
        assertThat(PersonalScan.scan(List.of(new SecretScan.Text("workflow", text)))).hasSize(100);
        assertThat(PersonalScan.mask(text)).isEqualTo("(가림)\n".repeat(150));
        assertTimeout(Duration.ofSeconds(3), () -> PersonalScan.mask("a.".repeat(100000) + "@a.".repeat(50000)));
    }
}
