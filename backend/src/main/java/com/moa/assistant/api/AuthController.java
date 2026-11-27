package com.moa.assistant.api;

import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.moa.assistant.auth.JwtService;
import com.moa.assistant.auth.JwtService.Tokens;
import com.moa.assistant.auth.UserAccount;
import com.moa.assistant.auth.UserRepository;
import com.moa.assistant.ops.RateLimiter;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** docs/api.md 1·2·2-1장. 이 경로는 인증 없이 들어오고, Authorization 헤더도 읽지 않는다 (SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
class AuthController {

    /** 아이디는 users.employee_id 길이(32)까지, 비밀번호는 아래에서 바이트로 다시 확인 */
    record LoginRequest(@NotBlank @Size(max = 32) @Pattern(regexp = "[A-Za-z0-9_-]+") String employeeId, @NotBlank @Size(max = 200) String password) {
    }

    /** BCrypt는 72바이트까지만 보고, Spring Security 7은 넘으면 예외를 던짐(→ 500). 한글은 1글자 3바이트라 24자면 넘음 */
    static final int BCRYPT_MAX_BYTES = 72;

    record LoginResponse(String accessToken, String refreshToken, String tokenType, long expiresIn, UserAccount.View user) {
    }

    record RefreshRequest(@NotBlank String refreshToken) {
    }

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RateLimiter rateLimiter;
    /** 없는 아이디여도 비밀번호 비교를 한 번 해서, 응답 시간으로 "있는 아이디인지" 알아내지 못하게 */
    private final String dummyHash;

    AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt, RateLimiter rateLimiter) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.rateLimiter = rateLimiter;
        this.dummyHash = encoder.encode("no-such-user-" + System.nanoTime());
    }

    @PostMapping("/login")
    LoginResponse login(@Valid @RequestBody LoginRequest req) {
        String id = req.employeeId().strip();
        rateLimiter.beginLoginAttempt(id);  // 비밀번호를 보기 전에 시도부터 셈. 한도를 넘으면 429 (대입 공격·동시 요청 우회 방지)
        UserAccount user = users.findByEmployeeId(id).orElse(null);
        // 72바이트가 넘는 비밀번호는 BCrypt를 부르지 않고 "틀림"으로 (500 대신, 틀린 비밀번호와 같은 응답 — Gemini 검토)
        boolean tooLong = req.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
        boolean ok = !tooLong && encoder.matches(req.password(), user == null ? dummyHash : user.passwordHash());
        if (user == null || !ok) {
            throw ApiException.invalidCredentials();  // 아이디가 틀렸는지 비밀번호가 틀렸는지 구별하지 않음
        }
        rateLimiter.loginSucceeded(id);  // 성공하면 카운트 초기화 → 실패만 쌓임 (없는 아이디도 똑같이 셈)
        Tokens t = jwt.issue(user);
        return new LoginResponse(t.accessToken(), t.refreshToken(), t.tokenType(), t.expiresIn(), user.view());
    }

    @PostMapping("/refresh")
    Tokens refresh(@Valid @RequestBody RefreshRequest req) {
        return jwt.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest req) {
        jwt.logout(req.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
