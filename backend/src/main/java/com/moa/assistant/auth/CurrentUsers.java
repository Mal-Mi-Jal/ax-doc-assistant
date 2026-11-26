package com.moa.assistant.auth;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import com.moa.assistant.api.ApiException;
import com.moa.assistant.search.AccessScope;

/**
 * 토큰에서는 "누구인지(아이디)"만 꺼내고, 부서는 <b>요청마다 DB에서</b> 읽는다.
 * 부서가 바뀌거나 퇴사하면 다음 요청부터 바로 반영 (토큰이 15분 살아 있어도). 권한은 DB가 지킨다 (원칙 1).
 */
@Component
public class CurrentUsers {

    private final UserRepository users;

    public CurrentUsers(UserRepository users) {
        this.users = users;
    }

    public UserAccount of(Jwt jwt) {
        return users.findByEmployeeId(jwt.getSubject()).orElseThrow(ApiException::invalidToken);
    }

    public AccessScope scopeOf(Jwt jwt) {
        return new AccessScope(of(jwt).dept());
    }
}
