-- V3 (4일차, Gemini 교차 검토): 임베딩 없는 조각이 생기지 않게 DB가 막는다.
-- ingest는 늘 임베딩과 함께 넣지만, 빠진 조각은 벡터 검색에서 조용히 사라져 재현율만 떨어지므로 규칙으로 둔다.
ALTER TABLE chunks ALTER COLUMN embedding SET NOT NULL;
