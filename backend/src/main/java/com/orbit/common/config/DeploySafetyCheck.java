package com.orbit.common.config;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 서버가 켜질 때 위험한 설정을 확인해요 (검수 H-27 · M-7 · L-5).
 *
 * <p>배포(orbit.deploy=true, .env·환경 변수의 ORBIT_DEPLOY=true. docker compose 는 켜 둬요)에서는
 * <ul>
 *   <li>JWT_SECRET 이 개발용 기본값이면 시작하지 않아요. 누구나 아는 값이라 남의 출입증을 만들 수 있어요</li>
 *   <li>DEV_AUTH=true 면 시작하지 않아요. 회원 목록 보기, 다른 사람인 척 요청하기가 켜져요</li>
 *   <li>Swagger 가 켜져 있거나, GITHUB_TOKEN_KEY 가 비어 JWT_SECRET 으로 GitHub 토큰을 잠그면 경고만 해요</li>
 * </ul>
 * 개발(팀원 PC)에서는 막지 않아요. DEV_AUTH=true 일 때만 크게 경고해요.
 */
@Component
public class DeploySafetyCheck {

    private static final Logger log = LoggerFactory.getLogger(DeploySafetyCheck.class);

    /** application.yml 의 JWT_SECRET 기본값 */
    static final String DEV_JWT_SECRET = "orbit-local-dev-secret-change-me-0123456789";

    /** 시작을 막는 문제와 경고 */
    record Findings(List<String> errors, List<String> warnings) {
    }

    public DeploySafetyCheck(@Value("${orbit.deploy:false}") boolean deploy,
                             @Value("${app.jwt.secret}") String jwtSecret,
                             @Value("${orbit.auth.dev-header:false}") boolean devAuth,
                             @Value("${springdoc.swagger-ui.enabled:true}") boolean swaggerUi,
                             @Value("${springdoc.api-docs.enabled:true}") boolean apiDocs,
                             @Value("${orbit.github.token-key:}") String githubTokenKey) {
        Findings f = check(deploy, jwtSecret, devAuth, swaggerUi || apiDocs, githubTokenKey);
        f.warnings().forEach(w -> log.warn("!!! {}", w));
        if (!f.errors().isEmpty()) {
            f.errors().forEach(e -> log.error("!!! {}", e));
            throw new IllegalStateException("배포 설정 확인에서 막혔어요: " + String.join(" / ", f.errors()));
        }
    }

    static Findings check(boolean deploy, String jwtSecret, boolean devAuth, boolean swagger, String githubTokenKey) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean devSecret = jwtSecret == null || jwtSecret.isBlank()
                || jwtSecret.equals(DEV_JWT_SECRET) || jwtSecret.contains("change-me");

        if (deploy) {
            if (devSecret) {
                errors.add("JWT_SECRET 이 개발용 기본값이에요. 32자 이상 무작위 값으로 바꿔 주세요");
            }
            if (devAuth) {
                errors.add("DEV_AUTH=true 예요. 배포에서는 끄세요 (회원 목록 보기·다른 사람인 척 요청하기가 켜져요)");
            }
            if (swagger) {
                warnings.add("배포인데 Swagger(API 설명서)가 켜져 있어요. 필요 없으면 SWAGGER_ENABLED=false");
            }
            if (githubTokenKey == null || githubTokenKey.isBlank()) {
                warnings.add("GITHUB_TOKEN_KEY 가 비어 있어서 JWT_SECRET 으로 GitHub 토큰을 잠가요. "
                        + "JWT_SECRET 을 바꾸면 GitHub 연결이 모두 풀려요");
            }
        } else if (devAuth) {
            warnings.add("DEV_AUTH=true 예요. X-User-Id 헤더로 다른 사람인 척 요청할 수 있고 /api/dev 시험 기능이 켜져요. "
                    + "혼자 시험할 때만 켜고, 공용 DB 에 붙어 있으면 끄세요");
        }
        return new Findings(errors, warnings);
    }
}
