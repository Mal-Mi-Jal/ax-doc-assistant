import { HttpApiClient } from './httpClient'
import { MockApiClient } from './mockClient'
import { defaultTokenStore, type TokenStore } from './tokenStore'
import {
  ApiError,
  type AdminMetricsResponse,
  type AdminQuestionsResponse,
  type ApiClient,
  type AskResponse,
  type DocumentResponse,
  type User,
} from './types'

export const DEFAULT_DEV_API_BASE_URL = 'http://localhost:8080'

/**
 * VITE_API_BASE_URL 해석 규칙:
 * - 미설정/빈 문자열: 개발 서버 기본값 'http://localhost:8080' (npm run dev 유지)
 * - '/' : 동일 출처 상대 경로 '' -> fetch('/api/...') (Docker Nginx 프록시용)
 * - 그 외 URL: 끝 슬래시 제거 후 사용
 */
export function resolveApiBaseUrl(raw: string | undefined): string {
  const trimmed = raw?.trim()
  if (!trimmed) {
    return DEFAULT_DEV_API_BASE_URL
  }
  if (trimmed === '/') {
    return ''
  }
  return trimmed.replace(/\/+$/, '')
}

export const API_BASE_URL = resolveApiBaseUrl(import.meta.env.VITE_API_BASE_URL)

// docs/api.md 0장: VITE_USE_MOCK=true가 기본값, 'false'일 때만 실제 서버 호출
export const IS_MOCK_MODE = import.meta.env.VITE_USE_MOCK !== 'false'

type SessionInvalidatedHandler = () => void

export type RestoreSessionResult =
  | { status: 'authenticated'; user: User }
  | { status: 'unauthenticated' }
  | { status: 'network_error'; message: string }

export interface AuthSessionClient {
  setSessionInvalidatedHandler(handler: SessionInvalidatedHandler | null): void
  login(employeeId: string, password: string): Promise<User>
  restoreSession(): Promise<RestoreSessionResult>
  askQuestion(question: string): Promise<{ response: AskResponse; tokenRefreshed: boolean }>
  getDocument(docId: string): Promise<DocumentResponse>
  getAdminMetrics(days?: number): Promise<AdminMetricsResponse>
  getAdminQuestions(limit?: number): Promise<AdminQuestionsResponse>
  logout(): Promise<void>
}

export function createAuthSessionClient(
  apiClient: ApiClient,
  tokenStore: TokenStore = defaultTokenStore,
): AuthSessionClient {
  let onSessionInvalidated: SessionInvalidatedHandler | null = null
  let inFlightRefresh: Promise<string> | null = null

  async function refreshAccessTokenOnce(notifyOnUnauthorized = true): Promise<string> {
    if (inFlightRefresh) {
      return inFlightRefresh
    }

    const currentRefreshToken = tokenStore.getRefreshToken()
    if (!currentRefreshToken) {
      tokenStore.clearTokens()
      if (notifyOnUnauthorized) {
        onSessionInvalidated?.()
      }
      throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
    }

    inFlightRefresh = (async () => {
      try {
        const refreshed = await apiClient.refresh({ refreshToken: currentRefreshToken })
        // refresh 토큰 회전: 응답으로 받은 새 refresh 토큰을 저장
        tokenStore.setTokens(refreshed.accessToken, refreshed.refreshToken)
        return refreshed.accessToken
      } catch (error) {
        // api.md 3-1: 401일 때만 토큰 삭제 (네트워크 오류면 토큰 유지)
        if (error instanceof ApiError && error.status === 401) {
          tokenStore.clearTokens()
          if (notifyOnUnauthorized) {
            onSessionInvalidated?.()
          }
        }
        throw error
      } finally {
        inFlightRefresh = null
      }
    })()

    return inFlightRefresh
  }

  async function withAuthRetry<T>(
    action: (accessToken: string) => Promise<T>,
    options: { notifyOnUnauthorized?: boolean } = {},
  ): Promise<{ data: T; tokenRefreshed: boolean }> {
    const notifyOnUnauthorized = options.notifyOnUnauthorized ?? true
    let token = tokenStore.getAccessToken()
    let tokenRefreshed = false

    if (!token) {
      token = await refreshAccessTokenOnce(notifyOnUnauthorized)
      tokenRefreshed = true
    }

    try {
      const data = await action(token)
      return { data, tokenRefreshed }
    } catch (error) {
      if (error instanceof ApiError && error.code === 'TOKEN_EXPIRED') {
        const nextToken = await refreshAccessTokenOnce(notifyOnUnauthorized)
        try {
          const data = await action(nextToken)
          return { data, tokenRefreshed: true }
        } catch (retryError) {
          if (retryError instanceof ApiError && retryError.status === 401) {
            tokenStore.clearTokens()
            if (notifyOnUnauthorized) {
              onSessionInvalidated?.()
            }
          }
          throw retryError
        }
      }

      if (error instanceof ApiError && error.status === 401) {
        tokenStore.clearTokens()
        if (notifyOnUnauthorized) {
          onSessionInvalidated?.()
        }
      }
      throw error
    }
  }

  return {
    setSessionInvalidatedHandler(handler) {
      onSessionInvalidated = handler
    },

    async login(employeeId, password) {
      const result = await apiClient.login({ employeeId, password })
      tokenStore.setTokens(result.accessToken, result.refreshToken)
      // api.md 3장: 로그인 응답에 user가 포함되어 있으므로 GET /api/me를 다시 부르지 않음
      return result.user
    },

    async restoreSession() {
      if (!tokenStore.getAccessToken() && !tokenStore.getRefreshToken()) {
        return { status: 'unauthenticated' }
      }

      try {
        const { data: user } = await withAuthRetry((token) => apiClient.me(token), {
          notifyOnUnauthorized: false,
        })
        return { status: 'authenticated', user }
      } catch (error) {
        // api.md 3-1: 401일 때만 토큰을 지우고 로그인 화면으로
        if (error instanceof ApiError && error.status === 401) {
          tokenStore.clearTokens()
          return { status: 'unauthenticated' }
        }
        // 네트워크 오류(서버 꺼짐 등)면 토큰을 지우지 않고 재시도 화면을 표시
        return { status: 'network_error', message: '서버에 연결할 수 없어요.' }
      }
    },

    async askQuestion(question) {
      const { data, tokenRefreshed } = await withAuthRetry((token) =>
        apiClient.ask({ question }, token),
      )
      return { response: data, tokenRefreshed }
    },

    async getDocument(docId) {
      const { data } = await withAuthRetry((token) => apiClient.getDocument(docId, token))
      return data
    },

    async getAdminMetrics(days = 7) {
      const { data } = await withAuthRetry((token) => apiClient.getAdminMetrics(days, token))
      return data
    },

    async getAdminQuestions(limit = 20) {
      const { data } = await withAuthRetry((token) => apiClient.getAdminQuestions(limit, token))
      return data
    },

    async logout() {
      const refreshToken = tokenStore.getRefreshToken()
      const accessToken = tokenStore.getAccessToken()

      try {
        if (refreshToken) {
          await apiClient.logout(refreshToken, accessToken)
        }
      } catch {
        // api.md 2-1: 로그아웃 API 실패와 관계없이 로컬 토큰을 지우고 로그인 화면으로 이동
      } finally {
        tokenStore.clearTokens()
      }
    },
  }
}

const defaultApiClient: ApiClient = IS_MOCK_MODE
  ? new MockApiClient()
  : new HttpApiClient(API_BASE_URL)

const defaultSessionClient = createAuthSessionClient(defaultApiClient, defaultTokenStore)

export function setSessionInvalidatedHandler(
  handler: SessionInvalidatedHandler | null,
): void {
  defaultSessionClient.setSessionInvalidatedHandler(handler)
}

export function login(employeeId: string, password: string): Promise<User> {
  return defaultSessionClient.login(employeeId, password)
}

export function restoreSession(): Promise<RestoreSessionResult> {
  return defaultSessionClient.restoreSession()
}

export function askQuestion(
  question: string,
): Promise<{ response: AskResponse; tokenRefreshed: boolean }> {
  return defaultSessionClient.askQuestion(question)
}

export function getDocument(docId: string): Promise<DocumentResponse> {
  return defaultSessionClient.getDocument(docId)
}

export function getAdminMetrics(days = 7): Promise<AdminMetricsResponse> {
  return defaultSessionClient.getAdminMetrics(days)
}

export function getAdminQuestions(limit = 20): Promise<AdminQuestionsResponse> {
  return defaultSessionClient.getAdminQuestions(limit)
}

export function logout(): Promise<void> {
  return defaultSessionClient.logout()
}
