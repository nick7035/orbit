package com.orbit.common.auth;

import java.util.Arrays;
import java.util.List;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.orbit.common.config.SwaggerConfig;

import io.swagger.v3.oas.models.security.SecurityRequirement;

/** {@link LoginUser} 를 등록하고, Swagger 화면에서 출입증을 넣어 테스트할 수 있게 해요. */
@Configuration
public class AuthWebConfig implements WebMvcConfigurer {

    static {
        // @LoginUser Long userId 가 Swagger 에 "userId 쿼리 파라미터"로 잘못 보이지 않게
        SpringDocUtils.getConfig().addAnnotationsToIgnore(LoginUser.class);
    }

    private final UserTokens tokens;

    public AuthWebConfig(UserTokens tokens) {
        this.tokens = tokens;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new LoginUserArgumentResolver(tokens));
    }

    /**
     * @LoginUser 가 있는 API 에 자물쇠 표시를 붙여요.
     * Swagger 오른쪽 위 Authorize 에 로그인 응답의 accessToken 을 넣으면 이 API 들에 출입증이 같이 가요.
     */
    @Bean
    public OperationCustomizer loginUserSecurityCustomizer() {
        return (operation, handlerMethod) -> {
            boolean needsLogin = Arrays.stream(handlerMethod.getMethodParameters())
                    .anyMatch(p -> p.hasParameterAnnotation(LoginUser.class));
            if (needsLogin) {
                operation.addSecurityItem(new SecurityRequirement().addList(SwaggerConfig.BEARER_AUTH));
            }
            return operation;
        };
    }
}
