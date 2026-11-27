-- V4 (8일차): 질문 로그. plan.md 7장 지표(지연 p50/p95, 캐시 적중률, 모름 비율)를 실제 사용에서 계산하는 원천, 10일차 관리자 화면 재료
-- 가상 직원·가상 문서만 다루는 데모라 질문 원문을 저장한다 (실제 서비스라면 보관 기간·마스킹 정책이 필요)

CREATE TABLE question_logs (
    id                BIGSERIAL    PRIMARY KEY,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    employee_id       VARCHAR(32)  NOT NULL,
    dept              VARCHAR(10)  NOT NULL,            -- 물었을 때의 부서 (나중에 부서가 바뀌어도 그때 권한 범위를 알 수 있게)
    question          TEXT         NOT NULL,
    status            VARCHAR(12)  NOT NULL CHECK (status IN ('ANSWERED', 'NOT_FOUND', 'BLOCKED')),
    cached            BOOLEAN      NOT NULL,
    model             VARCHAR(20),                      -- local / haiku / NULL(LLM 안 부름)
    latency_ms        INT          NOT NULL,
    top_score         DOUBLE PRECISION,                 -- 검색 1위 벡터 유사도 (캐시 적중이면 NULL)
    reason            VARCHAR(200),                     -- 왜 이 상태인지 (기준값 미만 / LLM이 [모름] / 출처 검사 내용)
    cited_doc_ids     TEXT[]       NOT NULL DEFAULT '{}',
    retrieved_doc_ids TEXT[]       NOT NULL DEFAULT '{}'
);

CREATE INDEX question_logs_created_at_idx ON question_logs (created_at);
