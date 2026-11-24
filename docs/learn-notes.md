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
