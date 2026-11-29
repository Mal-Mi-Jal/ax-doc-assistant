package com.moa.assistant.api;

import org.springframework.http.HttpStatus;

/** docs/api.md 0-1장의 오류. 던지면 ApiExceptionHandler가 {"error":{"code","message"}}로 바꾼다. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "아이디 또는 비밀번호가 맞지 않아요.");
    }

    public static ApiException invalidToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "로그인이 필요해요. 다시 로그인해 주세요.");
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "BAD_REQUEST", message);
    }

    /** 관리자 전용 API를 일반 직원이 부름 (docs/api.md 7장). role은 요청마다 DB에서 확인 */
    public static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "관리자만 볼 수 있어요.");
    }

    /** 없는 문서와 볼 권한이 없는 문서를 구별하지 않는다 (문서가 있다는 사실도 흘리지 않음) */
    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "문서를 찾을 수 없어요.");
    }
}
