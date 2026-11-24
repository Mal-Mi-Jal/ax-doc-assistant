-- V2 (4일차): 키워드 검색용 토큰 열. 토큰은 자바 KeywordTokenizer가 만든다 (한글 두 글자씩 + 영문 코드 통째로)
-- V1은 이미 실행됐으므로 고치지 않고 새 파일로 추가한다 (Flyway 규칙)

ALTER TABLE chunks ADD COLUMN search_tokens TEXT[] NOT NULL DEFAULT '{}';

-- "이 토큰을 가진 조각"을 빨리 찾는 역색인 (search_tokens @> ARRAY['연차'])
CREATE INDEX chunks_search_tokens_gin ON chunks USING gin (search_tokens);

-- 이미 들어 있는 문서의 해시를 비워서, 다음 ./gradlew ingest 때 전부 다시 넣으며 토큰을 채우게 한다
UPDATE documents SET content_hash = repeat('0', 64);
