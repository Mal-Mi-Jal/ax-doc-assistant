import { MOCK_DOCUMENTS } from './mockDocs'
import {
  ApiError,
  type ApiClient,
  type AskRequest,
  type AskResponse,
  type DocumentResponse,
  type LoginRequest,
  type LoginResponse,
  type RefreshRequest,
  type RefreshResponse,
  type User,
} from './types'

export const DEMO_USERS: Record<string, User> = {
  hr01: { employeeId: 'hr01', name: '윤수아', dept: 'HR', deptName: '인사팀' },
  dev01: { employeeId: 'dev01', name: '정태호', dept: 'DEV', deptName: '개발팀' },
  sales01: { employeeId: 'sales01', name: '조민서', dept: 'SALES', deptName: '영업팀' },
  fin01: { employeeId: 'fin01', name: '임다은', dept: 'FIN', deptName: '재무팀' },
}

const ACCESS_EXPIRES_IN = 900

export interface MockApiClientOptions {
  disableDelay?: boolean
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

interface ParsedMockToken {
  type: 'access' | 'refresh'
  employeeId: string
  generation: number
  state: 'expiring' | 'valid'
}

function buildMockToken(
  type: 'access' | 'refresh',
  employeeId: string,
  generation: number,
  state: 'expiring' | 'valid' = 'valid',
): string {
  return `mock.${type}.${employeeId}.${generation}.${state}`
}

function parseMockToken(token: string): ParsedMockToken | null {
  const parts = token.split('.')
  if (parts.length !== 5 || parts[0] !== 'mock') return null
  const [, type, employeeId, genStr, state] = parts
  if (type !== 'access' && type !== 'refresh') return null
  if (state !== 'expiring' && state !== 'valid') return null
  const generation = Number(genStr)
  if (!Number.isInteger(generation) || generation < 1) return null
  if (!DEMO_USERS[employeeId]) return null
  return { type, employeeId, generation, state }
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

export class MockApiClient implements ApiClient {
  private readonly disableDelay: boolean
  private readonly revokedRefreshTokens = new Set<string>()

  constructor(options: MockApiClientOptions = {}) {
    this.disableDelay = options.disableDelay ?? false
  }

  async login(request: LoginRequest): Promise<LoginResponse> {
    if (!this.disableDelay) await sleep(300)
    const employeeId = request.employeeId.trim()
    const password = request.password.trim()

    if (!employeeId || !password) {
      throw new ApiError(400, 'BAD_REQUEST', '사번과 비밀번호를 모두 입력해 주세요.')
    }

    const user = DEMO_USERS[employeeId]
    if (!user) {
      throw new ApiError(401, 'INVALID_CREDENTIALS', '아이디 또는 비밀번호가 맞지 않아요.')
    }

    // 로그인 직후 첫 /api/ask에서 401 TOKEN_EXPIRED -> refresh -> 재요청 흐름을 1회 재현하기 위해 expiring 상태로 발급
    return {
      accessToken: buildMockToken('access', user.employeeId, 1, 'expiring'),
      refreshToken: buildMockToken('refresh', user.employeeId, 1, 'valid'),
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
    if (!parsed || parsed.type !== 'refresh' || this.revokedRefreshTokens.has(request.refreshToken)) {
      throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
    }

    // api.md 2장: 한 번 쓴 refresh 토큰은 재사용 불가
    this.revokedRefreshTokens.add(request.refreshToken)
    const nextGen = parsed.generation + 1
    return {
      accessToken: buildMockToken('access', parsed.employeeId, nextGen, 'valid'),
      refreshToken: buildMockToken('refresh', parsed.employeeId, nextGen, 'valid'),
      tokenType: 'Bearer',
      expiresIn: ACCESS_EXPIRES_IN,
    }
  }

  async logout(refreshToken: string, _accessToken: string | null): Promise<void> {
    if (!this.disableDelay) await sleep(150)
    // api.md 2-1: 폐기 후 항상 204(본문 없음)와 동일하게 성공 반환
    if (refreshToken.trim()) {
      this.revokedRefreshTokens.add(refreshToken)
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
}
