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
- **흔한 실수**: Docker Desktop을 안 켜고 명령을 침 → `failed to connect to the docker API ... dockerDesktopLinuxEngine`. 고래 아이콘이 "Engine running"인지 먼저 확인 (2026-11-24에 실제로 겪음)

## Docker Compose (2일차, 2026-11-24, Claude)

- **한 줄**: 컨테이너 여러 개(Postgres, Redis …)를 **설정 파일 하나**로 같이 켜고 끄는 도구.
- **비유**: `build.gradle`이 "이 프로젝트에 필요한 라이브러리 목록"이라면, `docker-compose.yml`은 "이 프로젝트에 필요한 서버 프로그램 목록 + 설정". `./gradlew build`처럼 `docker compose up` 한 줄이면 됨.
- **왜 여기서**: 면접관이 저장소를 받아서 명령 한 줄로 DB·Redis를 똑같이 띄울 수 있게 (plan.md 5장 "실행 환경").
- **기본 명령** (저장소 맨 위 폴더에서):
  - `docker compose up -d` : 백그라운드로 켜기 (`-d` = 터미널을 붙잡지 않음). `--wait`를 붙이면 healthy가 될 때까지 기다림
  - `docker compose ps` : 상태 보기 (`healthy`면 정상)
  - `docker compose logs postgres` : 로그 보기
  - `docker compose down` : 끄기 (데이터는 남음) / `docker compose down -v` : 데이터까지 지우기
  - `docker compose exec postgres psql -U moa -d moa` : 컨테이너 안에서 DB에 접속
- **이 프로젝트의 어디에**: `docker-compose.yml`. `ports: "127.0.0.1:5432:5432"`는 "내 PC의 5432 → 컨테이너의 5432", 앞의 `127.0.0.1`은 내 PC에서만 접속 가능하게. `volumes: pgdata`는 컨테이너를 지워도 DB 데이터를 남기는 저장 공간. `healthcheck`는 "진짜 접속 가능한지" 검사
- **흔한 실수**: 이미지 태그를 `latest`로 두면 언젠가 다른 버전이 받아져서 어제 되던 게 오늘 안 됨 → `pgvector/pgvector:0.8.1-pg17`, `redis:7.4-alpine`처럼 버전을 고정

## PostgreSQL + pgvector (2일차, Claude)

- **한 줄**: Postgres(관계형 DB)에 **벡터(숫자 1,024개짜리 배열) 저장과 "가까운 순서" 검색**을 더해 주는 확장.
- **비유**: 평소 쓰던 MySQL/Postgres 테이블에 `vector(1024)`라는 새 컬럼 타입이 생기고, `ORDER BY 거리`로 "뜻이 비슷한 문장 순"으로 정렬할 수 있게 되는 것.
- **왜 여기서**: 권한 필터(`WHERE visibility = 'PUBLIC' OR dept = :userDept`)와 벡터 검색을 **한 SQL**에서 해야 권한 있는 조각만 상위 k개로 뽑힘 (plan.md 6장 ①). 벡터 DB를 따로 두면 이게 어려움.
- **기본 문법**:
  - `CREATE EXTENSION IF NOT EXISTS vector;` : 확장 켜기 (DB마다 한 번)
  - `embedding vector(1024)` : 컬럼 타입 (bge-m3가 1,024차원)
  - `embedding <=> '[0.1,0.2,…]'::vector` : 코사인 거리 (0이면 같은 방향 = 가장 비슷)
  - `CREATE INDEX … USING hnsw (embedding vector_cosine_ops);` : 빠른 근사 검색 인덱스
- **이 프로젝트의 어디에**: `backend/src/main/resources/db/migration/V1__init.sql` (`chunks.embedding`), 테스트 `InfraConnectionTests.vectorColumnStoresBgeM3SizedEmbeddingAndComputesDistance` (자기 자신과의 거리 = 0)
- **흔한 실수**: 임베딩 모델의 차원과 컬럼 차원이 다름 → INSERT 때 오류. 모델을 바꾸면 컬럼도 바꾸는 마이그레이션이 필요

## Redis (2일차, Claude)

- **한 줄**: 서버들이 같이 쓰는 **아주 빠른 메모리 `HashMap`**. 키마다 만료 시간을 붙일 수 있음.
- **비유**: `ConcurrentHashMap`을 서버 밖에 하나 두고 여러 서버가 같이 쓰는 것. 재시작해도 앱 메모리와 달리 안 날아감(설정에 따라).
- **왜 여기서**: 사용자별 사용량 제한(분당 N회)과 답변 캐시 (plan.md 5장, 8일차). Agent 프로젝트의 메모리 제한은 재시작하면 초기화됐음.
- **기본 명령** (`docker compose exec redis redis-cli`로 들어가서):
  - `SET key value EX 60` : 60초 뒤 사라지는 값 저장
  - `GET key` / `DEL key`
  - `INCR key` : 숫자 1 올리기 (사용량 세기에 씀)
  - `TTL key` : 남은 만료 시간(초). `-1`이면 만료 없음 = 계속 쌓임
- **이 프로젝트의 어디에**: `docker-compose.yml`의 `redis`, `application.yml`의 `spring.data.redis`, 테스트 `redisStoresValueWithExpiry` (Java에선 `StringRedisTemplate.opsForValue().set(key, value, Duration)`)
- **흔한 실수**: ① 만료 시간을 안 붙여서 키가 계속 쌓임 ② **캐시 키에 권한 범위를 빼서** 영업팀 답이 개발팀에게 나감 (plan.md 6장 ②)

## Flyway (2일차, Claude)

- **한 줄**: DB 테이블 변경을 **번호 붙은 SQL 파일**로 기록하고, 앱이 켜질 때 아직 안 돌린 파일만 순서대로 실행해 주는 도구.
- **비유**: DB용 Git 커밋 기록. `V1__init.sql`, `V2__add_logs.sql`이 커밋이고, DB 안의 `flyway_schema_history` 테이블이 "어디까지 적용했는지" 기록한 `git log`.
- **왜 여기서**: RamenLog의 `ddl-auto: update`는 JPA가 테이블을 몰래 바꿔서 운영 DB에서 위험했음. 이번엔 테이블은 Flyway만 만들고 JPA는 `ddl-auto: validate`(검사만).
- **기본 규칙**:
  - 파일 위치 `src/main/resources/db/migration/`, 이름 `V<번호>__<설명>.sql` (밑줄 두 개)
  - 앱 시작 로그: `Successfully applied 1 migration … now at version v1`
  - 확인: `SELECT version, description, success FROM flyway_schema_history;`
- **이 프로젝트의 어디에**: `V1__init.sql` (users, documents, chunks + pgvector + 권한 CHECK 제약)
- **흔한 실수**: 이미 실행된 `V1` 파일을 고침 → 다음 실행 때 checksum 불일치로 앱이 안 켜짐. 바꿀 게 생기면 **`V2__...sql`을 새로** 만든다

## Testcontainers (2일차, Claude)

- **한 줄**: JUnit 테스트가 시작될 때 Docker로 **진짜 DB·Redis를 잠깐 띄우고**, 끝나면 지우는 라이브러리.
- **비유**: H2 같은 가짜 DB 대신, 테스트 한 번마다 일회용 진짜 Postgres를 빌려 쓰는 것.
- **왜 여기서**: H2엔 pgvector가 없고, Postgres 전용 동작도 못 봄 (RamenLog의 약점). 4일차 "권한 필터가 진짜 DB에서 막히는지" 유출 테스트의 바탕.
- **기본 문법**:
  - `new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"))`
  - `@ServiceConnection` : 컨테이너 주소·포트·비밀번호를 스프링 설정에 자동 연결 (application.yml을 안 고쳐도 됨)
  - `@Import(TestcontainersConfiguration.class)` + `@SpringBootTest`
  - 실행: `cd backend` → `./gradlew test` (Docker Desktop이 켜져 있어야 함)
- **이 프로젝트의 어디에**: `backend/src/test/java/com/moa/assistant/TestcontainersConfiguration.java`, `InfraConnectionTests.java`
- **흔한 실수 (실제로 겪음, 2026-11-24)**: Postgres는 트랜잭션 안에서 SQL 오류가 한 번 나면 그 뒤 SQL을 전부 거부함(`25P02 current transaction is aborted`). `@Transactional` 테스트 안에서 "실패해야 하는 INSERT"를 두 번 하면 두 번째는 엉뚱한 이유로 실패 → 실패를 확인하는 테스트는 트랜잭션 없이, 또는 하나씩. H2였다면 이 차이를 못 봤음

---

## Spring AI (3일차, 2026-11-24, Claude)

- **한 줄**: Ollama·Claude 같은 AI 모델을 Spring 방식(자동 설정 + 인터페이스 주입)으로 부르게 해 주는 Spring 공식 라이브러리.
- **비유**: DB를 `DataSource`/`JdbcTemplate` 인터페이스로 쓰고 실제 DB(MySQL, Postgres)는 설정으로 바꾸듯, AI도 `EmbeddingModel`·`ChatModel` 인터페이스로 쓰고 실제 모델(Ollama, Anthropic)은 `application.yml`로 바꿈.
- **왜 여기서**: 답변 모델을 "로컬 Ollama ↔ Claude Haiku" 설정으로 바꾸기로 해서 (CLAUDE.md 4장). 오늘은 임베딩만.
- **기본 사용**:
  - 의존성: `org.springframework.ai:spring-ai-starter-model-ollama` (버전은 BOM `spring-ai-bom:2.0.1`이 정함)
  - 설정: `spring.ai.ollama.base-url`, `spring.ai.ollama.embedding.options.model: bge-m3`, `spring.ai.model.chat: none`(답변 모델 끄기)
  - 코드: 생성자로 `EmbeddingModel` 주입 → `embeddingModel.embed(List<String>)` → `List<float[]>` (문장마다 1,024개 숫자)
  - 테스트: `EmbeddingModel`을 직접 구현한 가짜를 `@Primary` 빈으로 → Ollama 없이 테스트
- **이 프로젝트의 어디에**: `backend/.../ingest/IngestService.java` (임베딩만 Spring AI, 저장은 JdbcTemplate로 우리 테이블에), `FakeEmbeddingConfiguration.java`(테스트)
- **왜 Spring AI의 VectorStore는 안 쓰나 (면접 질문거리)**: VectorStore는 자기 테이블에 권한을 메타데이터 JSON으로 넣는 구조. 우리는 권한을 `documents` 테이블 조인의 `WHERE`로 거르고 싶어서(plan.md 6장 ①) 저장·검색 SQL은 직접 씀
- **흔한 실수**: Spring Boot와 Spring AI 버전 짝이 안 맞음 → 시작할 때 클래스를 못 찾음. 이번엔 start.spring.io 호환표로 Boot 4.1.3 + Spring AI 2.0.1을 먼저 확인함 (Boot 4.2는 Spring AI 정식판이 아직 없음)

## 하이브리드 검색 개념 (4일차, 2026-11-24, Claude)

새 도구는 아니지만 면접에서 설명해야 하는 개념 네 가지.

- **bigram 토큰 (한글 키워드 검색)**: "연차는" → "연차", "차는"처럼 두 글자씩 겹쳐 자름. Postgres 기본 전문 검색은 한국어 조사를 못 떼서, 한중일 검색에서 흔한 방식. 코드 `KeywordTokenizer`. 흔한 실수: 조사가 붙은 단어 통째로 색인 → "연차를"로 물으면 "연차는"이 안 걸림
- **IDF (드문 단어일수록 중요)**: 점수 = 겹친 토큰마다 `ln(1 + (N − n + 0.5)/(n + 0.5))` 합 (N = 볼 수 있는 조각 수, n = 그 토큰을 가진 조각 수). "해요"처럼 흔한 토큰은 0에 가깝고 "ro-temp"처럼 드문 토큰은 큼. BM25에서 반복 횟수·길이 보정을 뺀 형태. N을 **권한 필터를 거친 조각**으로 세서, 남의 부서 문서가 점수 계산에도 끼지 않음
- **RRF (순위로 섞기)**: 최종 점수 = 1/(60 + 벡터 순위) + 1/(60 + 키워드 순위). 코사인(0~1)과 IDF 합(0~수십)은 단위가 달라 더할 수 없지만 순위는 섞을 수 있음
- **HNSW + WHERE 함정 → iterative scan**: 벡터 인덱스는 "가까운 후보 몇 개"를 먼저 뽑고 WHERE로 거름 → 권한 필터가 많이 거르면 결과가 k개보다 적게 나옴 (= 검색 후 필터와 같은 문제, plan.md 6장 ①). pgvector 0.8의 `SET LOCAL hnsw.iterative_scan = strict_order`로 모자라면 더 훑게 함. 테스트 `LeakTests.filterDoesNotShrinkResultsBelowK`
- **평가 지표가 너무 쉬운지 의심하기 (실제로 겪음)**: 조각 202개에서 5개를 뽑으면 재현율@5가 98~100%로 꽉 차서 비교가 안 됨. 1위 정답률·MRR·"폐지 문서 섞임"을 더하자 방식 차이가 보임 (폐지 포함 6/6 섞임 → 제외 0/6)

## Ollama 텍스트 모델 + Spring AI ChatModel (5일차, 2026-11-25, Claude)

- **한 줄**: 내 PC GPU에서 도는 챗봇 모델(qwen2.5:7b, 4.7GB). Spring AI `ChatModel` 인터페이스로 부름 — `JdbcTemplate`이 DB 종류와 상관없이 같은 코드이듯, Ollama든 Claude든 같은 코드
- **왜 여기서**: 사내 문서가 밖으로 안 나가고 비용 0 (plan.md 5장). Haiku는 나중에 설정만 바꿔 비교
- **기본 명령**: `ollama pull qwen2.5:7b`(받기) / `ollama ps`(GPU에 올라간 모델) / `ollama stop qwen2.5:7b`(내리기) / `ollama run qwen2.5:7b "안녕"`(바로 시험)
- **코드**: `chatModel.call(new Prompt(List.of(new SystemMessage(규칙), new UserMessage(자료+질문)))).getResult().getOutput().getText()` — `backend/.../answer/AnswerService.java`
- **설정 (Spring AI 2.0)**: `spring.ai.ollama.chat.model`, `temperature: 0.0`, `seed: 42`, `num-ctx`, `keep-alive`. **2.0에서는 `chat.options.*`가 아니라 `chat.*` 바로 아래** (임베딩도 `embedding.keep-alive`). 옛 키를 쓰면 오류 없이 조용히 무시됨 → 3일차 keep-alive가 안 먹은 원인. 설정 클래스(`OllamaChatProperties`)를 javap로 열어서 확인함
- **흔한 실수**: temperature를 기본값으로 두면 같은 질문에 매번 다른 답 → 평가 숫자가 흔들림. 0 + seed 고정
- **평가에서 배운 것 (면접 이야기거리)**
  - 자동 판정 규칙을 바꾸면 "좋아진 것처럼" 보임: v1 56% → v2 78% 중 **+12점은 판정 변경, +10점이 실제 개선**. 옛 답을 새 판정으로 다시 채점해서 나눔
  - 출처 검사의 구멍을 평가가 찾음: 자료의 "5xx"의 5 때문에 지어낸 "5분"이 통과 → 영문자에 붙은 숫자는 코드로 보고 제외
  - 검사가 못 잡는 것: 자료의 숫자를 엉뚱한 상황에 붙이기 (g039 "해외 출장도 국내와 같은 8만 원"). 숫자 검사는 "없는 숫자"만 잡음

## Spring Security OAuth2 Resource Server로 JWT 검사 (6일차, 2026-11-26, Claude)

- **한 줄**: Spring Security에 들어 있는 "JWT 검사기". RamenLog처럼 필터를 직접 짜지 않고, 서명·만료·발급자 검사는 Spring 부품에 맡기고 `type` 검사만 덧붙임
- **왜 여기서**: 직접 짜다 빠뜨리기 쉬운 검사(만료, 서명 알고리즘 고정)를 줄이고, RamenLog 약점(access/refresh 구분 없음)을 처음부터 막으려고
- **기본 코드** (`backend/.../auth/SecurityConfig.java`, `JwtService.java`)
  - `http.oauth2ResourceServer(o -> o.jwt(j -> j.decoder(accessDecoder)))` — Authorization: Bearer 토큰을 자동 검사
  - `NimbusJwtDecoder.withSecretKey(key).macAlgorithm(HS256)` + `JwtClaimValidator("type", "access"::equals)` — 검사기를 access용·refresh용 둘로 나눠 서로 바꿔 쓰면 거절
  - 컨트롤러: `@AuthenticationPrincipal Jwt jwt` → `jwt.getSubject()` = 아이디
  - refresh 회전: Redis `GETDEL auth:refresh:<jti>` (있는지 보고 지우기를 한 번에 → 같은 토큰으로 두 번 오면 하나만 통과)
- **이 프로젝트에서 정한 것**: 토큰에 부서를 넣지 않음. **부서는 요청마다 DB에서** 읽어 권한을 정함 → 부서 이동이 다음 요청부터 바로 반영 (테스트 `departmentIsReadFromDatabaseNotFromToken`)
- **흔한 실수 (Gemini가 미리 짚음)**: `permitAll` 경로에서도 리소스 서버가 Authorization 헤더를 검사함 → 만료된 access 헤더가 붙은 로그아웃이 401로 막힘. `BearerTokenResolver`가 `/api/auth/**`에서 헤더를 읽지 않게 함 (테스트 `logoutWorksEvenWithExpiredAccessHeaderAndRevokesRefresh`)
- **또 하나**: Security를 넣으면 Security 필터가 MVC보다 먼저 요청을 받으므로 CORS 설정도 `CorsConfigurationSource` 빈 한 곳으로 옮김 (예전 `WebConfig` 삭제)

## Redis 실전: 권한 범위 캐시 · Lua 사용량 제한 (8일차, 2026-11-27, Claude)

- **캐시 키 설계 (원칙 2, 면접 질문거리)**: `ask:cache:<부서>:p<전사 버전>:d<부서 버전>:<질문 SHA-256>`
  - 부서가 키에 있어서 영업팀 답이 개발팀에게 갈 수 없음. **테스트로 증명**: 키에서 부서를 빼면 `OpsTests.cachedAnswerOfOneDepartmentIsNeverServedToAnother`가 실패 (변이 시험)
  - 무효화는 "지우기"가 아니라 **버전 올리기**: 문서가 바뀌면 ingest가 `INCR ask:version:<범위>` → 옛 키는 아무도 안 찾고 TTL(24h)로 사라짐. 어떤 키를 지울지 찾을 필요가 없고, 새 문서가 추가돼 검색 순위가 바뀌는 경우도 덮음. 옮긴 문서는 옛 범위·새 범위 둘 다 올림
  - 정확히 같은 질문만 (공백·NFC만 맞춤). 비슷한 질문까지 묶으면 Agent 프로젝트의 캐시 오탐
  - BLOCKED는 저장 안 함 (일시적인 모델 실수를 하루 동안 굳히지 않게)
- **Lua 스크립트 (새로 씀)**: Redis 안에서 명령 여러 개를 한 덩어리로 실행. DB 트랜잭션처럼 중간에 끼어들 수 없음
  - `local n = redis.call('INCR', KEYS[1]) if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end return n`
  - Java: `redis.execute(new DefaultRedisScript<>(lua, Long.class), List.of(key), ttl)` — `backend/.../ops/RateLimiter.java`
  - **흔한 실수**: INCR과 EXPIRE를 따로 보내다 그 사이 서버가 죽으면 만료 없는 키가 남아 그 사람은 영원히 429
- **고정 창(fixed window) 사용량 제한**: 키 `rate:ask:<아이디>:<분 번호>`. 단순하지만 창 경계에서 최대 2배까지 몰릴 수 있음 (59초에 10번 + 61초에 10번). 더 정확히 하려면 sliding window — 지금 규모에선 과함
- **로그인 실패 제한**: 같은 아이디 1분 5회 실패면 맞는 비밀번호도 429. 없는 아이디도 똑같이 셈 (있는지 없는지 티 안 나게)
- **실측 (진짜 qwen2.5)**: 같은 질문 488ms → 캐시 5ms. 같은 질문을 영업팀이 하면 새로 계산 (`cached=false`)
- **경합 (Gemini 검토로 고침)**: 캐시 키를 조회 때 한 번 만들고 저장 때도 그 키를 씀. 저장 때 다시 만들면, 답을 만드는 1~3초 사이 문서가 바뀌어 버전이 오른 경우 **옛 답이 새 버전 키에** 들어가 24시간 남음
- **장애 정책 (fail-open / fail-closed)**: Redis가 죽으면? 사용량 제한·캐시는 보호·최적화 장치라 통과(fail-open)하고 경고만 → 답은 계속 나감. 로그인은 refresh 토큰을 Redis에 저장해야 해서 어차피 못 하니 막음(fail-closed). "무엇이 죽으면 무엇을 포기하나"를 기능마다 정해 두는 게 면접 질문거리

## LLM 품질 튜닝에서 배운 것 (9일차, 2026-11-27, Claude)

- **변수 하나씩**: 프롬프트·검색 가산점을 설정 값(`app.answer.prompt-version`, `app.search.own-dept-boost`)으로 바꿀 수 있게 하고, 환경 변수로 한 번에 하나씩 바꿔 평가 (`APP_ANSWER_PROMPT_VERSION=2 ./gradlew evalAnswer`)
- **질문별 비교**: 총점만 보면 속음. 기준선과 질문별로 "무엇이 좋아지고 나빠졌나"를 봐야 함 (v3b: 자동 74%였지만 사람 판정으로는 기준선과 같음)
- **자동 판정의 한계**: 날짜 표기(2026-12-18 ↔ 12월 18일), 말 바꿈(가능 ↔ 신청할 수 있습니다)을 못 알아봄 → 사람이 다시 본 숫자를 따로 적음. 판정 규칙을 중간에 바꾸면 효과가 섞이므로 9일차엔 고정
- **과적합 막기**: 프롬프트 예시는 평가셋·문서에 없는 가상 규정으로. 튜닝은 튜닝용만, holdout은 마지막에 한 번
- **7B 모델의 한계**: 규칙을 세게 하면 모름↑·정답↓, 약하게 하면 반대. 품질을 지킨 건 코드(출처 검사, 기준값). 면접 답: "프롬프트로 안 되는 건 코드로 막고, 그다음은 모델 비교"

## 관리자 지표 SQL과 역할 확인 (10일차, 2026-11-30, Claude)

- **`FILTER (WHERE …)`**: 한 번 훑으면서 조건별로 따로 셈. `count(*) FILTER (WHERE status = 'ANSWERED')` — Java로 치면 `stream().filter(...).count()`를 여러 개 한 번에. `GROUP BY` 여러 번보다 쿼리가 하나
- **`percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms)`**: p95 = "느린 쪽 5%의 경계". 평균은 느린 몇 건이 숨어 버려서 지연은 p50/p95로 봄. 값 사이를 이어서 계산함 (`[100,200,300,400,1000]`의 p95 = 400 + 0.8×600 = 880)
- **캐시 적중은 지연에서 따로**: 섞으면 캐시가 많을수록 p50이 좋아 보이는 착시 (실제 처리 355ms vs 캐시 몇 ms)
- **날짜 경계는 시간대를 정해서**: DB는 UTC로 저장 → "오늘"은 `LocalDate.now(Asia/Seoul)`의 자정부터. `(created_at AT TIME ZONE 'Asia/Seoul')::date`로 하루를 묶음. `Clock`을 주입하면 경계를 테스트로 고정할 수 있음 (Spring에서 `Clock` 빈 주입하는 것과 같은 요령)
- **빈 날·빈 부서 채우기는 Java에서**: SQL은 있는 것만 돌려주므로, 기간의 모든 날짜를 돌며 없으면 0 → 화면이 그대로 그림
- **역할 확인 = 부서와 같은 원칙**: 토큰에 role을 넣으면 강등해도 15분 동안 관리자. 요청마다 DB에서 읽음 (`@PreAuthorize("hasRole")`도 토큰 권한을 보면 같은 문제)
- 흔한 실수: `@RequestParam int days`로 받으면 `?days=abc`의 타입 오류가 컨트롤러보다 먼저 나서 **일반 직원에게 403 대신 400**이 감 (규칙이 새어 나감). 문자열로 받아 관리자 확인 뒤 검사

## 앱을 컨테이너로: Dockerfile + Compose 전체 실행 (12일차, 2026-12-01, Claude)

- **Dockerfile = 이미지를 만드는 순서표** (Gradle 빌드 스크립트 같은 것). **멀티 스테이지**: 1단계(JDK)에서 `bootJar`로 jar를 만들고, 2단계(JRE)에는 jar 하나만 복사 → Gradle·소스가 최종 이미지에 안 들어감 (`backend/Dockerfile`)
- 의존성 층을 먼저: `build.gradle`만 복사해 `dependencies`를 받은 뒤 소스를 복사 → 소스만 바뀌면 의존성 층을 캐시로 재사용해 빌드가 빨라짐
- root로 돌리지 않기: `useradd app` + `USER app` (컨테이너가 뚫려도 권한이 작게)
- 명령: `docker build -t moa-backend ./backend`, `docker compose up -d --build`, `docker compose ps`, `docker compose logs -f backend`, `docker compose down`
- **컨테이너 안의 localhost는 그 컨테이너 자신**: DB는 `postgres`, Redis는 `redis`(서비스 이름), PC의 Ollama는 `host.docker.internal`로 찾음 (`docker-compose.yml`의 `DB_HOST`, `OLLAMA_BASE_URL`)
- **켜지는 순서**: `depends_on` + `condition: service_healthy` → DB가 healthy일 때 백엔드, 백엔드가 healthy일 때 화면. healthcheck는 `curl -fs http://localhost:8080/actuator/health`
- 흔한 실수 (실제로 겪음): Windows는 `localhost`를 **IPv6(::1)로 먼저** 찾음. 포트를 `127.0.0.1`에만 열면 접속마다 0.2초(curl)~2초(Python) 지연 → `[::1]:3000:80`도 같이 열어 2ms로. 서버가 느린 줄 알기 쉬운 함정 (`127.0.0.1`로 재 보면 바로 구별됨)

## GitHub Actions로 자동 테스트 (CI, 2026-12-23, Claude)

- **한 줄**: 푸시하거나 PR을 올릴 때마다 GitHub이 깨끗한 리눅스 컴퓨터를 빌려 테스트를 대신 돌려 주는 것. CI = 합칠 때마다 자동으로 확인하기
- **비유**: 동료가 매번 저장소를 새로 받아 `./gradlew test`를 돌려 보고 초록불·빨간불로 알려 주는 것
- **왜 여기서**: 내 PC에서만 되는 상태를 걸러 냄. 내 PC에는 `.env`, 켜 둔 DB, 받아 둔 모델이 있지만 CI에는 아무것도 없음. 테스트의 임베딩·LLM이 가짜라 Ollama 없이 돌고, DB·Redis는 Testcontainers가 띄움
- **기본 문법** (`.github/workflows/ci.yml`):
  - `on: push / pull_request`: 언제 돌릴지
  - `jobs:`: 할 일 묶음. 서로 **동시에** 돎
  - `steps:`: 한 묶음 안의 순서. `uses:`는 남이 만든 단계 쓰기, `run:`은 명령 실행
  - `strategy.matrix`: 같은 묶음을 값만 바꿔 여러 개로 (여기서는 백엔드 테스트 / 권한 유출 시험)
- **이 프로젝트의 어디에**: 작업 5개 = 백엔드 테스트 99개, 권한 유출 시험 8개, 화면 린트·테스트·빌드, 문서·평가셋 검사, Docker 이미지 빌드. `LeakTests` 하나가 131초로 가장 느려서 따로 떼어 동시에 돌림 (`-PskipLeakTests`, `backend/build.gradle`)
- **흔한 실수**: Windows에서 커밋한 `gradlew`는 실행 권한이 없어 리눅스에서 `Permission denied` → `sh ./gradlew`로 실행. 비밀 값을 yml에 직접 적는 것도 금지 (필요하면 저장소 Secrets)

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

---

## Vitest (3일차, 2026-11-24, Gemini)

- **한 줄**: Vite 프로젝트에서 TypeScript 코드를 브라우저 없이 아주 빠르게 단위 테스트하는 테스트 프레임워크.
- **비유**: Java의 **JUnit 5 + Mockito**와 똑같은 역할이에요. `describe`가 테스트 클래스, `it`이 `@Test` 메서드, `expect`가 `assertThat`, `vi.fn()`이 `mock()`에 해당합니다.
- **왜 여기서**: 토큰 동시 갱신 1회 규칙(`inFlightRefresh`), 새로고침 시 401 vs 네트워크 오류 분기, 부서 권한 격리(타 부서 문서 404)처럼 눈으로 매번 눌러 보기 힘든 핵심 규칙을 코드로 자동 검증하기 위해 써요.
- **기본 문법·명령 4가지**:
  - `describe('이름', () => { it('동작', async () => { ... }) })` : 테스트 묶음과 개별 테스트 정의
  - `expect(값).toBe(기대값)` / `await expect(promise).rejects.toMatchObject({ status: 404 })` : 결과·예외 검증
  - `const mockFn = vi.fn()` / `expect(mockFn).toHaveBeenCalledTimes(1)` : 가짜 함수 생성 및 호출 횟수 확인
  - `npm test` (`vitest run`) : `frontend/` 폴더에서 전체 테스트를 한 번 실행하고 종료
- **이 프로젝트의 어디에**: `frontend/package.json`(`vitest` devDependency 및 `test` 스크립트), `frontend/src/api/client.test.ts`(가짜 `ApiClient`를 주입한 토큰·권한 단위 테스트).
- **흔한 실수**: 브라우저 전용 객체(`window.sessionStorage`)에 직접 묶인 코드를 테스트하려다 Node 환경에서 실패하거나, 테스트끼리 전역 상태를 공유해 순서에 따라 결과가 흔들립니다. `createAuthSessionClient(fakeApi, memoryStore)`처럼 의존성을 인자로 주입할 수 있게 나누면 테스트가 깔끔해집니다.
