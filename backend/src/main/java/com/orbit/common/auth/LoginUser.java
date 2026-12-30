package com.orbit.common.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 컨트롤러 파라미터에 붙이면 로그인한 회원 id(Long)가 들어와요.
 * 출입증(Authorization: Bearer JWT)에서 꺼낸 값이라 믿고 써도 돼요.
 *
 * <pre>
 * public ApiResponse&lt;...&gt; create(@LoginUser Long userId) { ... }                  // 로그인 필수 (없으면 401)
 * public ApiResponse&lt;...&gt; preview(@LoginUser(required = false) Long userId) { ... } // 로그인 안 했으면 null
 * </pre>
 *
 * 회원 id 를 요청 body 나 주소로 받지 마세요. 남의 id 를 넣으면 남인 척할 수 있어요.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface LoginUser {

    boolean required() default true;
}
