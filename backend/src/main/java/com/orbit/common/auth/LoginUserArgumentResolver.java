package com.orbit.common.auth;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * {@link LoginUser} 파라미터에 로그인한 회원 id 를 넣어 줘요.
 *
 * 요청 헤더 {@code Authorization: Bearer 출입증} 을 읽고, 출입증이 진짜이고 안 끝났으면 그 안의 회원 id 를 써요.
 * - 출입증이 없으면: required 면 401, 아니면 null
 * - 출입증이 위조·만료·이상하면: 항상 401 (화면이 로그아웃하고 다시 로그인하게)
 */
public class LoginUserArgumentResolver implements HandlerMethodArgumentResolver {

    private final UserTokens tokens;

    public LoginUserArgumentResolver(UserTokens tokens) {
        this.tokens = tokens;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(LoginUser.class)
                && (Long.class.equals(parameter.getParameterType()) || long.class.equals(parameter.getParameterType()));
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest request, WebDataBinderFactory binderFactory) {
        // long 은 null 을 담을 수 없어서 항상 필수예요
        boolean required = parameter.getParameterAnnotation(LoginUser.class).required()
                || parameter.getParameterType().isPrimitive();
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header == null || header.isBlank()) {
            if (required) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            return null;
        }
        return BearerToken.from(header)
                .flatMap(tokens::verify)
                .map(UserTokens.Session::userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    }
}
