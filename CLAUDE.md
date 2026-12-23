# CLAUDE.md — 사내 문서 AI 어시스턴트 (포트폴리오 E2E 프로젝트)

이 폴더에서 시작한 세션은 이 파일부터 읽는다. 사용자 응대 규칙(한국어, 초보자 눈높이, Java/Spring 비유,
유료 API는 먼저 묻기, 비밀 값 저장·출력 금지)은 상위 `D:\Claude\CLAUDE.md`를 따른다.

**설계 문서: `docs/plan.md`** — 무엇을·왜·어떻게. 결정이 바뀌면 plan.md를 먼저 고치고 여기 진행 기록에 남긴다.

**Orca로 Claude Code + Gemini CLI를 같이 돌릴 때: `docs/orca-run.md`** — 역할, 파일 소유, 데이터 형식, 붙여 넣을 프롬프트. Gemini는 `GEMINI.md`에서 이 파일들로 들어온다.

## 0. 기한 (가장 중요)

- **최대 2주: 2026-11-21 ~ 2026-12-04.** 날짜를 지키고 범위를 줄인다 (줄일 순서는 plan.md 8장).
- 이 기간에도 지원은 계속한다. 프로젝트 때문에 지원을 미루지 않는다.
- 매일 끝날 때 아래 진행 기록에 "된 것 / 안 된 것 / 다음"을 남긴다.

## 1. 한 줄

가상 회사 문서를 근거로, **직원이 볼 권한이 있는 문서만** 찾아 **출처를 달아** 답하고, 문서에 없으면 모른다고 하는 사내 AI 어시스턴트.
검색 재현율·근거 일치율·권한 유출(0)·지연·비용을 숫자로 보여 준다.

## 2. 절대 원칙

1. **권한은 DB 쿼리가 지킨다.** LLM에는 볼 수 있는 조각만 넘긴다. 프롬프트로 권한을 부탁하지 않는다.
2. **캐시 키에 권한 범위를 넣는다.** 문서가 바뀌면 관련 캐시를 지운다.
3. **출처는 코드가 검사한다.** 넘긴 번호인지, 숫자가 조각에 있는지. 걸리면 답을 버린다.
4. **평가셋을 코드보다 먼저.** 튜닝용과 확인용을 나누고, 확인용은 마지막에 한 번만 돌린다.
5. **가상 데이터만.** 실제 회사 문서·개인정보·실존 회사 이름을 쓰지 않는다 (가상 회사 "모아상회"는 가칭).
6. 유료 LLM 호출은 사용자 허락 후, 호출 수 상한을 코드에 둔다. 키는 환경 변수로만, 커밋·출력 금지.
7. 저장소: 로컬 git, 커밋 작성자는 noreply `207973782+Mal-Mi-Jal@users.noreply.github.com`. 개인 저장소라 확인이 끝난 변경은 `main`에 바로 커밋·푸시해도 된다 (사용자 결정 2026-12-23). 강제 푸시·기록 고치기·공개 배포는 먼저 묻는다.

## 2-1. 새 기술은 쓸 때마다 짧게 설명하기 (사용자 요청, 2026-11-20)

이 프로젝트에는 사용자가 **처음 써 보는 것**이 많다: Docker·Docker Compose, Redis, PostgreSQL pgvector, Spring AI, Flyway, Testcontainers, React, TypeScript, Vite (+ Ollama 텍스트 모델).
그중 하나를 **처음 코드에 넣는 순간** 아래 순서로 짧게 설명하고 나서 쓴다. 길게 강의하지 말고 5~10줄 + 예시 하나.

1. **이게 뭔지 한 줄** + 이미 아는 것에 비유 (예: Redis = 서버들이 같이 쓰는 아주 빠른 `HashMap`, Flyway = DB용 Git 커밋 기록, Docker Compose = 여러 프로그램 실행 순서를 적은 `build.gradle` 같은 설정 파일, TypeScript = 타입을 붙인 JavaScript = Java처럼 컴파일 때 타입 오류를 잡음)
2. **이 프로젝트에서 왜 쓰는지** (plan.md 5장과 연결)
3. **기본 문법·명령 3~5개** — 지금 쓰는 것만 (예: Redis `SET key value EX 60`, `GET`, `INCR`, `EXPIRE` / Docker `docker compose up -d`, `docker compose ps`, `docker compose logs`, `docker compose down`)
4. **실제 코드에서 어디에 어떻게 쓰였는지** 해당 줄을 가리키며 설명
5. **흔한 실수 하나** (예: Redis 키에 만료 시간을 안 넣어서 계속 쌓임, 캐시 키에 권한 범위를 빼서 남의 답이 나감)

설명한 내용은 **`docs/learn-notes.md`에 기술별로 짧게 쌓아 둔다** (나중에 면접 전에 다시 볼 노트). 사용자가 직접 명령을 쳐야 할 때는 어느 터미널·어느 폴더·정확한 명령·예상 출력까지 단계별로 쓴다.

## 3. 이 PC 환경 (2026-11-20 확인)

- Java 21 (21.0.7), Node 22.20.0, Windows, GPU RTX 3060 Ti 8GB
- Ollama 모델: `bge-m3` (임베딩, 1.2GB), `qwen2.5vl:7b` (비전, 6.0GB), `qwen2.5:7b` (답변, 4.7GB, 2026-11-25 받음)
- **Docker Desktop 설치 완료 (2026-11-20, 4.99.0, WSL 2, per-user)**. `wsl --install` 후 재부팅해서 설치함. 쓰기 전에 **Docker Desktop을 먼저 켜야** 함 (안 켜면 `failed to connect to the docker API ... docker_engine` 오류)
- Ollama를 쓴 뒤에는 `ollama stop <모델>` (2026-10-30 GPU 드라이버 멈춤 이력). 브라우저 탭·스크린샷은 최소로
- 미리보기 서버를 띄웠으면 끝날 때 끄고 탭도 닫는다 (코드 법정 BGM이 계속 들렸던 일, 2026-11-20)

## 4. 정한 것 (2026-11-20, 사용자)

1. 답변 LLM: **로컬 Ollama 텍스트 모델 + Claude Haiku, 설정으로 바꾸기**. 텍스트 모델 다운로드(약 4~5GB)는 받기 전에 모델 이름·용량을 말하고 확인. Haiku 호출은 매번 허락 + 상한
2. **Docker Desktop 설치** — 2026-11-20 완료, `docker run hello-world` 동작 확인 (사용자)
3. 공개 배포 대신 **데모 영상 + Docker Compose**
4. **2026-11-21 시작**, 12-04까지

## 5. 폴더 계획

```
docs/plan.md          설계 문서 (무엇·왜·어떻게)
data/docs/            가상 회사 문서 (md), 각 문서 위에 권한 메타데이터
eval/                 평가셋 (튜닝용 / 확인용), 평가 결과
backend/              Spring Boot
frontend/             React + TypeScript (Vite)
docker-compose.yml    Postgres(pgvector) + Redis (+ 앱)
```

## 6. 진행 기록

| 날짜 | 된 것 | 안 된 것 | 다음 |
|---|---|---|---|
| 2026-11-20 | 폴더, 설계 문서(`docs/plan.md`), 이 파일. 공고 비교로 빈 곳 정리 (React·TS, AX RAG, Redis, 배포·운영) | 코드 없음 | 4장 결정 받음. 1일차(11-21): 가상 문서 + 평가셋 먼저 (Docker 필요 없음). 사용자는 Docker Desktop 설치 |
| 2026-11-23 | 11-21·22는 지원으로 시작 못 함. Orca로 Claude Code + Gemini CLI 병행하기로 → `docs/orca-run.md`, `GEMINI.md`, git 저장소(main) 생성 | 문서·평가셋 아직 없음. Gemini CLI·Orca 설치 전 | Orca에서 1일차 단계 A부터 (orca-run.md 6장 프롬프트) |
| 2026-11-23 | (Orca) 단계 A: 문서 40개 + `NOT_COVERED.md`, main에 합침. 팀장 이름 충돌 수정. 단계 B: 질문 Claude 50 + Gemini 50. 현황은 `docs/status.md` (Claude 관리) | — | 단계 C |
| 2026-11-24 | 단계 C: `tools/check_data.py` 오류 0건 (직책 4곳 수정), `tools/split_eval.py`로 `eval/questions.csv` 70 / `eval/holdout.csv` 30 (유형별 층화, 시드 20261124). **1일차 끝** | 1일차가 계획보다 3일 늦게 끝남 (예정 11-21 → 실제 11-24) | 2일차: `docs/api.md` 먼저 → backend + docker-compose / Gemini frontend. 범위가 밀리면 plan.md 8장 순서로 줄이기 |
| 2026-11-24 | (같은 날 이어서) 2일차: api.md v1~1.3, backend 뼈대(Boot 4.1.3, Flyway, compose), frontend 뼈대(Gemini). 3일차: ingest(문서 40/조각 202, bge-m3), Vitest·문서 보기(Gemini). 4일차: 하이브리드 검색 + 유출 테스트 — 튜닝용 1위 정답 90%, 유출 0 (Gemini 유출 시험 40개 포함). 상세는 `docs/status.md` | 하이브리드가 이 평가셋에선 벡터만과 같은 점수 (9일차 다시) | 5일차: 답변 LLM + 출처 검사. Ollama 텍스트 모델은 받기 전에 이름·용량 확인 |
| 2026-11-25 | 5일차: 답변 LLM(qwen2.5:7b) + 출처 검사 + 모름 — 튜닝용 정답 78%(사람 확인 82%), 모름 95%, 유출 0. Gemini 검색 코드 검토 9건·정답 검사 7건 반영 | 답 없는 질문에 자료 숫자를 붙이는 경우(g039)는 숫자 검사로 못 잡음 | 6일차 |
| 2026-11-26 | 6일차: JWT 로그인(type 구분, Redis 회전, 부서는 요청마다 DB) + API 6개, 테스트 58개. 7일차(당김): 스트리밍 제외(사용자 결정), `tools/smoke_api.py` 17/17, 브라우저로 진짜 서버+화면 확인. Gemini: httpClient 테스트(버그 2개 발견), mock 일치, 데모용 화면 | — (마크다운 표시는 Gemini 후속으로 해결) | 8일차: Redis 사용량 제한 + 권한 범위 캐시 + 질문 로그 |
| 2026-11-27 | 8일차: Redis 사용량 제한(Lua) + 권한 범위 캐시(키에 부서·범위 버전) + 질문 로그, Gemini 보안 검토 반영(health 비공개, 토큰 가족 폐기 등). 9일차: ingest·평가가 6일차부터 안 켜지던 버그 수정, 튜닝 5가지 → 최종 기준선 유지(정답 78%, 사람 41/50, 모름 95%, 유출 0). 테스트 86개 | 영업 특례 무시(c024), 옛 전제 질문 [모름](c028), 답 없는 질문에 숫자 붙이기(g039) — 7B 한계로 README에 | 10일차: 관리자 화면 (줄일 순서 1번, 범위 정하기) → 11일차 holdout 최종 측정 |
| 2026-11-30 | 10일차 (Claude): 범위 = 지표 대시보드만(사용자 결정). api.md v1.7, role(V5)·admin01, 지표·최근 질문 API(role은 요청마다 DB, 서울 자정 기준), 테스트 102개, smoke 21/21 | 문서 올리기·권한 편집 안 함. (Gemini 대시보드 탭 `efb180c` 합침, 화면 테스트 40개) | Gemini 결과 확인·합치기 → 11일차 holdout 최종 측정 (한 번만) |
| 2026-11-30 | 11일차 (Claude): holdout 최종 측정 1회 (`FinalRun`이 두 번 못 돌게 막음). 재현율@5 100%, 정답 사람 17/22(부분 포함 20/22), 모름 8/8, 유출 0, p50/p95 744/1266ms → `eval/reports/final-review-2026-11-30.md` | c027 자신 있게 틀림 등 한계는 고치지 않고 기록. Gemini 화면 컨테이너 진행 중 | 12일차: Docker Compose(앱 포함) + README + 데모 영상 |
| 2026-11-30 | 공개 (사용자 OK): github.com/Mal-Mi-Jal/ax-doc-assistant, MIT, 기록 그대로. 공개 전 검토로 README 유출 0의 범위·보고서 이유 문장 바로잡음. **녹화 중 버그 발견**: compose 화면(localhost:3000)에서 브라우저 로그인이 CORS 403 (허용 목록이 5173뿐, smoke는 Origin 없이 보내 못 잡음) → 3000 추가 + 회귀 테스트(되돌리면 403으로 실패 확인) + smoke가 nginx 경유일 때 Origin 붙임, 테스트 107개, smoke 21/21. 데모 영상 `docs/media/demo.mp4`(1분 50초, 자막, 헤드리스 Chrome 자동 조작) + README GIF | 목소리 내레이션 없음 | 이력서·노션·사이트 반영 |
| 2026-12-01 | 12일차 (Claude): 백엔드 Dockerfile + compose 4개 서비스(`docker compose up -d --build` → localhost:3000), smoke 21/21 nginx 경유, Windows localhost IPv6 지연 수정, 루트 README, 테스트 106개 | 데모 영상 녹화는 사용자 (Gemini 대본 진행 중) | Gemini 대본 확인·합치기 → 녹화 → 13~14일차: 이력서·노션·사이트 반영, GitHub 올리기는 사용자에게 먼저 묻기 |
| 2026-12-15 | 화면 다시 디자인 (frontend-design 스킬): 사내 규정집 주제 — 서류 바탕·먹·괘선, 강조색은 출처(남색)에만, 근거 조항을 '제N조' 큰 명조로, 헤더에 열람 범위 칩, 원문 창은 나눔명조. 그림자·그라데이션·둥근 카드·가운뎃점 제거, 데모 사번 카드 → 표, 대시보드 지표는 괘선 사이 숫자. 글꼴은 npm(pretendard, @fontsource/nanum-myeongjo)으로 앱에 포함 (nginx CSP `font-src 'self'`). 화면 테스트 42개, mock 모드로 데스크톱·모바일 확인 | (같은 날) compose로 확인: smoke 21/21, CSP 아래 글꼴 둘 다 로드·콘솔 오류 없음. 데모 다시 녹화 → `docs/media/demo.mp4`(1분 24초, 답 기다리는 구간 4배속, 답 아래 지연은 실제 값) + `demo.gif`. ⑤ 문서에 없는 질문은 점수가 기준 미만인 '회사 건물 주차는 몇 대까지 가능해요?'로 바꿈(전 질문은 점수가 넘어 LLM이 [모름]이라 자막과 안 맞았음). 녹화 자막은 CSP 때문에 CSSOM으로만 그림 | README 상단 '시연 영상'은 GitHub 첨부 URL이라 옛 영상 그대로 (새 mp4를 사용자가 GitHub에 올려야 URL이 생김). 노션 스크린샷 옛 화면 | 새 영상 첨부 URL 받으면 README 교체 → 푸시는 사용자 OK 후 |
| 2026-12-23 | GitHub Actions CI 추가 (`.github/workflows/ci.yml`, 작업 5개: 백엔드 99개 / 권한 유출 시험 8개 / 화면 / 문서·평가셋 / 이미지). `LeakTests`가 131초라 `-PskipLeakTests`로 떼어 동시에 돌림. README 배지, `docs/learn-notes.md` 설명. 배포 조사: 컨테이너 4개 합계 약 590MB(문서 없이 막 켠 상태, Ollama 제외) | 리눅스 러너에서는 푸시해야 확인됨. 공개 배포는 조사만 함(결정 전): AWS 새 계정 크레딧 최대 200달러·6개월, bge-m3를 어디서 돌릴지가 핵심, 답변은 Haiku(코드에 아직 안 붙음), 모델을 바꾸면 기준값 0.53과 평가를 다시 재야 함 | 푸시(사용자 OK 후) → 초록불 확인 → 공개 배포 여부 결정 |
