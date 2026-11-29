# API 약속 (화면 ↔ 서버) — v1.7

> 2026-11-24, Claude 작성. 화면(`frontend/`, Gemini)과 서버(`backend/`, Claude)가 이 문서 하나만 보고 따로 만든 뒤 붙입니다.
> **바꿀 때:** Claude가 이 파일을 고치고 버전을 올린 뒤 Gemini에게 알립니다. Gemini는 읽기만 합니다 (orca-run.md 2장).
> Java로 비유하면 이 문서가 `interface`이고, 화면의 가짜 응답(mock)과 진짜 서버가 각각의 구현체입니다.

## 0. 공통

| 항목 | 값 |
|---|---|
| 서버 주소 (로컬) | `http://localhost:8080` — 화면은 환경 변수 `VITE_API_BASE_URL`로 읽음 |
| 가짜 응답 사용 | 화면 환경 변수 `VITE_USE_MOCK=true` (기본). `false`면 진짜 서버로 |
| 화면 개발 서버 | `http://localhost:5173` (서버는 이 주소의 CORS를 허용) |
| 형식 | 요청·응답 모두 JSON, UTF-8. 필드 이름은 camelCase |
| 인증 | 로그인 말고는 모두 헤더 `Authorization: Bearer <accessToken>` |
| 시간 | ISO-8601 문자열 (`2026-11-24T10:30:00+09:00`) |

### 0-1. 오류 응답 (모든 API 공통)

```json
{ "error": { "code": "TOKEN_EXPIRED", "message": "로그인이 만료됐어요. 다시 시도해 주세요." } }
```

| HTTP | `code` | 언제 | 화면이 할 일 |
|---|---|---|---|
| 400 | `BAD_REQUEST` | 필수 값 없음, 질문이 비었거나 500자 초과 | `message`를 입력창 아래에 표시 |
| 401 | `INVALID_CREDENTIALS` | 로그인 실패 (아이디·비밀번호 틀림) | 로그인 화면에 `message` 표시 |
| 401 | `TOKEN_EXPIRED` | access 토큰 만료 | `/api/auth/refresh`를 한 번 부르고 원래 요청을 다시 보냄 |
| 401 | `INVALID_TOKEN` | 토큰이 없거나 위조, refresh 실패 | 토큰을 지우고 로그인 화면으로 |
| 403 | `FORBIDDEN` | 관리자 전용 API(7장)를 일반 직원이 부름 (v1.7) | "관리자만 볼 수 있어요" |
| 404 | `NOT_FOUND` | 없는 문서, **또는 볼 권한이 없는 문서** (둘을 구별하지 않음) | "문서를 찾을 수 없어요" |
| 429 | `RATE_LIMITED` | 사용량 제한 초과: 질문 1분 10회 / 같은 아이디 로그인 실패 1분 5회 (8일차 ✅) | `retryAfterSeconds`초 뒤에 다시 하라고 표시 (응답 헤더 `Retry-After`에도 같은 값) |
| 405 / 415 | `BAD_REQUEST` | 잘못된 요청 방식(GET으로 로그인 등) / JSON이 아닌 본문 (v1.6) | `message` 표시 |
| 500 | `INTERNAL` | 서버 오류 | "잠시 후 다시 시도해 주세요" |

429일 때만 `error` 안에 `"retryAfterSeconds": 30`이 더 들어갑니다.

## 1. 로그인 — `POST /api/auth/login`

요청
```json
{ "employeeId": "dev01", "password": "********" }
```

응답 200
```json
{
  "accessToken": "eyJ...",
  "refreshToken": "eyJ...",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": { "employeeId": "dev01", "name": "정태호", "dept": "DEV", "deptName": "개발팀", "role": "USER" }
}
```

- `expiresIn`: access 토큰 수명(초). access 15분, refresh 7일
- 두 토큰은 JWT이고, 안에 `type` 값(`access` / `refresh`)이 있어서 **서로 바꿔 쓰면 거절**됩니다 (RamenLog에서 찾은 약점을 처음부터 막음)
- 실패: 401 `INVALID_CREDENTIALS`

## 2. 토큰 갱신 — `POST /api/auth/refresh`

요청
```json
{ "refreshToken": "eyJ..." }
```

응답 200: 1장 응답에서 `user`만 빠진 모양 (`accessToken`, `refreshToken`, `tokenType`, `expiresIn`)
- refresh 토큰도 **새로 바뀝니다** (회전). 화면은 응답으로 받은 새 refresh 토큰을 저장
- 한 번 쓴 refresh 토큰을 다시 보내면 401 `INVALID_TOKEN` (재사용 = 탈취 의심으로 봄)
- **재사용이 감지되면 그 로그인에서 이어진 토큰 가족 전체를 폐기** (v1.6): 공격자가 먼저 회전시켜 받은 새 토큰도 같이 죽음. 정상 사용자는 다시 로그인. 그래서 화면의 "refresh는 동시에 하나만" 규칙이 더 중요해짐 (같은 토큰을 두 번 보내면 재사용으로 판정)
- **화면 필수 규칙: refresh 요청은 동시에 하나만.** 진행 중인 refresh가 있으면 새로 보내지 말고 그 결과를 같이 기다림. React `StrictMode`(개발 모드)는 `useEffect`를 두 번 실행하므로, 이 규칙이 없으면 같은 refresh 토큰이 두 번 나가 두 번째가 거절되고 사용자가 로그아웃됨
- 실패: 401 `INVALID_TOKEN` → 로그인 화면으로

## 2-1. 로그아웃 — `POST /api/auth/logout` (v1.1 추가, 서버 구현 6일차 ✅)

요청 (본문에 refresh 토큰. **access 토큰은 필요 없음**)
```json
{ "refreshToken": "eyJ..." }
```

응답 204 (본문 없음)
- **`Authorization` 헤더는 보지 않음.** access 토큰(15분)이 만료된 뒤 로그아웃해도 막히지 않게 하려고. 화면이 헤더를 붙여 보내도 무시됨
- 서버는 본문의 refresh 토큰 서명과 `type=refresh`만 확인하고, 그 토큰을 Redis **허용 목록**(`auth:refresh:<jti>`, 남은 수명만큼 만료)에서 지워 다시 못 쓰게 함 (v1.4: 폐기 목록 대신 허용 목록 — refresh 때도 목록에 있어야만 통과하므로 재사용 감지가 같은 방식으로 됨)
- 서버 구현 메모 (6일차): `/api/auth/**`(login, refresh, logout)는 인증 없이 들어오는 경로이고, JWT 필터가 이 경로에서는 헤더 검사를 건너뜀 (만료된 헤더 때문에 401이 먼저 나가지 않게). 테스트: 만료된 access 토큰을 붙인 logout → 204, 그 refresh 토큰으로 refresh → 401 `INVALID_TOKEN`
- 이미 만료됐거나 모르는 토큰이어도 204 (몇 번을 불러도 같은 결과)
- 화면: 이 API를 부르고, **성공·실패와 관계없이** 메모리의 access 토큰과 sessionStorage의 refresh 토큰을 지운 뒤 로그인 화면으로
- mock: 항상 204

## 3. 내 정보 — `GET /api/me`

응답 200
```json
{ "employeeId": "dev01", "name": "정태호", "dept": "DEV", "deptName": "개발팀", "role": "USER" }
```

- `dept`: `HR` / `DEV` / `SALES` / `FIN`
- `role`: `USER` / `ADMIN` (v1.7). 화면은 `ADMIN`일 때만 "대시보드" 탭을 보여 줌. **권한 판단은 서버가 요청마다 DB로** 하므로, 화면에서 탭을 숨기는 건 편의일 뿐 보안 장치가 아님
- 화면은 새로고침 뒤 토큰이 남아 있으면 이걸로 로그인 상태를 확인
- 로그인 직후에는 부르지 않아도 됨 (1장 로그인 응답에 같은 `user`가 들어 있음)

### 3-1. 새로고침 때 로그인 상태 되살리기 (v1.1 명시)

access 토큰은 메모리에만 있으므로 새로고침하면 사라지고, sessionStorage의 refresh 토큰만 남습니다. 순서:
1. refresh 토큰이 없으면 → 로그인 화면
2. 있으면 `POST /api/auth/refresh` → 새 access·refresh 토큰 저장 (2장의 "동시에 하나만" 규칙)
3. `GET /api/me` → 헤더에 이름·부서 표시
4. 2·3에서 **401이면** 토큰을 지우고 로그인 화면. **네트워크 오류(서버 꺼짐)면 토큰을 지우지 말고** "서버에 연결할 수 없어요. 다시 시도" 표시 (서버가 다시 켜지면 그대로 이어서 쓰게)

## 4. 질문 — `POST /api/ask`

요청
```json
{ "question": "연차 며칠 전에 내야 돼요?" }
```
- `question`: 1~500자. 앞뒤 공백은 서버가 지움

응답 200 (세 가지 `status`)

### 4-1. `ANSWERED` — 문서에서 찾아서 답함
```json
{
  "status": "ANSWERED",
  "answer": "연차는 쓰는 날 3영업일 전까지 MOA-DESK로 신청하고 팀장 승인을 받아야 해요 [1]. 갑자기 아프면 당일 오전 10시까지 팀장에게 알리면 돼요 [1].",
  "citations": [
    { "n": 1, "docId": "pub-leave", "title": "휴가 규정", "section": "제3조 (신청 시기)" }
  ],
  "meta": { "latencyMs": 2140, "cached": false, "model": "local" }
}
```

### 4-2. `NOT_FOUND` — 볼 수 있는 문서에 답이 없음
```json
{
  "status": "NOT_FOUND",
  "answer": "볼 수 있는 문서에서 찾지 못했어요. 담당 부서에 문의해 주세요.",
  "citations": [],
  "meta": { "latencyMs": 180, "cached": false, "model": null }
}
```
- 권한 없는 문서에만 답이 있을 때도 **똑같이 이 응답**입니다. "다른 부서 문서에 있어요" 같은 말로 문서가 있다는 사실을 흘리지 않습니다
- 검색 점수가 기준보다 낮으면 LLM을 부르지 않으므로 `model`이 `null`

### 4-3. `BLOCKED` — 답을 만들었지만 출처 검사에서 걸러짐
```json
{
  "status": "BLOCKED",
  "answer": "근거를 확인하지 못했어요. 아래 문서를 직접 확인해 주세요.",
  "citations": [
    { "n": 1, "docId": "pub-travel", "title": "출장 규정", "section": "제4조 (숙박비)" }
  ],
  "meta": { "latencyMs": 2380, "cached": false, "model": "local" }
}
```
- 출처 검사: LLM이 쓴 번호가 넘긴 조각이 아니거나, 답의 숫자가 인용한 조각에 없으면 답을 버림 (plan.md 6장 ③)
- `citations`에는 검색으로 찾은 문서(볼 권한이 있는 것만)가 링크용으로 들어감

### 4-4. 필드 규칙 (세 가지 공통)

| 필드 | 타입 | 뜻 |
|---|---|---|
| `status` | `"ANSWERED" \| "NOT_FOUND" \| "BLOCKED"` | |
| `answer` | string | 본문의 `[1]`, `[2]`는 `citations[].n`과 짝. 화면은 이 표시를 출처 칩과 연결 |
| `citations[].n` | number | 1부터 |
| `citations[].docId` | string | 문서 id (`data/docs`의 앞머리 `id`) |
| `citations[].title` | string | 문서 제목 |
| `citations[].section` | string | 절 제목 (`제3조 (신청 시기)`, `2. 전형 순서`) |
| `meta.latencyMs` | number | 서버가 받은 때부터 응답까지 |
| `meta.cached` | boolean | Redis 캐시에서 나온 답인지 (8일차 ✅). 캐시는 **같은 부서·글자까지 같은 질문**만 (공백 정리만 함). 문서가 바뀌면 그 범위 캐시는 바로 무효. BLOCKED는 저장 안 함 |
| `meta.model` | `"local" \| "haiku" \| null` | 답을 만든 모델. LLM을 안 불렀으면 null |

- 스트리밍(글자가 나오는 대로 보여 주기)은 v1에 없음. 7일차에 넣으면 이 문서를 v2로 올림

## 4-5. 문서 원문 보기 — `GET /api/docs/{docId}` (v1.1 추가, 서버 구현 6일차 ✅)

출처 칩이나 BLOCKED의 "직접 확인할 문서"를 눌렀을 때 원문을 보여 주는 용도. (원래 7일차 예정이었으나 6일차에 같이 엶)

응답 200
```json
{
  "docId": "pub-leave",
  "title": "휴가 규정",
  "updated": "2026-03-02",
  "status": "active",
  "sections": [
    { "section": "제3조 (신청 시기)", "content": "연차는 사용일 3영업일 전까지 ..." }
  ]
}
```
- 화면은 `?section=제3조 (신청 시기)`처럼 URL 인코딩해서 붙이면 그 절로 스크롤 (서버는 무시해도 됨. 응답은 항상 문서 전체)
- **권한은 검색과 같은 규칙** (PUBLIC 또는 내 부서). 볼 수 없는 문서는 403이 아니라 **없는 문서와 똑같이 404 `NOT_FOUND`** → 문서가 있다는 사실도 흘리지 않음
- 폐지된 문서(`status: retired`)도 열 수 있고, 화면은 "폐지된 규정" 표시를 붙임
- **`sections[].content`는 마크다운 원문 그대로** (v1.3). `**굵게**`, 표 `| … |`, 목록 `- `가 그대로 들어 있음. 절 제목 줄(`## …`)은 빼고 `section`에 따로 줌
  - 서버가 검색·출처 검사에 쓰는 조각 글(`chunks.content`)과 **같은 글**이라, 화면에 보이는 원문과 검사 기준이 어긋나지 않음
  - 서버는 HTML로 바꾸지 않음. 화면도 이 글을 HTML로 끼워 넣지 않음(`dangerouslySetInnerHTML` 금지, XSS 방지)
  - 화면 표시: 지금은 `white-space: pre-wrap`으로 충분. 7일차에 표·굵게를 보이고 싶으면 **HTML을 실행하지 않는** 마크다운 렌더러로 (예: `react-markdown` 기본 설정). 우선순위 낮음 — 일정이 밀리면 생략

## 5. 데모 계정 (로컬 전용, 가상 직원)

| employeeId | 이름 | 부서 |
|---|---|---|
| `hr01` | 윤수아 | HR |
| `dev01` | 정태호 | DEV |
| `sales01` | 조민서 | SALES |
| `fin01` | 임다은 | FIN |
| `admin01` | 박지현 (인사팀장) | HR, **role ADMIN** — 대시보드(7장)를 볼 수 있음. 질문은 인사팀 범위로 (v1.7) |

- 이름은 각 부서 회의록에 나오는 가명
- **가짜 응답(mock)은 위 다섯 아이디에 비밀번호가 비어 있지 않으면 통과**. 진짜 서버의 데모 비밀번호는 **각자 저장소 맨 위 `.env`의 `DEMO_PASSWORD`로 정함** (`.env.example` 참고, 비어 있으면 데모 계정을 만들지 않음). 이 문서·저장소에는 적지 않음 (사용자 결정 2026-11-26)

## 6. 화면이 가짜 응답을 만들 때 (Gemini 참고)

- 4장의 세 응답을 그대로 고정 데이터로 쓰면 됨. 예: 질문에 "주차"가 들어가면 `NOT_FOUND`, "숙박"이면 `BLOCKED`, 나머지는 `ANSWERED`
- 응답마다 300~1,500ms 지연을 넣어서 "생각 중" 화면을 확인
- access 토큰 만료(401 `TOKEN_EXPIRED`) → refresh → 재요청 흐름도 mock으로 한 번 재현할 수 있게
- 가짜 응답의 문장·문서는 `data/docs`의 실제 가상 문서에서 가져오기 (지어낸 규정 금지)

## 7. 관리자 대시보드 (v1.7, 10일차) — `ADMIN`만

공통: 로그인 필요 + **요청마다 DB에서 `role = ADMIN`인지 확인**. 아니면 403 `FORBIDDEN` (어떤 지표도 주지 않음).
원천은 질문 로그(`question_logs`, 8일차). 가상 직원·가상 문서만 다루는 데모라 질문 원문을 보여 줌 (실제 서비스라면 보관 기간·마스킹 정책 필요).

### 7-1. 지표 — `GET /api/admin/metrics?days=7`

- `days`: 1~30, 기본 7. 오늘 포함 최근 N일 (서버 시간대 Asia/Seoul)

응답 200
```json
{
  "from": "2026-11-24",
  "to": "2026-11-30",
  "days": 7,
  "total": 128,
  "answered": 90,
  "notFound": 30,
  "blocked": 8,
  "cached": 20,
  "cacheHitRate": 0.156,
  "llmCalls": 95,
  "latencyMs": { "p50": 640, "p95": 1800 },
  "cachedLatencyMs": { "p50": 6, "p95": 12 },
  "byDept": [
    { "dept": "DEV", "deptName": "개발팀", "total": 40, "answered": 30, "notFound": 8, "blocked": 2 }
  ],
  "byDay": [
    { "date": "2026-11-24", "total": 0, "answered": 0, "notFound": 0, "blocked": 0 },
    { "date": "2026-11-30", "total": 12, "answered": 9, "notFound": 2, "blocked": 1 }
  ]
}
```

| 필드 | 뜻 |
|---|---|
| `total` / `answered` / `notFound` / `blocked` | 질문 수와 상태별 수 (캐시 적중 포함) |
| `cached`, `cacheHitRate` | 캐시에서 나간 답 수, 그 비율 (0~1). 질문이 없으면 `0` |
| `llmCalls` | LLM을 실제로 부른 수 (캐시 적중·"모름 기준값"으로 거른 질문은 안 셈) |
| `latencyMs` | **캐시가 아닌** 질문의 서버 처리 시간 p50/p95 (ms, 정수). 데이터가 없으면 `null` |
| `cachedLatencyMs` | 캐시 적중 질문의 p50/p95. 없으면 `null` |
| `byDept` | 부서 4개 모두 (질문이 없으면 0). 순서 HR, DEV, SALES, FIN |
| `byDay` | `from`~`to` 하루도 빠짐없이 (질문이 없는 날도 0) — 화면은 그대로 막대그래프로 |

### 7-2. 최근 질문 — `GET /api/admin/questions?limit=20`

- `limit`: 1~100, 기본 20. 최신순

응답 200
```json
{
  "items": [
    {
      "id": 123,
      "createdAt": "2026-11-30T10:21:00+09:00",
      "employeeId": "dev01",
      "dept": "DEV",
      "question": "연차 며칠 전에 내야 돼요?",
      "status": "ANSWERED",
      "cached": false,
      "model": "local",
      "latencyMs": 640,
      "citedDocIds": ["pub-leave"],
      "reason": "ok"
    }
  ]
}
```
- `model`: `local` / `haiku` / `null` (LLM을 안 부른 질문 — "모름 기준값"으로 거른 NOT_FOUND). `reason`: 문자열 또는 `null` (서버는 항상 채우지만 DB상 비울 수 있어 화면은 `null`도 처리)
- `reason`: 왜 이 상태인지 (`ok` = 정상 답변 (예: `검색 점수 0.412 < 기준 0.53`, `LLM이 [모름]`, `출처 검사: 숫자 '10'가 인용한 자료에 없음`, `캐시 적중`)). 운영자가 "왜 모른다고 했지?"를 바로 보게
- `dept`는 **물었을 때의** 부서 (나중에 부서가 바뀌어도 그때 권한 범위를 알 수 있게)

## 변경 기록

| 버전 | 날짜 | 내용 |
|---|---|---|
| v1 | 2026-11-24 | 처음 작성 |
| v1.1 | 2026-11-24 | Gemini 질문 반영: 로그아웃 API(2-1), 새로고침 순서(3-1), refresh 동시에 하나만 규칙, 원문 보기 API 예정(4-5), 404 `NOT_FOUND` |
| v1.2 | 2026-11-24 | Gemini 질문 반영: 로그아웃은 access 토큰 없이 refresh 토큰만으로 처리, `/api/auth/**`는 JWT 필터가 헤더 검사를 건너뜀 (2-1) |
| v1.3 | 2026-11-24 | Gemini 질문 반영: 원문 보기 `sections[].content`는 마크다운 원문 그대로(= 조각 글과 같음), HTML 변환·삽입 금지 (4-5) |
| v1.4 | 2026-11-26 | 서버 구현에 맞춤: refresh는 Redis 허용 목록(2-1), NOT_FOUND 문구 "담당 부서에 문의", 원문 보기 6일차에 구현(4-5), 데모 비밀번호는 `.env`의 `DEMO_PASSWORD`(5). 응답 모양은 바뀌지 않음 |
| v1.5 | 2026-11-27 | 8일차 구현 반영: 429 한도(질문 1분 10회, 로그인 실패 1분 5회)·`Retry-After` 헤더, `meta.cached` 동작 설명. 응답 모양은 그대로 |
| v1.6 | 2026-11-27 | Gemini 보안 검토 반영: refresh 재사용 시 토큰 가족 폐기(2장), 405·415(0-1장), 로그인 비밀번호 72바이트 초과는 INVALID_CREDENTIALS. 성공 응답 모양은 그대로 |
| v1.7 | 2026-11-30 | 10일차 (Gemini 확인 반영: 5장 "다섯 아이디", 7-2 `model`·`reason` null 가능, 7장을 6장 뒤로): `user.role`(USER/ADMIN), 403 `FORBIDDEN`, 관리자 대시보드 API(7장: 지표·최근 질문), 데모 관리자 `admin01` |
