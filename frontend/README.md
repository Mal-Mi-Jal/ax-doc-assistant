# 모아상회 사내 문서 AI 어시스턴트 — 프론트엔드

React + TypeScript + Vite로 만든 사내 문서 AI 어시스턴트 화면입니다.
화면과 백엔드 사이의 API 계약은 루트의 `docs/api.md`를 따릅니다.

## Mock 모드로 실행하기 (기본값)

백엔드 서버 없이 가짜 응답(mock)으로 바로 화면을 확인할 수 있습니다.

```powershell
cd frontend
npm install
npm run dev
```

- 브라우저에서 `http://localhost:5173`을 엽니다.
- 화면 우측 상단 배지가 **`Mock API`**로 표시됩니다.
- 데모 사번(`hr01`, `dev01`, `sales01`, `fin01`) 중 하나와 비어 있지 않은 아무 비밀번호를 입력하면 로그인됩니다.

## 실제 서버로 실행하기

백엔드(Spring Boot, 기본 `http://localhost:8080`)에 연결해 실행하려면 환경 변수 파일만 추가하면 됩니다.

1. `frontend/` 폴더에서 `.env.example`을 `.env.local`로 복사합니다. (`.env.local`은 `.gitignore`에 포함되어 커밋되지 않습니다.)
   ```powershell
   cd frontend
   Copy-Item .env.example .env.local
   ```
2. `frontend/.env.local`을 열어 아래처럼 설정합니다.
   ```env
   VITE_USE_MOCK=false
   VITE_API_BASE_URL=http://localhost:8080
   ```
3. 백엔드 서버가 `http://localhost:8080`에서 실행 중인지 확인한 뒤, 개발 서버를 켭니다.
   ```powershell
   npm run dev
   ```
4. 브라우저에서 `http://localhost:5173`을 열었을 때 확인할 내용:
   - 로그인 화면과 채팅 헤더의 모드 배지가 `Mock API` 대신 **`실제 서버`**로 바뀝니다.
   - 데모 계정 안내 문구("Mock 모드에서는 아무 비밀번호나…")가 사라지며, 로컬 백엔드에 등록된 데모 사번(`hr01`, `dev01`, `sales01`, `fin01`)과 로컬에서 직접 설정한 비밀번호로 로그인합니다.
   - 로그인 후 질문하면 실제 `POST /api/ask` 검색·답변·출처 검사 결과가 표시되고, 출처 칩을 누르면 `GET /api/docs/{docId}`로 원문이 열립니다.
   - 백엔드가 꺼진 상태에서 새로고침하면 토큰을 지우지 않고 `"서버에 연결할 수 없어요."` 화면과 `"다시 시도"` 버튼이 표시됩니다.

> 비밀번호나 API 키 같은 비밀 값은 `.env.example`, `README.md` 또는 git에 절대 적지 마세요.

## 자주 쓰는 명령 (`frontend/` 폴더)

| 명령 | 설명 |
|---|---|
| `npm run dev` | 로컬 개발 서버 실행 (`http://localhost:5173`) |
| `npm test` | Vitest 단위 테스트 실행 (`vitest run`) |
| `npx tsc -b --noEmit` | TypeScript 타입 검사 |
| `npm run build` | 타입 검사 후 프로덕션 번들 빌드 (`dist/`) |
| `npx oxlint` | 정적 린트 검사 |
