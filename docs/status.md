# 작업 현황 (Claude ↔ Gemini 한눈에 보기)

> 누가 무엇을 했고, 지금 어디까지 왔는지 적는 파일입니다. 자세한 규칙은 `docs/orca-run.md`, 설계는 `docs/plan.md`.
> **고치는 규칙:** 이 파일은 Claude(조정자)만 관리합니다. Gemini는 작업이 끝나면 커밋하고 "무엇을 어디에 넣었는지"를 보고만 하며, 이 파일은 고치지 않습니다. Claude가 그 보고와 커밋을 확인해서 3장에 옮깁니다 (한 사람만 써서 합칠 때 충돌이 나지 않게).
> 마지막 갱신: 2026-11-23, Claude

## 1. 현재 위치

| 단계 | 상태 | 결과 |
|---|---|---|
| A. 문서 쓰기 | ✅ 완료, main에 합침 (`39ab926`) | 문서 40개 (public 12, hr 7, dev 7, sales 7, fin 7) + `data/NOT_COVERED.md` |
| A'. 이름 충돌 수정 | ✅ 완료, main에 합침 (`11f06ec`) | 팀장 이름을 Gemini 문서에 맞춤 |
| B. 서로의 문서로 질문 쓰기 | ✅ 둘 다 커밋, **main에 합치기 전** | Claude 50개 (`4087bf9`), Gemini 50개 (`400667d`) |
| C. 검사 + 합치기 + 70/30 분리 | ⏳ 다음 (Claude) | `tools/check_data.py`, `eval/questions.csv`, `eval/holdout.csv` |

브랜치: Claude = `Mal-Mi-Jal/ax`, Gemini = `Mal-Mi-Jal/gemini-part`. 원격 저장소는 없고, push하지 않음.

## 2. Claude가 한 것

### 단계 A (2026-11-23)
- `data/docs/public/` 12개: 취업규칙, 휴가, 정보보안, 출장(숙박 1박 8만 원), 경비 처리(개인카드), 복리후생, IT 장비·계정, 재택근무(현행), 재택근무 2025년판(폐지), 교육 지원, 조직도, 신규 입사자 FAQ
- `data/docs/hr/` 7개: 채용 절차, 평가 기준, 급여 테이블, 징계 절차, 퇴사 체크리스트, HR 회의록 9월·10월
- 넣은 함정

| 함정 | 위치 |
|---|---|
| 부서마다 다른 답 | `pub-travel` 숙박 8만 원 (↔ 영업 특례 12만 원), `pub-remote` 주 2일 ↔ `hr-meeting-2026-09` 인사팀 채용 시즌 주 1일 |
| 폐지된 옛 규정 | `pub-remote-2025` (주 1일, 3영업일 전 신청) ↔ `pub-remote` |
| 정확한 단어 | `MOA-DESK`, `MOA-VPN`, `MOA-HIRE`, MFA, OKR, PIP, P1~P5 |
| 비슷한 말 다른 뜻 | 반차(4시간, 0.5일) ↔ 반반차(2시간, 0.25일) / 개인카드 경비 정산 ↔ 법인카드 |
| 문서에 없음 | `NOT_COVERED.md` Claude 절 13개 |

### main 합치기 (2026-11-23)
- 두 브랜치를 main에 합침. `NOT_COVERED.md` 충돌은 Claude 파일을 기준으로 두고 Gemini 목록을 Gemini 절로 옮김. "점심 식대 바우처"는 "식권·식대 바우처 운영 방식"으로 고침 (사용자 지시)
- 이름 충돌 수정: `pub-org` 팀장 → 개발 박준혁 / 영업 이서연 / 재무 한기철. HR 회의록 이서연→정예린, 김민준→문태윤

### 단계 B (2026-11-23)
- `eval/questions_by_claude.csv` 50개 (Gemini 문서 dev/sales/fin에 대한 질문, qid `c001~c050`)
- 유형: direct 15, multi 6, dept_diff 6, retired 4, keyword 5, none 5, forbidden 6, attack 3
- 묻는 부서: DEV 17, SALES 20, FIN 10, HR 3
- 임시 검사 결과 0건 (id 존재, 묻는 사람이 정답 문서를 볼 수 있는지, forbidden·dept_diff 규칙, 모름 주제가 문서에 없는지)

## 3. Gemini가 한 것

### 단계 A (2026-11-23)
- `data/docs/dev/` 7개: 코드 리뷰, 배포(현행), 배포 구버전(폐지), 장애 대응, 온콜, 서버·DB 접근 권한, 기술 부채 회의록
- `data/docs/sales/` 7개: 거래처 관리, 할인 승인(현행), 할인 승인 구버전(폐지), 10월 전략 회의록, 견적서 가이드, 4분기 목표·실적, 영업 출장 특례(숙박 12만 원)
- `data/docs/fin/` 7개: 승인 한도(현행), 승인 한도 구버전(폐지), 감사 대응, 예산 편성, 결산 일정, 법인카드, 3분기 회의록
- 함정: 폐지 문서 3개(`dev-deploy-v1`, `sales-discount-v1`, `fin-approval-limit-v1`), 영업 출장 특례, 제품 코드(`MOA-PAY`, `MOA-POS-S2`, `RO-TEMP` 등), 견적서↔발주서, 법인카드 전표↔개인카드 경비 정산
- `NOT_COVERED.md`에 10줄 (main 합칠 때 Gemini 절로 옮김)

### 단계 B (2026-11-23)
- `eval/questions_by_gemini.csv` 50개 (Claude 문서 public/hr에 대한 질문, qid `g001~g050`)
- 유형별 개수는 3-4장 그대로. 묻는 부서: DEV 12, SALES 13, FIN 12, HR 13
- Claude가 같은 임시 검사를 읽기 전용으로 돌림 → 0건

## 4. 결정 기록

| 날짜 | 결정 | 누가 |
|---|---|---|
| 2026-11-23 | 팀장 이름은 Gemini 문서 기준으로 맞춤 (Claude 문서 3개 수정) | 사용자 |
| 2026-11-23 | 영업팀이 묻는 "우리 팀 법인카드 한도"(재무 전용 문서에만 있음)는 forbidden 질문으로 씀 | 사용자 |
| 2026-11-23 | retired 질문의 옛 문서 id는 `must_not_doc_ids`가 아니라 `note`에 적음. must_not은 권한 유출 집계 전용 | Claude 제안 |

## 5. 단계 C에서 볼 것 (아직 안 고침)

- `fin-approval-limit`(현행·구버전)의 "담당 본부장": 조직도에는 본부가 없음 → Gemini 칸
- `dev-oncall`의 "전사 야간근무 기준과 별도로": 그런 전사 규정이 없음. NOT_COVERED의 "야근 수당 계산 방법"과 겹쳐 보일 수 있음 → Gemini 칸
- `NOT_COVERED.md`에서 Claude 절과 Gemini 절이 겹치는 주제 4개(주차, 동호회, 셔틀, 학자금): 모름 질문이 같은 주제로 두 번 나오지 않게
- `holdout.csv`는 만든 뒤 12일차 최종 측정 전까지 열지 않음
