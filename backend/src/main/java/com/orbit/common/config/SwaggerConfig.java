package com.orbit.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * API 설명서 페이지: 서버를 켜고 http://localhost:8081/swagger-ui.html
 *
 * 컨트롤러에 설명 붙이기:
 *   클래스에 @Tag(name = "회원", description = "회원가입·로그인")
 *   메서드에 @Operation(summary = "회원가입")
 *
 * 로그인이 필요한 API 테스트: 로그인 API 로 받은 accessToken 을 오른쪽 위 Authorize 에 넣으세요.
 * 컨트롤러에 @LoginUser 가 있으면 자물쇠 표시가 저절로 붙어요 (AuthWebConfig).
 */
@Configuration
public class SwaggerConfig {

    public static final String BEARER_AUTH = "bearerAuth";

    @Bean
    public OpenAPI orbitOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Orbit API")
                        .version("v1")
                        .description("""
                                팀플 통합 협업 플랫폼 Orbit 의 API.

                                모든 응답은 `{ success, data, error }` 형식이에요.
                                실패하면 `error.code` 로 원인을 구분해요 (예: `EMAIL_DUPLICATED`).

                                자물쇠 표시 API 는 로그인이 필요해요. `로그인` API 로 받은 `accessToken` 을
                                오른쪽 위 **Authorize** 에 넣고 테스트하세요.
                                """))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")));
    }
}
