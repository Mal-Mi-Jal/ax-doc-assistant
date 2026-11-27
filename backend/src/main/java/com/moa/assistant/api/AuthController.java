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

/** docs/api.md 1·2·2-1장. 이 경로는 인증 없이 들어오고, Authorization 헤더도 읽지 않는다 (SecurityConfig). */
@RestController
@RequestMapping("/api/auth")
class AuthController {

    record LoginRequest(@NotBlank String employeeId, @NotBlank String password) {
    }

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
        rateLimiter.checkLoginAllowed(id);  // 이번 1분 동안 실패가 한도에 닿았으면 비밀번호를 보지도 않고 429 (대입 공격 방지)
        UserAccount user = users.findByEmployeeId(id).orElse(null);
        boolean ok = encoder.matches(req.password(), user == null ? dummyHash : user.passwordHash());
        if (user == null || !ok) {
            rateLimiter.recordLoginFailure(id);  // 없는 아이디도 똑같이 셈 (있는지 없는지 티 나지 않게)
            throw ApiException.invalidCredentials();  // 아이디가 틀렸는지 비밀번호가 틀렸는지 구별하지 않음
        }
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
