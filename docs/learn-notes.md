# 새로 배우는 기술 노트

이 프로젝트에서 처음 쓰는 기술을, 처음 쓴 날 짧게 정리해 두는 곳입니다. 면접 전에 다시 보는 용도예요.
형식: 한 줄 정의 + 비유 / 왜 여기서 쓰나 / 기본 문법 3~5개 / 이 프로젝트의 어디에 / 흔한 실수

---

## Docker Desktop (설치, 2026-11-20 안내)

- **한 줄**: 프로그램을 "실행 환경째로 포장한 상자(컨테이너)"로 띄우는 도구. Postgres나 Redis를 Windows에 직접 깔지 않고, 상자 하나 띄우듯 켜고 끌 수 있어요.
- **비유**: 설치 프로그램을 매번 돌리는 대신, 이미 다 깔린 가상 PC 이미지를 빌려 와서 켜는 것. 끄고 지우면 PC에 흔적이 거의 안 남아요.
- **왜 여기서**: Postgres + pgvector(벡터 검색 확장)는 Windows에 직접 설치하기가 번거로워요. Docker면 명령 한 줄로 켜지고, 면접관도 같은 명령으로 똑같이 실행할 수 있어요. 테스트(Testcontainers)도 Docker로 진짜 DB를 잠깐 띄워요.
- **기본 명령** (설치 후 확인용):
  - `docker --version` : 설치 확인
  - `docker run hello-world` : 상자 하나를 받아서 실행해 보기 (인사말이 나오면 성공)
  - `docker ps` : 지금 켜져 있는 상자 목록
- (Docker Compose 명령은 프로젝트에서 처음 쓸 때 여기에 추가)

---

## React (2026-11-24)

- **한 줄**: 화면을 작은 조각(컴포넌트)으로 나누고, 상태(`state`)가 바뀌면 화면을 알아서 다시 그려 주는 UI 라이브러리.
- **비유**: Spring에서 Thymeleaf 템플릿을 매번 서버가 새로 내려주는 대신, 브라우저 안에서 `state`(자바 필드에 해당)가 바뀌면 해당 UI 조각만 자동으로 다시 렌더링하는 방식이에요.
- **왜 여기서**: 공고 대부분이 React를 요구하고, 로그인 → 채팅 → 출처 칩 선택처럼 상태 변화가 잦은 화면을 깔끔하게 나누기 좋아요 (`docs/plan.md` 5장).
- **기본 문법 4가지**:
  - `function ChatPage({ user }: Props) { return <header>{user.name}</header> }` : 컴포넌트(UI를 반환하는 함수)와 `props`(부모가 넘겨주는 읽기 전용 매개변수)
  - `const [question, setQuestion] = useState('')` : 컴포넌트 내부 상태 선언 (값을 바꿀 땐 반드시 `setQuestion(...)` 호출)
  - `useEffect(() => { ... }, [])` : 화면이 처음 뜰 때 1회 실행하는 훅 (초기 로그인 복구 등에 사용)
  - `{items.map((item) => <button key={item.n}>...</button>)}` : 배열을 화면 요소 목록으로 반복 출력 (`key` 필수)
- **이 프로젝트의 어디에**: `frontend/src/App.tsx`(로그인/채팅 전환), `frontend/src/components/LoginPage.tsx`, `ChatPage.tsx`, `AnswerMessage.tsx`.
- **흔한 실수**: `messages.push(newMsg)`처럼 상태 배열을 직접 수정하면 React가 변화를 눈치채지 못해 화면이 안 바뀝니다. 항상 `setMessages((prev) => [...prev, newMsg])`처럼 새 배열을 만들어 넘겨야 합니다.

---

## TypeScript (2026-11-24)

- **한 줄**: JavaScript에 정적 타입을 붙여, 브라우저에서 실행하기 전에 컴파일 단계에서 오타·타입 오류를 잡아 주는 언어.
- **비유**: Java의 `interface`와 DTO 클래스처럼 API 요청·응답 구조를 미리 선언해 두고, 필드 이름이 틀리면 IDE와 `tsc`가 바로 빨간 줄로 알려 줘요.
- **왜 여기서**: `docs/api.md`에 약속한 필드(`employeeId`, `retryAfterSeconds`, `citations[].docId` 등)를 화면 코드가 한 글자라도 틀리지 않게 지키고, 가짜 응답(mock)과 실제 `fetch` 구현체를 같은 `interface`로 교체하기 위해 써요 (`docs/plan.md` 5장).
- **기본 문법 4가지**:
  - `export interface User { employeeId: string; name: string; dept: Dept }` : 객체 모양 정의 (Java DTO/interface와 유사)
  - `export type AskStatus = 'ANSWERED' | 'NOT_FOUND' | 'BLOCKED'` : 허용되는 문자열 값만 묶는 유니온 타입 (Java `enum` 대용)
  - `export interface ApiClient { ask(req: AskRequest, token: string): Promise<AskResponse> }` : 비동기 메서드 계약 (`Promise<T>` ≈ Java `CompletableFuture<T>`)
  - `npx tsc --noEmit` : 파일 출력 없이 타입 오류만 전체 검사
- **이 프로젝트의 어디에**: `frontend/src/api/types.ts`(API 계약 타입·`ApiClient` 인터페이스), `mockClient.ts`, `httpClient.ts`.
- **흔한 실수**: API 응답을 급하다고 `any`로 받아 버리면 필드명이 바뀌어도 컴파일이 통과해 런타임에 `undefined` 오류가 납니다. `any` 대신 `types.ts`에 정의한 인터페이스를 써야 합니다.

---

## Vite (2026-11-24)

- **한 줄**: React·TypeScript 코드를 브라우저가 실행할 수 있게 아주 빠르게 묶어(번들링) 주고, 로컬 개발 서버를 띄워 주는 빌드 도구.
- **비유**: Java/Spring의 Gradle(`build.gradle`) + 내장 Tomcat 개발 서버를 합쳐 놓은 역할이에요. 코드를 저장하면 브라우저를 새로고침하지 않아도 바뀐 부분만 즉시 반영(HMR)돼요.
- **왜 여기서**: Next.js처럼 서버 렌더링이 필요 없는 사내 SPA 도구에서 설정이 가장 단순하고 빌드 속도가 빨라요 (`docs/plan.md` 5장).
- **기본 명령 4가지** (`frontend/` 폴더에서 실행):
  - `npm install` : `package.json`의 라이브러리 설치 (Gradle 의존성 받기)
  - `npm run dev` : 로컬 개발 서버 실행 (`http://localhost:5173`)
  - `npm run build` : 타입 검사(`tsc -b`) 후 배포용 정적 파일(`dist/`) 생성
  - `import.meta.env.VITE_USE_MOCK` : `.env` 파일에서 환경 변수 읽기
- **이 프로젝트의 어디에**: `frontend/vite.config.ts`, `frontend/package.json`, `frontend/.env.example`, `frontend/src/api/client.ts`.
- **흔한 실수**: 환경 변수 이름 앞에 `VITE_` 접두어를 빼면 보안상 브라우저 코드(`import.meta.env`)에 노출되지 않아 `undefined`가 됩니다. 반대로 비밀 키는 절대 `VITE_`로 넣으면 안 됩니다(브라우저 번들에 그대로 포함됨).
