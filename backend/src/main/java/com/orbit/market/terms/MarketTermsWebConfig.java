package com.orbit.market.terms;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 마켓 약관에 동의하지 않은 회원은 마켓에서 무언가를 만들거나 바꿀 수 없어요 (403 MARKET_TERMS_REQUIRED).
 * 읽기(GET)는 막지 않아요: Orbit 팀 화면도 외주 정보를 읽고, 마켓 화면은 들어올 때 따로 막아요.
 * 로그인 안 했거나 출입증이 틀리면 여기서는 넘기고, 각 API 의 @LoginUser 가 판단해요.
 */
@Configuration
public class MarketTermsWebConfig implements WebMvcConfigurer {

    private final MarketTermsService terms;
    private final UserTokens tokens;

    public MarketTermsWebConfig(MarketTermsService terms, UserTokens tokens) {
        this.terms = terms;
        this.tokens = tokens;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String method = request.getMethod();
                if (!"GET".equals(method) && !"HEAD".equals(method) && !"OPTIONS".equals(method)) {
                    BearerToken.from(request.getHeader(HttpHeaders.AUTHORIZATION)).flatMap(tokens::verify)
                            .ifPresent(s -> terms.requireAgreed(s.userId()));
                }
                return true;
            }
        }).addPathPatterns("/api/market/**").excludePathPatterns("/api/market/terms/**");
    }
}
