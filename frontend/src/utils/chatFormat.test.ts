import { describe, expect, it } from 'vitest'
import {
  formatAnswerMeta,
  splitSection,
  formatLatencySeconds,
  formatLoginRateLimitMessage,
  formatRateLimitMessage,
  getExampleQuestions,
  getQuestionInputState,
  MAX_QUESTION_LENGTH,
  normalizeRetryAfterSeconds,
  STATUS_DISPLAY,
  tickCountdown,
} from './chatFormat'

describe('chatFormat — 상태 라벨 및 메타 문구', () => {
  it('ANSWERED / NOT_FOUND / BLOCKED 각각 한국어 라벨과 비색상 아이콘을 가진다', () => {
    expect(STATUS_DISPLAY.ANSWERED.label).toBe('문서에서 찾은 답')
    expect(STATUS_DISPLAY.NOT_FOUND.label).toBe('찾지 못함')
    expect(STATUS_DISPLAY.BLOCKED.label).toBe('근거 확인 실패, 원문을 직접 확인해 주세요')

    expect(STATUS_DISPLAY.ANSWERED.icon).toBeTruthy()
    expect(STATUS_DISPLAY.NOT_FOUND.icon).toBeTruthy()
    expect(STATUS_DISPLAY.BLOCKED.icon).toBeTruthy()
    expect(
      new Set([
        STATUS_DISPLAY.ANSWERED.icon,
        STATUS_DISPLAY.NOT_FOUND.icon,
        STATUS_DISPLAY.BLOCKED.icon,
      ]).size,
    ).toBe(3)
  })

  it('meta.model과 latencyMs, cached에 따라 메타 문구를 정확히 만든다', () => {
    expect(formatLatencySeconds(500)).toBe('0.5초')
    expect(formatLatencySeconds(40)).toBe('0.04초')

    expect(formatAnswerMeta({ latencyMs: 500, cached: false, model: 'local' })).toBe(
      '로컬 모델, 0.5초',
    )
    expect(formatAnswerMeta({ latencyMs: 40, cached: false, model: null })).toBe(
      '문서 검색만, 0.04초 (AI를 부르지 않음)',
    )
    expect(formatAnswerMeta({ latencyMs: 120, cached: true, model: 'local' })).toBe(
      '로컬 모델, 0.1초, 캐시',
    )
    expect(formatAnswerMeta({ latencyMs: 830, cached: false, model: 'haiku' })).toBe(
      'Claude Haiku, 0.8초',
    )
  })
})

describe('chatFormat — 500자 입력 카운터 및 전송 가능 규칙', () => {
  it('빈 문자열과 공백만 있는 입력은 전송 불가이고 0/500으로 표시된다', () => {
    const empty = getQuestionInputState('   ', { waiting: false, rateLimitSeconds: 0 })
    expect(empty.counterText).toBe('0/500')
    expect(empty.isEmpty).toBe(true)
    expect(empty.isOverLimit).toBe(false)
    expect(empty.canSubmit).toBe(false)
  })

  it('1~500자 입력은 전송 가능하고, 501자부터는 초과 상태로 전송이 비활성화된다', () => {
    const exact500 = getQuestionInputState('가'.repeat(MAX_QUESTION_LENGTH), {
      waiting: false,
      rateLimitSeconds: 0,
    })
    expect(exact500.counterText).toBe('500/500')
    expect(exact500.isOverLimit).toBe(false)
    expect(exact500.canSubmit).toBe(true)

    const over501 = getQuestionInputState('가'.repeat(MAX_QUESTION_LENGTH + 1), {
      waiting: false,
      rateLimitSeconds: 0,
    })
    expect(over501.counterText).toBe('501/500')
    expect(over501.isOverLimit).toBe(true)
    expect(over501.canSubmit).toBe(false)
  })

  it('대기 중이거나 429 카운트다운이 남아 있으면 입력과 전송 모두 비활성화된다', () => {
    const whileWaiting = getQuestionInputState('연차 신청', {
      waiting: true,
      rateLimitSeconds: 0,
    })
    expect(whileWaiting.inputDisabled).toBe(true)
    expect(whileWaiting.canSubmit).toBe(false)

    const whileRateLimited = getQuestionInputState('연차 신청', {
      waiting: false,
      rateLimitSeconds: 12,
    })
    expect(whileRateLimited.inputDisabled).toBe(true)
    expect(whileRateLimited.canSubmit).toBe(false)
  })
})

describe('chatFormat — 429 카운트다운 및 부서별 예시 질문', () => {
  it('retryAfterSeconds를 올림 정규화하고 0까지 1초씩 줄이며 안내 문구를 만든다', () => {
    expect(normalizeRetryAfterSeconds(12.2)).toBe(13)
    expect(normalizeRetryAfterSeconds(undefined)).toBe(30)
    expect(normalizeRetryAfterSeconds(0)).toBe(30)

    expect(formatRateLimitMessage(15)).toBe('잠시 후 다시 시도해 주세요 (15초)')
    expect(formatLoginRateLimitMessage(42)).toBe(
      '로그인 시도가 너무 많아요. 42초 후 다시 시도해 주세요.',
    )
    expect(tickCountdown(3)).toBe(2)
    expect(tickCountdown(1)).toBe(0)
    expect(tickCountdown(0)).toBe(0)
  })

  it('4개 부서 모두 각각 3개의 예시 질문을 제공한다', () => {
    for (const dept of ['HR', 'DEV', 'SALES', 'FIN'] as const) {
      const examples = getExampleQuestions(dept)
      expect(examples).toHaveLength(3)
      for (const item of examples) {
        expect(item.text.trim().length).toBeGreaterThan(0)
        expect(item.text.trim().length).toBeLessThanOrEqual(MAX_QUESTION_LENGTH)
      }
    }
  })
})

describe('splitSection', () => {
  it('조항 번호와 제목을 나눈다', () => {
    expect(splitSection('제3조 (신청 시기)')).toEqual({ mark: '제3조', name: '신청 시기' })
    expect(splitSection('제12조의2 (특례)')).toEqual({ mark: '제12조의2', name: '특례' })
    expect(splitSection('1. 식대')).toEqual({ mark: null, name: '1. 식대' })
    expect(splitSection('개요')).toEqual({ mark: null, name: '개요' })
    expect(splitSection('제4조')).toEqual({ mark: '제4조', name: '' })
  })
})
