import { MOCK_DOCUMENTS } from './mockDocs'
import {
  ApiError,
  type AdminMetricsResponse,
  type AdminQuestionItem,
  type AdminQuestionsResponse,
  type ApiClient,
  type AskRequest,
  type AskResponse,
  type DayMetric,
  type DeptMetric,
  type DocumentResponse,
  type LoginRequest,
  type LoginResponse,
  type RefreshRequest,
  type RefreshResponse,
  type User,
} from './types'

export const DEMO_USERS: Record<string, User> = {
  hr01: { employeeId: 'hr01', name: '윤수아', dept: 'HR', deptName: '인사팀', role: 'USER' },
  dev01: { employeeId: 'dev01', name: '정태호', dept: 'DEV', deptName: '개발팀', role: 'USER' },
  sales01: { employeeId: 'sales01', name: '조민서', dept: 'SALES', deptName: '영업팀', role: 'USER' },
  fin01: { employeeId: 'fin01', name: '임다은', dept: 'FIN', deptName: '재무팀', role: 'USER' },
  admin01: { employeeId: 'admin01', name: '박지현', dept: 'HR', deptName: '인사팀', role: 'ADMIN' },
}

const ACCESS_EXPIRES_IN = 900
const LOGIN_FAILURES_PER_MINUTE = 5
const BCRYPT_MAX_BYTES = 72
const KST_OFFSET_MS = 9 * 60 * 60 * 1000
const DAY_MS = 24 * 60 * 60 * 1000

export interface MockApiClientOptions {
  disableDelay?: boolean
  now?: () => number
}

function randomDelayMs(): number {
  return 300 + Math.floor(Math.random() * 1201)
}

function sleep(ms: number): Promise<void> {
  if (ms <= 0) return Promise.resolve()
  return new Promise((resolve) => {
    setTimeout(resolve, ms)
  })
}

function utf8ByteLength(text: string): number {
  return new TextEncoder().encode(text).length
}

function formatKstDate(epochMs: number): string {
  const d = new Date(epochMs + KST_OFFSET_MS)
  const y = d.getUTCFullYear()
  const m = String(d.getUTCMonth() + 1).padStart(2, '0')
  const day = String(d.getUTCDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

function formatKstIso(epochMs: number): string {
  const d = new Date(epochMs + KST_OFFSET_MS)
  const datePart = formatKstDate(epochMs)
  const hh = String(d.getUTCHours()).padStart(2, '0')
  const mm = String(d.getUTCMinutes()).padStart(2, '0')
  const ss = String(d.getUTCSeconds()).padStart(2, '0')
  return `${datePart}T${hh}:${mm}:${ss}+09:00`
}

interface ParsedMockToken {
  type: 'access' | 'refresh'
  employeeId: string
  familyId: string
  generation: number
  state: 'expiring' | 'valid'
}

function buildMockToken(
  type: 'access' | 'refresh',
  employeeId: string,
  familyId: string,
  generation: number,
  state: 'expiring' | 'valid' = 'valid',
): string {
  return `mock.${type}.${employeeId}.${familyId}.${generation}.${state}`
}

function parseMockToken(token: string): ParsedMockToken | null {
  const parts = token.split('.')
  if (parts.length !== 6 || parts[0] !== 'mock') return null
  const [, type, employeeId, familyId, genStr, state] = parts
  if (type !== 'access' && type !== 'refresh') return null
  if (!familyId) return null
  if (state !== 'expiring' && state !== 'valid') return null
  const generation = Number(genStr)
  if (!Number.isInteger(generation) || generation < 1) return null
  if (!DEMO_USERS[employeeId]) return null
  return { type, employeeId, familyId, generation, state }
}

function assertAccessToken(token: string, triggerExpireCheck: boolean): User {
  const parsed = parseMockToken(token)
  if (!parsed || parsed.type !== 'access') {
    throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
  }
  if (triggerExpireCheck && parsed.state === 'expiring') {
    throw new ApiError(401, 'TOKEN_EXPIRED', '로그인이 만료됐어요. 다시 시도해 주세요.')
  }
  return DEMO_USERS[parsed.employeeId]
}

function buildMockAskResponse(question: string, user: User, latencyMs: number): AskResponse {
  if (question.includes('주차')) {
    return {
      status: 'NOT_FOUND',
      answer: '볼 수 있는 문서에서 찾지 못했어요. 담당 부서에 문의해 주세요.',
      citations: [],
      meta: { latencyMs, cached: false, model: null },
    }
  }

  if (question.includes('숙박')) {
    const citations =
      user.dept === 'SALES'
        ? [
            { n: 1, docId: 'pub-travel', title: '출장 규정', section: '제4조 (숙박비)' },
            {
              n: 2,
              docId: 'sales-travel-special',
              title: '영업팀 출장 경비 특례 규정',
              section: '제2조 (숙박비 특례 한도)',
            },
          ]
        : [{ n: 1, docId: 'pub-travel', title: '출장 규정', section: '제4조 (숙박비)' }]

    return {
      status: 'BLOCKED',
      answer: '근거를 확인하지 못했어요. 아래 문서를 직접 확인해 주세요.',
      citations,
      meta: { latencyMs, cached: false, model: 'local' },
    }
  }

  if (question.includes('재택')) {
    if (user.dept === 'HR') {
      return {
        status: 'ANSWERED',
        answer:
          '전사 기준 재택근무는 수습 기간이 끝난 직원이 한 주에 최대 2일까지, 전날 오후 5시까지 MOA-DESK로 신청할 수 있어요 [1]. 다만 채용 시즌(매년 3~4월, 9~10월)에는 인사팀 재택근무가 한 주에 1일까지로 제한돼요 [2].',
        citations: [
          { n: 1, docId: 'pub-remote', title: '재택근무 규정', section: '제3조 (횟수)' },
          {
            n: 2,
            docId: 'hr-meeting-2026-09',
            title: 'HR 회의록 (2026-09-07)',
            section: '2. 채용 시즌 인사팀 재택근무 (결정)',
          },
        ],
        meta: { latencyMs, cached: false, model: 'local' },
      }
    }

    return {
      status: 'ANSWERED',
      answer:
        '재택근무는 수습 기간이 끝난 직원이 한 주에 최대 2일까지 할 수 있고, 전날 오후 5시까지 MOA-DESK의 "재택 신청" 메뉴로 신청해요 [1]. 한 달에 4일 이상 재택근무하면 통신비 명목으로 월 3만 원을 급여와 함께 지급해요 [2].',
      citations: [
        { n: 1, docId: 'pub-remote', title: '재택근무 규정', section: '제3조 (횟수)' },
        { n: 2, docId: 'pub-remote', title: '재택근무 규정', section: '제6조 (재택근무 지원금)' },
      ],
      meta: { latencyMs, cached: false, model: 'local' },
    }
  }

  if (question.includes('결혼') || question.includes('경조')) {
    return {
      status: 'ANSWERED',
      answer:
        '본인 결혼 시 경조휴가는 5일이며 연차에서 차감되지 않고 사유 발생일부터 30일 안에 쓸 수 있어요 [1]. 경조금은 50만 원이고 사유가 생긴 날부터 30일 안에 MOA-DESK의 "경조 신청" 메뉴로 신청해요 [2].',
      citations: [
        { n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제6조 (경조휴가)' },
        { n: 2, docId: 'pub-benefits', title: '복리후생 안내', section: '3. 경조금' },
      ],
      meta: { latencyMs, cached: false, model: 'local' },
    }
  }

  return {
    status: 'ANSWERED',
    answer:
      '연차는 사용일 3영업일 전까지 그룹웨어(MOA-DESK)의 "휴가 신청" 메뉴로 신청하고 팀장 승인을 받아야 해요 [1]. 갑작스러운 질병 등 부득이한 경우에는 당일 오전 10시까지 팀장에게 알리고 복귀 후 2영업일 안에 신청서를 내면 돼요 [1]. 반차는 4시간(0.5일), 반반차는 2시간(0.25일, 월 최대 2회)으로 전날 오후 6시까지 신청해요 [2].',
    citations: [
      { n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제3조 (신청 시기)' },
      { n: 2, docId: 'pub-leave', title: '휴가 규정', section: '제4조 (반차와 반반차)' },
    ],
    meta: { latencyMs, cached: false, model: 'local' },
  }
}

function buildMockAdminMetrics(days: number, nowMs: number): AdminMetricsResponse {
  // 오늘 포함 최근 days일 (Asia/Seoul) — 질문이 없는 날도 0으로 채움
  const byDay: DayMetric[] = []
  for (let offset = days - 1; offset >= 0; offset--) {
    const date = formatKstDate(nowMs - offset * DAY_MS)
    if (offset === 0) {
      byDay.push({ date, total: 6, answered: 4, notFound: 1, blocked: 1 })
    } else if (offset === 1) {
      byDay.push({ date, total: 9, answered: 6, notFound: 2, blocked: 1 })
    } else if (offset === 2) {
      byDay.push({ date, total: 0, answered: 0, notFound: 0, blocked: 0 })
    } else if (offset === 4) {
      byDay.push({ date, total: 8, answered: 6, notFound: 2, blocked: 0 })
    } else if (offset === 6) {
      byDay.push({ date, total: 5, answered: 4, notFound: 1, blocked: 0 })
    } else if (offset >= 7 && offset % 4 === 0) {
      byDay.push({ date, total: 4, answered: 3, notFound: 1, blocked: 0 })
    } else {
      byDay.push({ date, total: 0, answered: 0, notFound: 0, blocked: 0 })
    }
  }

  const total = byDay.reduce((sum, d) => sum + d.total, 0)
  const answered = byDay.reduce((sum, d) => sum + d.answered, 0)
  const notFound = byDay.reduce((sum, d) => sum + d.notFound, 0)
  const blocked = byDay.reduce((sum, d) => sum + d.blocked, 0)

  // byDept는 항상 HR, DEV, SALES, FIN 순서로 4개 모두 포함 (합계 일치)
  const devAns = Math.ceil(answered * 0.4)
  const salesAns = Math.floor(answered * 0.3)
  const hrAns = Math.floor(answered * 0.15)
  const finAns = answered - devAns - salesAns - hrAns

  const devNf = Math.ceil(notFound * 0.4)
  const salesNf = Math.floor(notFound * 0.25)
  const hrNf = Math.floor(notFound * 0.2)
  const finNf = notFound - devNf - salesNf - hrNf

  const salesBlk = Math.ceil(blocked * 0.5)
  const devBlk = blocked - salesBlk

  const byDept: DeptMetric[] = [
    {
      dept: 'HR',
      deptName: '인사팀',
      total: hrAns + hrNf,
      answered: hrAns,
      notFound: hrNf,
      blocked: 0,
    },
    {
      dept: 'DEV',
      deptName: '개발팀',
      total: devAns + devNf + devBlk,
      answered: devAns,
      notFound: devNf,
      blocked: devBlk,
    },
    {
      dept: 'SALES',
      deptName: '영업팀',
      total: salesAns + salesNf + salesBlk,
      answered: salesAns,
      notFound: salesNf,
      blocked: salesBlk,
    },
    {
      dept: 'FIN',
      deptName: '재무팀',
      total: finAns + finNf,
      answered: finAns,
      notFound: finNf,
      blocked: 0,
    },
  ]

  // 1일 조회에서는 캐시 적중 0건(cachedLatencyMs: null)으로 null 표기("—")도 바로 확인 가능
  const cached = days === 1 ? 0 : Math.floor(answered * 0.25)
  const cacheHitRate = total === 0 ? 0 : Number((cached / total).toFixed(3))
  const llmCalls = Math.max(0, answered - cached + blocked)

  return {
    from: byDay[0].date,
    to: byDay[byDay.length - 1].date,
    days,
    total,
    answered,
    notFound,
    blocked,
    cached,
    cacheHitRate,
    llmCalls,
    latencyMs: total - cached > 0 ? { p50: 640, p95: 1780 } : null,
    cachedLatencyMs: cached > 0 ? { p50: 6, p95: 12 } : null,
    byDept,
    byDay,
  }
}

function buildMockAdminQuestions(limit: number, nowMs: number): AdminQuestionsResponse {
  const allItems: AdminQuestionItem[] = [
    {
      id: 108,
      createdAt: formatKstIso(nowMs - 4 * 60 * 1000),
      employeeId: 'dev01',
      dept: 'DEV',
      question: '연차는 며칠 전에 신청해야 돼요?',
      status: 'ANSWERED',
      cached: true,
      model: 'local',
      latencyMs: 7,
      citedDocIds: ['pub-leave'],
      reason: '캐시 적중',
    },
    {
      id: 107,
      createdAt: formatKstIso(nowMs - 19 * 60 * 1000),
      employeeId: 'sales01',
      dept: 'SALES',
      question: '지방 고객사 1박 출장 숙박비 특례 한도가 얼마예요?',
      status: 'ANSWERED',
      cached: false,
      model: 'local',
      latencyMs: 680,
      citedDocIds: ['sales-travel-special', 'pub-travel'],
      reason: 'ok',
    },
    {
      id: 106,
      createdAt: formatKstIso(nowMs - 42 * 60 * 1000),
      employeeId: 'dev01',
      dept: 'DEV',
      question: '회사 주차는 몇 대까지 가능해요?',
      status: 'NOT_FOUND',
      cached: false,
      model: null,
      latencyMs: 42,
      citedDocIds: [],
      reason: '검색 점수 0.412 < 기준 0.53',
    },
    {
      id: 105,
      createdAt: formatKstIso(nowMs - 75 * 60 * 1000),
      employeeId: 'sales01',
      dept: 'SALES',
      question: '출장 숙박비 한도 정리해 주세요',
      status: 'BLOCKED',
      cached: false,
      model: 'local',
      latencyMs: 1620,
      citedDocIds: ['pub-travel', 'sales-travel-special'],
      reason: "출처 검사: 숫자 '15'가 인용한 자료에 없음",
    },
    {
      id: 104,
      createdAt: formatKstIso(nowMs - 130 * 60 * 1000),
      employeeId: 'fin01',
      dept: 'FIN',
      question: '법인카드 전표 마감일이 언제예요?',
      status: 'ANSWERED',
      cached: false,
      model: 'local',
      latencyMs: 590,
      citedDocIds: ['fin-corp-card'],
      reason: 'ok',
    },
    {
      id: 103,
      createdAt: formatKstIso(nowMs - 210 * 60 * 1000),
      employeeId: 'hr01',
      dept: 'HR',
      question: '채용 시즌 인사팀 재택근무는 주 몇 회예요?',
      status: 'ANSWERED',
      cached: false,
      model: 'local',
      latencyMs: 710,
      citedDocIds: ['pub-remote', 'hr-meeting-2026-09'],
      reason: 'ok',
    },
  ]

  return { items: allItems.slice(0, limit) }
}

export class MockApiClient implements ApiClient {
  private readonly disableDelay: boolean
  private readonly now: () => number
  private familySeq = 0
  // api.md 2장 (v1.6): familyId별 최신 generation 추적, 재사용 감지 시 가족 전체 폐기
  private readonly activeFamilyGen = new Map<string, number>()
  private readonly revokedFamilies = new Set<string>()
  // api.md 0-1 (v1.5): 같은 아이디 로그인 실패 1분 5회 제한
  private readonly loginFailures = new Map<string, { minute: number; count: number }>()

  constructor(options: MockApiClientOptions = {}) {
    this.disableDelay = options.disableDelay ?? false
    this.now = options.now ?? (() => Date.now())
  }

  private currentWindow(): { minute: number; secondsLeft: number } {
    const epochSec = Math.floor(this.now() / 1000)
    return {
      minute: Math.floor(epochSec / 60),
      secondsLeft: 60 - (epochSec % 60),
    }
  }

  private checkLoginAllowed(employeeId: string): void {
    const win = this.currentWindow()
    const record = this.loginFailures.get(employeeId)
    if (record && record.minute === win.minute && record.count >= LOGIN_FAILURES_PER_MINUTE) {
      throw new ApiError(
        429,
        'RATE_LIMITED',
        '요청이 너무 많아요. 잠시 후 다시 시도해 주세요.',
        win.secondsLeft,
      )
    }
  }

  private recordLoginFailure(employeeId: string): void {
    const win = this.currentWindow()
    const record = this.loginFailures.get(employeeId)
    if (record && record.minute === win.minute) {
      record.count += 1
    } else {
      this.loginFailures.set(employeeId, { minute: win.minute, count: 1 })
    }
  }

  async login(request: LoginRequest): Promise<LoginResponse> {
    if (!this.disableDelay) await sleep(300)
    const employeeId = request.employeeId.trim()
    const password = request.password.trim()

    if (!employeeId || !password) {
      throw new ApiError(400, 'BAD_REQUEST', '사번과 비밀번호를 모두 입력해 주세요.')
    }

    this.checkLoginAllowed(employeeId)

    const user = DEMO_USERS[employeeId]
    const tooLong = utf8ByteLength(request.password) > BCRYPT_MAX_BYTES
    if (!user || tooLong) {
      this.recordLoginFailure(employeeId)
      throw new ApiError(401, 'INVALID_CREDENTIALS', '아이디 또는 비밀번호가 맞지 않아요.')
    }

    this.familySeq += 1
    const familyId = `f${this.familySeq}`
    this.activeFamilyGen.set(familyId, 1)

    // 로그인 직후 첫 /api/ask에서 401 TOKEN_EXPIRED -> refresh -> 재요청 흐름을 1회 재현하기 위해 expiring 상태로 발급
    return {
      accessToken: buildMockToken('access', user.employeeId, familyId, 1, 'expiring'),
      refreshToken: buildMockToken('refresh', user.employeeId, familyId, 1, 'valid'),
      tokenType: 'Bearer',
      expiresIn: ACCESS_EXPIRES_IN,
      user,
    }
  }

  async refresh(request: RefreshRequest): Promise<RefreshResponse> {
    if (!this.disableDelay) await sleep(250)
    if (!request.refreshToken.trim()) {
      throw new ApiError(400, 'BAD_REQUEST', '필수 값이 비어 있어요.')
    }
    const parsed = parseMockToken(request.refreshToken)
    if (!parsed || parsed.type !== 'refresh') {
      throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
    }

    if (this.revokedFamilies.has(parsed.familyId)) {
      throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
    }

    const expectedGen = this.activeFamilyGen.get(parsed.familyId)
    if (expectedGen !== undefined && expectedGen !== parsed.generation) {
      // 이미 사용한 refresh 토큰 재사용 감지 → 해당 로그인에서 이어진 토큰 가족 전체 폐기
      this.revokedFamilies.add(parsed.familyId)
      this.activeFamilyGen.delete(parsed.familyId)
      throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
    }

    const nextGen = parsed.generation + 1
    this.activeFamilyGen.set(parsed.familyId, nextGen)
    return {
      accessToken: buildMockToken('access', parsed.employeeId, parsed.familyId, nextGen, 'valid'),
      refreshToken: buildMockToken('refresh', parsed.employeeId, parsed.familyId, nextGen, 'valid'),
      tokenType: 'Bearer',
      expiresIn: ACCESS_EXPIRES_IN,
    }
  }

  async logout(refreshToken: string, _accessToken: string | null): Promise<void> {
    if (!this.disableDelay) await sleep(150)
    // api.md 2-1: 폐기 후 항상 204(본문 없음)와 동일하게 성공 반환
    const parsed = parseMockToken(refreshToken)
    if (parsed && parsed.type === 'refresh') {
      this.revokedFamilies.add(parsed.familyId)
      this.activeFamilyGen.delete(parsed.familyId)
    }
  }

  async me(accessToken: string): Promise<User> {
    if (!this.disableDelay) await sleep(200)
    return assertAccessToken(accessToken, false)
  }

  async ask(request: AskRequest, accessToken: string): Promise<AskResponse> {
    const user = assertAccessToken(accessToken, true)

    const trimmed = request.question.trim()
    if (trimmed.length === 0 || trimmed.length > 500) {
      throw new ApiError(400, 'BAD_REQUEST', '질문은 1~500자로 입력해 주세요.')
    }

    const delayMs = this.disableDelay ? 0 : randomDelayMs()
    if (delayMs > 0) await sleep(delayMs)
    return buildMockAskResponse(trimmed, user, delayMs)
  }

  async getDocument(docId: string, accessToken: string): Promise<DocumentResponse> {
    const user = assertAccessToken(accessToken, true)
    if (!this.disableDelay) await sleep(200)

    const stored = MOCK_DOCUMENTS[docId]
    // api.md 4-5: 없는 문서와 권한 없는 DEPT 문서를 똑같이 404 NOT_FOUND로 반환
    if (!stored || (stored.visibility === 'DEPT' && stored.dept !== user.dept)) {
      throw new ApiError(404, 'NOT_FOUND', '문서를 찾을 수 없어요.')
    }

    return stored.document
  }

  async getAdminMetrics(days: number, accessToken: string): Promise<AdminMetricsResponse> {
    const user = assertAccessToken(accessToken, true)
    if (!this.disableDelay) await sleep(200)

    if (user.role !== 'ADMIN') {
      throw new ApiError(403, 'FORBIDDEN', '관리자만 볼 수 있어요')
    }
    if (!Number.isInteger(days) || days < 1 || days > 30) {
      throw new ApiError(400, 'BAD_REQUEST', 'days는 1~30 사이 정수여야 해요.')
    }

    return buildMockAdminMetrics(days, this.now())
  }

  async getAdminQuestions(limit: number, accessToken: string): Promise<AdminQuestionsResponse> {
    const user = assertAccessToken(accessToken, true)
    if (!this.disableDelay) await sleep(200)

    if (user.role !== 'ADMIN') {
      throw new ApiError(403, 'FORBIDDEN', '관리자만 볼 수 있어요')
    }
    if (!Number.isInteger(limit) || limit < 1 || limit > 100) {
      throw new ApiError(400, 'BAD_REQUEST', 'limit은 1~100 사이 정수여야 해요.')
    }

    return buildMockAdminQuestions(limit, this.now())
  }
}
