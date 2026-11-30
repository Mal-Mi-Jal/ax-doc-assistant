import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAuthSessionClient, resolveApiBaseUrl } from './client'
import { HttpApiClient } from './httpClient'
import { createMemoryTokenStore } from './tokenStore'
import { ApiError, NetworkError } from './types'

const BASE_URL = 'http://localhost:8080'

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

function getRequestHeaders(init?: RequestInit): Record<string, string> {
  if (!init?.headers) return {}
  if (init.headers instanceof Headers) {
    return Object.fromEntries(init.headers.entries())
  }
  if (Array.isArray(init.headers)) {
    return Object.fromEntries(init.headers)
  }
  return init.headers as Record<string, string>
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('HttpApiClient (mocked fetch)', () => {
  it('login 200은 토큰과 user를 반환하고, 401 INVALID_CREDENTIALS는 ApiError로 던진다', async () => {
    const loginPayload = {
      accessToken: 'acc-1',
      refreshToken: 'ref-1',
      tokenType: 'Bearer',
      expiresIn: 900,
      user: { employeeId: 'dev01', name: '정태호', dept: 'DEV', deptName: '개발팀', role: 'USER' },
    }
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(jsonResponse(loginPayload, 200))
      .mockResolvedValueOnce(
        jsonResponse(
          { error: { code: 'INVALID_CREDENTIALS', message: '아이디 또는 비밀번호가 틀렸어요.' } },
          401,
        ),
      )

    const client = new HttpApiClient(BASE_URL)
    const ok = await client.login({ employeeId: 'dev01', password: 'pw' })
    expect(ok).toEqual(loginPayload)
    expect(fetchSpy).toHaveBeenNthCalledWith(
      1,
      `${BASE_URL}/api/auth/login`,
      expect.objectContaining({ method: 'POST' }),
    )

    await expect(client.login({ employeeId: 'dev01', password: 'wrong' })).rejects.toMatchObject({
      name: 'ApiError',
      status: 401,
      code: 'INVALID_CREDENTIALS',
      message: '아이디 또는 비밀번호가 틀렸어요.',
    })
  })

  it('비인증 경로(/api/me, /api/ask, /api/docs)는 Authorization: Bearer를 보내고, /api/auth/*는 헤더에 의존하지 않는다', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        jsonResponse({
          accessToken: 'a1',
          refreshToken: 'r1',
          tokenType: 'Bearer',
          expiresIn: 900,
          user: { employeeId: 'dev01', name: '정태호', dept: 'DEV', deptName: '개발팀', role: 'USER' },
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse({
          accessToken: 'a2',
          refreshToken: 'r2',
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(
        jsonResponse({ employeeId: 'dev01', name: '정태호', dept: 'DEV', deptName: '개발팀' }),
      )
      .mockResolvedValueOnce(
        jsonResponse({
          status: 'ANSWERED',
          answer: '연차는 3영업일 전 [1].',
          citations: [{ n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제3조 (신청 시기)' }],
          meta: { latencyMs: 120, cached: false, model: 'local' },
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse({
          docId: 'pub-leave',
          title: '휴가 규정',
          updated: '2026-03-02',
          status: 'active',
          sections: [{ section: '제3조 (신청 시기)', content: '내용' }],
        }),
      )

    const client = new HttpApiClient(`${BASE_URL}/`)
    await client.login({ employeeId: 'dev01', password: 'pw' })
    await client.refresh({ refreshToken: 'r1' })
    await client.logout('r2', 'expired-access-token')
    await client.me('live-access')
    await client.ask({ question: '연차 신청' }, 'live-access')
    await client.getDocument('pub-leave', 'live-access')

    // /api/auth/* 호출 3건은 Authorization 헤더를 보내지 않음
    for (const callIdx of [0, 1, 2]) {
      const headers = getRequestHeaders(fetchSpy.mock.calls[callIdx][1])
      expect(headers.Authorization).toBeUndefined()
    }

    // 비인증 경로 호출 3건은 모두 Authorization: Bearer <access> 포함
    for (const callIdx of [3, 4, 5]) {
      const headers = getRequestHeaders(fetchSpy.mock.calls[callIdx][1])
      expect(headers.Authorization).toBe('Bearer live-access')
    }
  })

  it('ask에서 401 TOKEN_EXPIRED가 나면 client.ts가 refresh 1회 후 재시도하고, refresh가 401 INVALID_TOKEN이면 토큰을 비운다', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      // 1) ask -> 401 TOKEN_EXPIRED
      .mockResolvedValueOnce(
        jsonResponse(
          { error: { code: 'TOKEN_EXPIRED', message: '로그인이 만료됐어요. 다시 시도해 주세요.' } },
          401,
        ),
      )
      // 2) refresh -> 200 새 토큰
      .mockResolvedValueOnce(
        jsonResponse({
          accessToken: 'fresh-access',
          refreshToken: 'rotated-refresh',
          tokenType: 'Bearer',
          expiresIn: 900,
        }),
      )
      // 3) ask 재시도 -> 200
      .mockResolvedValueOnce(
        jsonResponse({
          status: 'ANSWERED',
          answer: '답변 [1]',
          citations: [{ n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제3조 (신청 시기)' }],
          meta: { latencyMs: 150, cached: false, model: 'local' },
        }),
      )

    const tokenStore = createMemoryTokenStore({
      accessToken: 'old-access',
      refreshToken: 'old-refresh',
    })
    const session = createAuthSessionClient(new HttpApiClient(BASE_URL), tokenStore)

    const { response, tokenRefreshed } = await session.askQuestion('연차 며칠 전?')
    expect(tokenRefreshed).toBe(true)
    expect(response.status).toBe('ANSWERED')
    expect(fetchSpy).toHaveBeenCalledTimes(3)
    expect(fetchSpy.mock.calls[1][0]).toBe(`${BASE_URL}/api/auth/refresh`)
    expect(getRequestHeaders(fetchSpy.mock.calls[2][1]).Authorization).toBe('Bearer fresh-access')
    expect(tokenStore.getAccessToken()).toBe('fresh-access')
    expect(tokenStore.getRefreshToken()).toBe('rotated-refresh')

    // 이어서 ask -> TOKEN_EXPIRED, refresh -> 401 INVALID_TOKEN 시 토큰 초기화 + 세션 만료 콜백 호출
    const invalidated = vi.fn()
    session.setSessionInvalidatedHandler(invalidated)
    fetchSpy
      .mockResolvedValueOnce(
        jsonResponse({ error: { code: 'TOKEN_EXPIRED', message: '만료' } }, 401),
      )
      .mockResolvedValueOnce(
        jsonResponse({ error: { code: 'INVALID_TOKEN', message: '유효하지 않은 토큰' } }, 401),
      )

    await expect(session.askQuestion('다시 질문')).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_TOKEN',
    })
    expect(tokenStore.getAccessToken()).toBeNull()
    expect(tokenStore.getRefreshToken()).toBeNull()
    expect(invalidated).toHaveBeenCalledTimes(1)
  })

  it('429 RATE_LIMITED 응답은 ApiError에 retryAfterSeconds를 담아 전달한다', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse(
        {
          error: {
            code: 'RATE_LIMITED',
            message: '요청이 너무 많아요.',
            retryAfterSeconds: 30,
          },
        },
        429,
      ),
    )

    const client = new HttpApiClient(BASE_URL)
    let caught: unknown
    try {
      await client.ask({ question: '연차' }, 'acc-1')
    } catch (err) {
      caught = err
    }

    expect(caught).toBeInstanceOf(ApiError)
    expect(caught).toMatchObject({
      status: 429,
      code: 'RATE_LIMITED',
      message: '요청이 너무 많아요.',
      retryAfterSeconds: 30,
    })
  })

  it('POST /api/auth/logout 204 빈 본문 응답에서 JSON 파싱 오류가 나지 않는다', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(new Response(null, { status: 204 }))

    const client = new HttpApiClient(BASE_URL)
    await expect(client.logout('ref-1', 'acc-1')).resolves.toBeUndefined()
    expect(fetchSpy).toHaveBeenCalledWith(
      `${BASE_URL}/api/auth/logout`,
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ refreshToken: 'ref-1' }),
      }),
    )
  })

  it('GET /api/docs/{id}는 docId를 URL 인코딩하고 404 NOT_FOUND를 반환한다', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse(
        { error: { code: 'NOT_FOUND', message: '문서를 찾을 수 없어요' } },
        404,
      ),
    )

    const client = new HttpApiClient(BASE_URL)
    await expect(client.getDocument('../hr/hr-salary-table?x=1', 'acc-1')).rejects.toMatchObject({
      status: 404,
      code: 'NOT_FOUND',
      message: '문서를 찾을 수 없어요',
    })

    expect(fetchSpy.mock.calls[0][0]).toBe(
      `${BASE_URL}/api/docs/${encodeURIComponent('../hr/hr-salary-table?x=1')}`,
    )
  })

  it('프록시 502 HTML, 비-JSON 200 응답, fetch 예외 모두 크래시 없이 명확한 오류로 변환한다', async () => {
    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        new Response('<html><body>502 Bad Gateway</body></html>', {
          status: 502,
          headers: { 'Content-Type': 'text/html' },
        }),
      )
      .mockResolvedValueOnce(
        new Response('<html><body>Unexpected Proxy Page</body></html>', {
          status: 200,
          headers: { 'Content-Type': 'text/html' },
        }),
      )
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))

    const client = new HttpApiClient(BASE_URL)

    // 502 HTML -> ApiError(502, INTERNAL)
    await expect(client.ask({ question: '연차' }, 'acc-1')).rejects.toMatchObject({
      name: 'ApiError',
      status: 502,
      code: 'INTERNAL',
      message: '잠시 후 다시 시도해 주세요.',
    })

    // 200이지만 JSON이 아닌 응답 -> SyntaxError 대신 ApiError(INTERNAL)
    await expect(client.me('acc-1')).rejects.toMatchObject({
      name: 'ApiError',
      code: 'INTERNAL',
      message: '잠시 후 다시 시도해 주세요.',
    })

    // fetch 자체가 실패 -> NetworkError
    await expect(client.me('acc-1')).rejects.toBeInstanceOf(NetworkError)
  })

  it('관리자 API(/api/admin/metrics, /api/admin/questions)는 쿼리와 Bearer 헤더를 보내고 403 FORBIDDEN을 매핑한다', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        jsonResponse({
          from: '2026-11-24',
          to: '2026-11-30',
          days: 7,
          total: 0,
          answered: 0,
          notFound: 0,
          blocked: 0,
          cached: 0,
          cacheHitRate: 0,
          llmCalls: 0,
          latencyMs: null,
          cachedLatencyMs: null,
          byDept: [],
          byDay: [],
        }),
      )
      .mockResolvedValueOnce(jsonResponse({ items: [] }))
      .mockResolvedValueOnce(
        jsonResponse({ error: { code: 'FORBIDDEN', message: 'forbidden' } }, 403),
      )

    const client = new HttpApiClient(BASE_URL)
    const metrics = await client.getAdminMetrics(7, 'admin-acc')
    expect(metrics.days).toBe(7)
    expect(fetchSpy.mock.calls[0][0]).toBe(`${BASE_URL}/api/admin/metrics?days=7`)
    expect(getRequestHeaders(fetchSpy.mock.calls[0][1]).Authorization).toBe('Bearer admin-acc')

    const questions = await client.getAdminQuestions(20, 'admin-acc')
    expect(questions.items).toEqual([])
    expect(fetchSpy.mock.calls[1][0]).toBe(`${BASE_URL}/api/admin/questions?limit=20`)

    await expect(client.getAdminMetrics(7, 'user-acc')).rejects.toMatchObject({
      status: 403,
      code: 'FORBIDDEN',
      message: '관리자만 볼 수 있어요',
    })
  })

  it('resolveApiBaseUrl: 미설정은 개발 기본값(http://localhost:8080), "/"는 동일 출처 상대 경로(/api/...)로 호출한다', async () => {
    expect(resolveApiBaseUrl(undefined)).toBe('http://localhost:8080')
    expect(resolveApiBaseUrl('   ')).toBe('http://localhost:8080')
    expect(resolveApiBaseUrl('http://localhost:8080/')).toBe('http://localhost:8080')
    expect(resolveApiBaseUrl('/')).toBe('')

    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        jsonResponse({
          employeeId: 'dev01',
          name: '정태호',
          dept: 'DEV',
          deptName: '개발팀',
          role: 'USER',
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse({
          status: 'ANSWERED',
          answer: '연차는 3영업일 전 [1].',
          citations: [{ n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제3조 (신청 시기)' }],
          meta: { latencyMs: 50, cached: false, model: 'local' },
        }),
      )

    const sameOriginClient = new HttpApiClient(resolveApiBaseUrl('/'))
    await sameOriginClient.me('acc-1')
    await sameOriginClient.ask({ question: '연차' }, 'acc-1')

    expect(fetchSpy.mock.calls[0][0]).toBe('/api/me')
    expect(fetchSpy.mock.calls[1][0]).toBe('/api/ask')
  })
})
