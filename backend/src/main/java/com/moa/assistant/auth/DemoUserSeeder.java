package com.moa.assistant.auth;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 데모 계정 5개 (docs/api.md 5장, admin01은 대시보드용 관리자). 비밀번호는 .env의 DEMO_PASSWORD로만 받는다 (저장소·문서에 적지 않음, 사용자 결정 2026-11-26).
 * 비어 있으면 아무것도 만들지 않는다 → 로그인 불가. 이름은 각 부서 회의록에 나오는 가명.
 */
@Component
class DemoUserSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoUserSeeder.class);

    static final List<String[]> DEMO_USERS = List.of(
            new String[] {"hr01", "윤수아", "HR", UserAccount.USER},
            new String[] {"dev01", "정태호", "DEV", UserAccount.USER},
            new String[] {"sales01", "조민서", "SALES", UserAccount.USER},
            new String[] {"fin01", "임다은", "FIN", UserAccount.USER},
            new String[] {"admin01", "박지현", "HR", UserAccount.ADMIN});

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String password;

    DemoUserSeeder(UserRepository users, PasswordEncoder encoder, @Value("${app.demo.password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (password.isBlank()) {
            log.info("DEMO_PASSWORD가 없어 데모 계정을 만들지 않음 (.env.example 참고)");
            return;
        }
        for (String[] u : DEMO_USERS) {
            UserAccount existing = users.findByEmployeeId(u[0]).orElse(null);
            // 비밀번호가 그대로면 해시를 다시 만들지 않음 (BCrypt는 매번 다른 해시가 나와서)
            String hash = existing != null && encoder.matches(password, existing.passwordHash())
                    ? existing.passwordHash() : encoder.encode(password);
            users.upsert(u[0], u[1], u[2], u[3], hash);
        }
        log.info("데모 계정 {}개 준비 (비밀번호는 .env의 DEMO_PASSWORD)", DEMO_USERS.size());
    }
}
