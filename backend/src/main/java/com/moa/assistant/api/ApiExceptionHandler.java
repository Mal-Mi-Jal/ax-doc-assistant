package com.moa.assistant.api;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.moa.assistant.ops.RateLimiter;

/** 컨트롤러에서 난 오류를 docs/api.md 0-1장 모양으로. (인증 오류 401은 SecurityConfig의 entry point가 같은 모양으로 씀) */
@RestControllerAdvice
class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    static Map<String, Object> body(String code, String message) {
        return Map.of("error", Map.of("code", code, "message", message));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e) {
        if (e instanceof RateLimiter.RateLimitedException r) {
            // docs/api.md 0-1장: 429일 때만 retryAfterSeconds. 표준 Retry-After 헤더도 같이
            return ResponseEntity.status(e.status()).header("Retry-After", String.valueOf(r.retryAfterSeconds()))
                    .body(Map.of("error", Map.of("code", e.code(), "message", e.getMessage(),
                            "retryAfterSeconds", r.retryAfterSeconds())));
        }
        return ResponseEntity.status(e.status()).body(body(e.code(), e.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})  // ?days=abc 같은 값도 500이 아니라 400
    ResponseEntity<Map<String, Object>> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(body("BAD_REQUEST", "요청 값이 올바르지 않아요."));
    }

    /** 잘못된 메서드(GET /api/auth/login)·Content-Type은 500이 아니라 405·415 (예전엔 500 + ERROR 로그 — Gemini 검토) */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(body("BAD_REQUEST", "지원하지 않는 요청 방식이에요."));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String, Object>> mediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(body("BAD_REQUEST", "JSON으로 보내 주세요."));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, Object>> noRoute(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body("NOT_FOUND", "없는 주소예요."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> internal(Exception e) {
        log.error("처리 중 오류", e);  // 자세한 내용은 로그에만, 응답에는 일반 문구 (내부 정보 노출 방지)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body("INTERNAL", "잠시 후 다시 시도해 주세요."));
    }
}
