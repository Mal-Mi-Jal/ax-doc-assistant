import { describe, expect, it, vi } from 'vitest'
import { createAuthSessionClient } from './client'
import { MockApiClient } from './mockClient'
import { createMemoryTokenStore } from './tokenStore'
import {
  ApiError,
  NetworkError,
  type ApiClient,
  type AskResponse,
  type DocumentResponse,
  type User,
} from './types'

const DEV_USER: User = {
  employeeId: 'dev01',
  name: '정태호',
  dept: 'DEV',
  deptName: '개발팀',
  role: 'USER',
}

function createFakeApiClient(overrides: Partial<ApiClient> = {}): ApiClient {
  return {
    login: vi.fn(),
    refresh: vi.fn(),
    logout: vi.fn(),
    me: vi.fn(),
    ask: vi.fn(),
    getDocument: vi.fn(),
    getAdminMetrics: vi.fn(),
    getAdminQuestions: vi.fn(),
    ...overrides,
  }
}

describe('AuthSessionClient (token & refresh logic)', () => {
  it('두 개의 동시 요청이 모두 TOKEN_EXPIRED를 받아도 refresh는 정확히 1회만 호출되고 둘 다 재시도 성공한다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: 'expired-access',
      refreshToken: 'refresh-1',
    })

    let resolveRefresh!: () => void
    const refreshGate = new Promise<void>((resolve) => {
      resolveRefresh = resolve
    })

    const refreshMock = vi.fn(async ({ refreshToken }: { refreshToken: string }) => {
      expect(refreshToken).toBe('refresh-1')
      await refreshGate
      return {
        accessToken: 'fresh-access',
        refreshToken: 'refresh-2',
        tokenType: 'Bearer',
        expiresIn: 900,
      }
    })

    const askMock = vi.fn(
      async ({ question }: { question: string }, accessToken: string): Promise<AskResponse> => {
        if (accessToken === 'expired-access') {
          throw new ApiError(401, 'TOKEN_EXPIRED', '로그인이 만료됐어요.')
        }
        expect(accessToken).toBe('fresh-access')
        return {
          status: 'ANSWERED',
          answer: `답변: ${question}`,
          citations: [],
          meta: { latencyMs: 10, cached: false, model: 'local' },
        }
      },
    )

    const session = createAuthSessionClient(
      createFakeApiClient({ refresh: refreshMock, ask: askMock }),
      tokenStore,
    )

    const req1 = session.askQuestion('연차 신청 기한')
    const req2 = session.askQuestion('재택근무 횟수')

    // 두 요청 모두 TOKEN_EXPIRED를 받고 같은 in-flight refresh를 기다리도록 마이크로태스크 플러시
    await Promise.resolve()
    await Promise.resolve()
    resolveRefresh()

    const [res1, res2] = await Promise.all([req1, req2])

    expect(refreshMock).toHaveBeenCalledTimes(1)
    expect(askMock).toHaveBeenCalledTimes(4)
    expect(res1.response.answer).toBe('답변: 연차 신청 기한')
    expect(res2.response.answer).toBe('답변: 재택근무 횟수')
    expect(res1.tokenRefreshed).toBe(true)
    expect(res2.tokenRefreshed).toBe(true)
    expect(tokenStore.getAccessToken()).toBe('fresh-access')
    expect(tokenStore.getRefreshToken()).toBe('refresh-2')
  })

  it('restoreSession: 토큰이 없으면 API를 부르지 않고 unauthenticated를 반환한다', async () => {
    const tokenStore = createMemoryTokenStore()
    const refreshMock = vi.fn()
    const meMock = vi.fn()
    const session = createAuthSessionClient(
      createFakeApiClient({ refresh: refreshMock, me: meMock }),
      tokenStore,
    )

    const result = await session.restoreSession()

    expect(result).toEqual({ status: 'unauthenticated' })
    expect(refreshMock).not.toHaveBeenCalled()
    expect(meMock).not.toHaveBeenCalled()
  })

  it('restoreSession: refresh가 401을 반환하면 토큰을 지우고 unauthenticated를 반환한다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: null,
      refreshToken: 'expired-refresh',
    })
    const refreshMock = vi.fn(async () => {
      throw new ApiError(401, 'INVALID_TOKEN', '갱신 토큰이 유효하지 않아요.')
    })

    const session = createAuthSessionClient(
      createFakeApiClient({ refresh: refreshMock }),
      tokenStore,
    )

    const result = await session.restoreSession()

    expect(result).toEqual({ status: 'unauthenticated' })
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(tokenStore.getRefreshToken()).toBeNull()
  })

  it('restoreSession: 네트워크 오류(fetch 실패)면 토큰을 유지하고 network_error를 반환한다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: null,
      refreshToken: 'valid-refresh',
    })
    const refreshMock = vi.fn(async () => {
      throw new NetworkError('서버에 연결할 수 없어요.')
    })

    const session = createAuthSessionClient(
      createFakeApiClient({ refresh: refreshMock }),
      tokenStore,
    )

    const result = await session.restoreSession()

    expect(result).toEqual({
      status: 'network_error',
      message: '서버에 연결할 수 없어요.',
    })
    expect(tokenStore.getRefreshToken()).toBe('valid-refresh')
  })

  it('restoreSession: 새로고침 후 refresh 성공 + me 성공 시 토큰을 회전 저장하고 authenticated를 반환한다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: null,
      refreshToken: 'refresh-1',
    })
    const refreshMock = vi.fn(async () => ({
      accessToken: 'access-2',
      refreshToken: 'refresh-2',
      tokenType: 'Bearer',
      expiresIn: 900,
    }))
    const meMock = vi.fn(async (token: string) => {
      expect(token).toBe('access-2')
      return DEV_USER
    })

    const session = createAuthSessionClient(
      createFakeApiClient({ refresh: refreshMock, me: meMock }),
      tokenStore,
    )

    const result = await session.restoreSession()

    expect(result).toEqual({ status: 'authenticated', user: DEV_USER })
    expect(tokenStore.getAccessToken()).toBe('access-2')
    expect(tokenStore.getRefreshToken()).toBe('refresh-2')
  })

  it('logout: 서버 logout 호출이 실패해도 로컬 토큰을 모두 지운다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: 'access-1',
      refreshToken: 'refresh-1',
    })
    const logoutMock = vi.fn(async () => {
      throw new NetworkError('서버에 연결할 수 없어요.')
    })

    const session = createAuthSessionClient(
      createFakeApiClient({ logout: logoutMock }),
      tokenStore,
    )

    await session.logout()

    expect(logoutMock).toHaveBeenCalledWith('refresh-1', 'access-1')
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(tokenStore.getRefreshToken()).toBeNull()
  })

  it('getDocument: 404 NOT_FOUND를 그대로 전달하고 토큰은 지우지 않는다', async () => {
    const tokenStore = createMemoryTokenStore({
      accessToken: 'access-1',
      refreshToken: 'refresh-1',
    })
    const getDocumentMock = vi.fn(async (): Promise<DocumentResponse> => {
      throw new ApiError(404, 'NOT_FOUND', '문서를 찾을 수 없어요.')
    })

    const session = createAuthSessionClient(
      createFakeApiClient({ getDocument: getDocumentMock }),
      tokenStore,
    )

    await expect(session.getDocument('sales-travel-special')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
    })
    expect(tokenStore.getAccessToken()).toBe('access-1')
    expect(tokenStore.getRefreshToken()).toBe('refresh-1')
  })
})

describe('MockApiClient (응답 분기 및 부서 권한 격리)', () => {
  async function loginAs(employeeId: string) {
    const mockApi = new MockApiClient({ disableDelay: true })
    const tokenStore = createMemoryTokenStore()
    const session = createAuthSessionClient(mockApi, tokenStore)
    await session.login(employeeId, 'pw1234')
    return { mockApi, tokenStore, session }
  }

  it('"주차" 질문은 NOT_FOUND와 빈 출처, model: null을 반환한다', async () => {
    const { session } = await loginAs('dev01')
    const { response, tokenRefreshed } = await session.askQuestion('회사 주차 몇 대까지 돼요?')

    // 로그인 직후 첫 ask에서 TOKEN_EXPIRED -> refresh -> 재요청이 자동 수행됨
    expect(tokenRefreshed).toBe(true)
    expect(response.status).toBe('NOT_FOUND')
    expect(response.answer).toBe('볼 수 있는 문서에서 찾지 못했어요. 담당 부서에 문의해 주세요.')
    expect(response.citations).toEqual([])
    expect(response.meta.model).toBeNull()
  })

  it('"숙박" 질문은 BLOCKED를 반환하고 SALES 사용자는 sales-travel-special 출처를 받는다', async () => {
    const { session } = await loginAs('sales01')
    const { response } = await session.askQuestion('출장 숙박비 한도가 얼마예요?')

    expect(response.status).toBe('BLOCKED')
    const docIds = response.citations.map((item) => item.docId)
    expect(docIds).toContain('pub-travel')
    expect(docIds).toContain('sales-travel-special')

    // SALES 사용자는 본인 부서 특례 문서 원문도 열람할 수 있다
    const doc = await session.getDocument('sales-travel-special')
    expect(doc.docId).toBe('sales-travel-special')
    expect(doc.sections.some((s) => s.section === '제2조 (숙박비 특례 한도)')).toBe(true)
  })

  it('DEV 사용자는 어떤 질문에서도 타 부서 DEPT 문서를 출처로 받지 않으며 직접 조회해도 404 NOT_FOUND가 난다', async () => {
    const { session } = await loginAs('dev01')

    const questions = [
      '출장 숙박비 한도가 얼마예요?',
      '재택근무 횟수가 며칠이에요?',
      '연차는 며칠 전에 신청해요?',
      '본인 결혼 경조금 얼마예요?',
    ]

    for (const q of questions) {
      const { response } = await session.askQuestion(q)
      for (const citation of response.citations) {
        expect(citation.docId.startsWith('sales-')).toBe(false)
        expect(citation.docId.startsWith('hr-')).toBe(false)
        expect(citation.docId.startsWith('fin-')).toBe(false)
      }
    }

    // 타 부서 DEPT 문서 직접 조회 -> 없는 문서와 똑같이 404 NOT_FOUND
    await expect(session.getDocument('sales-travel-special')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
    })
    await expect(session.getDocument('hr-meeting-2026-09')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
    })
    await expect(session.getDocument('does-not-exist')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
    })

    // 전사 PUBLIC 문서는 정상 열람
    const pubLeave = await session.getDocument('pub-leave')
    expect(pubLeave.docId).toBe('pub-leave')
    expect(pubLeave.title).toBe('휴가 규정')
  })

  it('HR 사용자는 hr-meeting-2026-09 첫 절 "개요"를 포함해 열람할 수 있고, 회전·로그아웃된 refresh 토큰은 401 INVALID_TOKEN이다', async () => {
    const { mockApi, tokenStore, session } = await loginAs('hr01')
    const firstRefresh = tokenStore.getRefreshToken()!

    // 첫 getDocument에서 TOKEN_EXPIRED -> refresh 회전 후 성공
    const doc = await session.getDocument('hr-meeting-2026-09')
    expect(doc.sections[0]).toEqual({
      section: '개요',
      content:
        '- 참석: 박지현(팀장), 정예린, 문태윤, 윤수아, 한도현, 오지우 (6명)\n- 안건: 하반기 채용 계획, 채용 시즌 인사팀 근무 방식',
    })

    // 이미 회전된 옛 refresh 토큰 재사용 -> 401 INVALID_TOKEN
    await expect(mockApi.refresh({ refreshToken: firstRefresh })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_TOKEN',
    })

    // 현재 refresh 토큰도 로그아웃 후 재사용 불가
    const currentRefresh = tokenStore.getRefreshToken()!
    await session.logout()
    await expect(mockApi.refresh({ refreshToken: currentRefresh })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_TOKEN',
    })
  })

  it('api.md v1.6: 같은 아이디 로그인 5회 실패 후 6회차는 올바른 비밀번호여도 429 RATE_LIMITED와 retryAfterSeconds를 반환한다', async () => {
    // 10초 시점의 고정 시계 (현재 1분 창 남은 시간 = 50초)
    let fakeNowMs = 1_700_000_050_000 // epochSec = 1700000050 -> % 60 = 10 -> secondsLeft = 50
    const mockApi = new MockApiClient({ disableDelay: true, now: () => fakeNowMs })

    // 72바이트 초과 비밀번호로 5회 실패 (실제 존재하는 demo 사번 dev01)
    const tooLongPw = 'a'.repeat(73)
    for (let i = 0; i < 5; i++) {
      await expect(mockApi.login({ employeeId: 'dev01', password: tooLongPw })).rejects.toMatchObject({
        status: 401,
        code: 'INVALID_CREDENTIALS',
      })
    }

    // 6회차: 올바른 비밀번호를 넣어도 429 RATE_LIMITED (retryAfterSeconds 포함)
    await expect(mockApi.login({ employeeId: 'dev01', password: 'valid-pw' })).rejects.toMatchObject({
      status: 429,
      code: 'RATE_LIMITED',
      retryAfterSeconds: 50,
    })

    // 존재하지 않는 아이디도 5회 실패 후 동일하게 429 (아이디 존재 여부를 흘리지 않음)
    for (let i = 0; i < 5; i++) {
      await expect(mockApi.login({ employeeId: 'nobody', password: 'pw' })).rejects.toMatchObject({
        status: 401,
        code: 'INVALID_CREDENTIALS',
      })
    }
    await expect(mockApi.login({ employeeId: 'nobody', password: 'pw' })).rejects.toMatchObject({
      status: 429,
      code: 'RATE_LIMITED',
      retryAfterSeconds: 50,
    })

    // 다음 1분 창으로 넘어가면 dev01 로그인 재허용
    fakeNowMs += 55_000
    const ok = await mockApi.login({ employeeId: 'dev01', password: 'valid-pw' })
    expect(ok.user.employeeId).toBe('dev01')
  })

  it('api.md v1.6: 이미 사용한 refresh 토큰을 재전송하면 토큰 가족 전체가 폐기되어 최신 토큰도 401 INVALID_TOKEN으로 실패한다', async () => {
    const mockApi = new MockApiClient({ disableDelay: true })
    const login1 = await mockApi.login({ employeeId: 'dev01', password: 'pw' })
    const otherSession = await mockApi.login({ employeeId: 'dev01', password: 'pw' })

    // R1 -> R2 회전
    const rotated = await mockApi.refresh({ refreshToken: login1.refreshToken })
    expect(rotated.refreshToken).not.toBe(login1.refreshToken)

    // 이미 쓴 R1을 다시 보냄 -> 재사용 감지, 가족 전체 폐기
    await expect(mockApi.refresh({ refreshToken: login1.refreshToken })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_TOKEN',
    })

    // 같은 가족의 최신 토큰 R2도 함께 폐기되어 실패해야 함
    await expect(mockApi.refresh({ refreshToken: rotated.refreshToken })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_TOKEN',
    })

    // 별도 로그인 세션(다른 가족)은 영향받지 않음
    const otherRotated = await mockApi.refresh({ refreshToken: otherSession.refreshToken })
    expect(otherRotated.accessToken).toBeTruthy()
  })

  it('api.md v1.7: admin01(ADMIN)은 관리자 지표·질문 조회가 가능하고, 일반 USER는 403 FORBIDDEN을 받는다', async () => {
    const fixedNow = Date.parse('2026-11-30T02:00:00Z') // KST 2026-11-30 11:00
    const mockApi = new MockApiClient({ disableDelay: true, now: () => fixedNow })

    // admin01 로그인 -> role: ADMIN, dept: HR
    const adminStore = createMemoryTokenStore()
    const adminSession = createAuthSessionClient(mockApi, adminStore)
    const adminUser = await adminSession.login('admin01', 'pw')
    expect(adminUser).toMatchObject({ employeeId: 'admin01', dept: 'HR', role: 'ADMIN' })

    const metrics7 = await adminSession.getAdminMetrics(7)
    expect(metrics7.days).toBe(7)
    expect(metrics7.from).toBe('2026-11-24')
    expect(metrics7.to).toBe('2026-11-30')
    expect(metrics7.byDept.map((d) => d.dept)).toEqual(['HR', 'DEV', 'SALES', 'FIN'])
    expect(metrics7.byDay).toHaveLength(7)
    expect(metrics7.byDay.some((d) => d.total === 0)).toBe(true)
    expect(metrics7.byDept.reduce((sum, d) => sum + d.total, 0)).toBe(metrics7.total)

    // 1일 조회는 캐시 0건 -> cachedLatencyMs가 null
    const metrics1 = await adminSession.getAdminMetrics(1)
    expect(metrics1.byDay).toHaveLength(1)
    expect(metrics1.cachedLatencyMs).toBeNull()

    const recent = await adminSession.getAdminQuestions(3)
    expect(recent.items).toHaveLength(3)

    // 일반 USER(dev01)가 관리자 API 호출 시 403 FORBIDDEN (토큰은 지워지지 않음)
    const userStore = createMemoryTokenStore()
    const userSession = createAuthSessionClient(mockApi, userStore)
    const devUser = await userSession.login('dev01', 'pw')
    expect(devUser.role).toBe('USER')

    await expect(userSession.getAdminMetrics(7)).rejects.toMatchObject({
      status: 403,
      code: 'FORBIDDEN',
      message: '관리자만 볼 수 있어요',
    })
    await expect(userSession.getAdminQuestions(20)).rejects.toMatchObject({
      status: 403,
      code: 'FORBIDDEN',
      message: '관리자만 볼 수 있어요',
    })
    expect(userStore.getRefreshToken()).not.toBeNull()
  })
})
