-- V5 (10일차): 관리자 대시보드(docs/api.md 7장)용 역할. 권한 판단은 토큰이 아니라 요청마다 이 컬럼으로 (부서와 같은 원칙)
ALTER TABLE users ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN'));
