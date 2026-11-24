-- V1: 문서 · 조각(chunk) · 사용자 테이블 (2일차)
-- Flyway가 이 파일을 한 번만 실행하고 flyway_schema_history 테이블에 기록한다. 한 번 실행된 파일은 고치지 말고 V2__...를 새로 만든다.

CREATE EXTENSION IF NOT EXISTS vector;   -- pgvector: vector(차원) 타입과 거리 연산자(<=> 코사인 거리)

-- 직원. 권한 계산의 출발점은 dept (docs/api.md 5장의 데모 계정은 6일차에 넣음)
CREATE TABLE users (
    id            BIGSERIAL    PRIMARY KEY,
    employee_id   VARCHAR(32)  NOT NULL UNIQUE,
    name          VARCHAR(50)  NOT NULL,
    dept          VARCHAR(10)  NOT NULL CHECK (dept IN ('HR', 'DEV', 'SALES', 'FIN')),
    password_hash VARCHAR(100) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 문서 한 개 = data/docs/<폴더>/<id>.md 한 개. 앞머리(front matter)를 그대로 옮긴다
CREATE TABLE documents (
    id           VARCHAR(64)  PRIMARY KEY,               -- 앞머리 id (예: pub-leave)
    title        VARCHAR(200) NOT NULL,
    visibility   VARCHAR(10)  NOT NULL CHECK (visibility IN ('PUBLIC', 'DEPT')),
    dept         VARCHAR(10)  CHECK (dept IN ('HR', 'DEV', 'SALES', 'FIN')),
    version      INT          NOT NULL,
    updated_on   DATE         NOT NULL,
    status       VARCHAR(10)  NOT NULL CHECK (status IN ('active', 'retired')),
    source_path  VARCHAR(300) NOT NULL,                  -- data/docs/public/pub-leave.md
    content_hash CHAR(64)     NOT NULL,                  -- 본문 SHA-256. 바뀌었을 때만 다시 넣고 캐시를 지우려고
    ingested_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- 권한 규칙을 DB가 직접 지킨다: 전사 공개면 부서 없음, 부서 문서면 부서 필수 (check_data.py와 같은 규칙)
    CONSTRAINT documents_visibility_dept CHECK (
        (visibility = 'PUBLIC' AND dept IS NULL) OR (visibility = 'DEPT' AND dept IS NOT NULL)
    )
);

-- 조각: 검색 단위. 권한은 조각에 따로 적지 않고 documents와 조인해서 물려받는다 (권한의 원본은 한 곳)
CREATE TABLE chunks (
    id          BIGSERIAL    PRIMARY KEY,
    document_id VARCHAR(64)  NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    chunk_index INT          NOT NULL,                   -- 문서 안 순서 (0부터)
    section     VARCHAR(200) NOT NULL,                   -- 출처 표시용 절 제목 (제3조 (신청 시기))
    content     TEXT         NOT NULL,
    embedding   vector(1024),                            -- bge-m3 = 1024차원. 3일차 ingest 때 채움
    UNIQUE (document_id, chunk_index)
);

-- 권한 필터(WHERE visibility/dept)와 벡터 검색(ORDER BY embedding <=> :q)을 빠르게
CREATE INDEX documents_visibility_dept_idx ON documents (visibility, dept);
CREATE INDEX chunks_embedding_hnsw ON chunks USING hnsw (embedding vector_cosine_ops);
