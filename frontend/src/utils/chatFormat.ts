import type { AskMeta, AskStatus, Dept } from '../api/types'

export const MAX_QUESTION_LENGTH = 500
export const DEFAULT_RETRY_AFTER_SECONDS = 30

export interface StatusDisplay {
  icon: string
  label: string
  className: string
}

export const STATUS_DISPLAY: Record<AskStatus, StatusDisplay> = {
  ANSWERED: {
    icon: '✓',
    label: '문서에서 찾은 답',
    className: 'status-answered',
  },
  NOT_FOUND: {
    icon: '○',
    label: '찾지 못함',
    className: 'status-not-found',
  },
  BLOCKED: {
    icon: '!',
    label: '근거 확인 실패, 원문을 직접 확인해 주세요',
    className: 'status-blocked',
  },
}

export function formatLatencySeconds(latencyMs: number): string {
  const safeMs = Number.isFinite(latencyMs) && latencyMs >= 0 ? latencyMs : 0
  const seconds = safeMs / 1000
  if (safeMs < 100) {
    return `${seconds.toFixed(2)}초`
  }
  return `${seconds.toFixed(1)}초`
}

export function formatAnswerMeta(meta: AskMeta): string {
  const latency = formatLatencySeconds(meta.latencyMs)
  let base: string
  if (meta.model === null) {
    base = `문서 검색만, ${latency} (AI를 부르지 않음)`
  } else if (meta.model === 'haiku') {
    base = `Claude Haiku, ${latency}`
  } else {
    base = `로컬 모델, ${latency}`
  }
  return meta.cached ? `${base}, 캐시` : base
}

export interface SectionParts {
  /** 조항 번호 ("제3조") — 조항 형식이 아니면 null */
  mark: string | null
  /** 조항 제목 ("신청 시기"). 조항 형식이 아니면 절 이름 전체 ("3. 경조금") */
  name: string
}

// "제3조 (신청 시기)" → { mark: "제3조", name: "신청 시기" }. 그 밖의 절("3. 경조금", "개요")은 이름 그대로
export function splitSection(section: string): SectionParts {
  const trimmed = section.trim()
  const article = /^(제\s*\d+\s*조(?:의\s*\d+)?)\s*(?:\((.*)\))?\s*(.*)$/.exec(trimmed)
  if (article) {
    const name = (article[2] ?? article[3] ?? '').trim()
    return { mark: article[1].replace(/\s+/g, ''), name }
  }
  return { mark: null, name: trimmed }
}

export interface QuestionInputState {
  trimmedLength: number
  counterText: string
  isEmpty: boolean
  isOverLimit: boolean
  inputDisabled: boolean
  canSubmit: boolean
}

export function getQuestionInputState(
  rawText: string,
  options: { waiting: boolean; rateLimitSeconds: number },
): QuestionInputState {
  const trimmedLength = rawText.trim().length
  const isEmpty = trimmedLength === 0
  const isOverLimit = trimmedLength > MAX_QUESTION_LENGTH
  const inputDisabled = options.waiting || options.rateLimitSeconds > 0
  const canSubmit = !inputDisabled && !isEmpty && !isOverLimit

  return {
    trimmedLength,
    counterText: `${trimmedLength}/${MAX_QUESTION_LENGTH}`,
    isEmpty,
    isOverLimit,
    inputDisabled,
    canSubmit,
  }
}

export function normalizeRetryAfterSeconds(seconds?: number): number {
  if (typeof seconds === 'number' && Number.isFinite(seconds) && seconds > 0) {
    return Math.ceil(seconds)
  }
  return DEFAULT_RETRY_AFTER_SECONDS
}

export function tickCountdown(seconds: number): number {
  if (!Number.isFinite(seconds) || seconds <= 1) {
    return 0
  }
  return Math.floor(seconds) - 1
}

export function formatRateLimitMessage(seconds: number): string {
  return `잠시 후 다시 시도해 주세요 (${Math.max(0, Math.ceil(seconds))}초)`
}

export function formatLoginRateLimitMessage(seconds: number): string {
  return `로그인 시도가 너무 많아요. ${Math.max(0, Math.ceil(seconds))}초 후 다시 시도해 주세요.`
}

export interface ExampleQuestion {
  tag: string
  text: string
}

const EXAMPLE_QUESTIONS_BY_DEPT: Record<Dept, readonly ExampleQuestion[]> = {
  HR: [
    { tag: '전사 휴가', text: '연차랑 반반차 신청 마감 시간이 각각 어떻게 되나요?' },
    { tag: '인사팀 재택', text: '채용 시즌일 때 우리 인사팀 재택근무 기준 알려 주세요' },
    { tag: '채용 매뉴얼', text: '신규 면접관이 꼭 들어야 하는 교육이랑 평가표 작성 규칙이 궁금해요' },
  ],
  DEV: [
    { tag: '배포 절차', text: '정기 배포 금지 요일이랑 롤백 조건 정리해 주세요' },
    { tag: '서버 권한', text: '운영 DB 조회용 임시 권한은 몇 시간 유지되고 누가 승인하나요?' },
    { tag: 'IT 장비·보안', text: '회사 노트북 교체 주기랑 분실 시 신고 기한 알려 주세요' },
  ],
  SALES: [
    { tag: '영업 출장 특례', text: '지방 고객사 방문 출장 갈 때 숙박비랑 식대 특례 기준 알려 주세요' },
    { tag: '할인 승인', text: '고객사 할인율 구간별로 누구 승인이 필요한지 정리해 주세요' },
    { tag: '거래처 관리', text: '신규 거래처한테 기술 자료 보내기 전에 챙겨야 할 계약 절차가 뭐예요?' },
  ],
  FIN: [
    { tag: '법인·개인카드', text: '법인카드 전표 마감일이랑 개인카드 경비 정산 기한 비교해 주세요' },
    { tag: '지출 결의', text: '지출 결의 금액 구간별 최종 결재권자 기준 알려 주세요' },
    { tag: '결산 일정', text: '월간 결산 마감 이후 전표 수정이 필요하면 어떻게 처리하나요?' },
  ],
}

export function getExampleQuestions(dept: Dept): readonly ExampleQuestion[] {
  return EXAMPLE_QUESTIONS_BY_DEPT[dept]
}
