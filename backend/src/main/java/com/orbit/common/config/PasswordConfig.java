package com.orbit.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 비밀번호 암호화. 비밀번호는 원문을 저장하지 않고 BCrypt 해시만 저장해요.
 *
 * 저장할 때: passwordEncoder.encode(원문)
 * 로그인 확인: passwordEncoder.matches(입력한 원문, 저장된 해시)
 */
@Configuration
public class PasswordConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
