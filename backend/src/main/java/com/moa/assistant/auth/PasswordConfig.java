package com.moa.assistant.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 비밀번호 해시(BCrypt). 웹 서버가 없는 작업(ingest·평가)에서도 DemoUserSeeder가 쓰므로 SecurityConfig(웹 전용)와 분리.
 */
@Configuration
class PasswordConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
