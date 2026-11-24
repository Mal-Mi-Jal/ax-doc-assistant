import { HttpApiClient } from './httpClient'
import { MockApiClient } from './mockClient'
import {
  clearTokens,
  getAccessToken,
  getRefreshToken,
  setTokens,
} from './tokenStore'
import {
  ApiError,
  type ApiClient,
  type AskResponse,
  type User,
} from './types'

export const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL?.trim() || 'http://localhost:8080'

// docs/api.md 0장: VITE_USE_MOCK=true가 기본값, 'false'일 때만 실제 서버 호출
export const IS_MOCK_MODE = import.meta.env.VITE_USE_MOCK !== 'false'

const apiClient: ApiClient = IS_MOCK_MODE
  ? new MockApiClient()
  : new HttpApiClient(API_BASE_URL)

type SessionInvalidatedHandler = () => void
let onSessionInvalidated: SessionInvalidatedHandler | null = null

export function setSessionInvalidatedHandler(
  handler: SessionInvalidatedHandler | null,
): void {
  onSessionInvalidated = handler
}

let inFlightRefresh: Promise<string> | null = null

async function refreshAccessTokenOnce(): Promise<string> {
  if (inFlightRefresh) {
    return inFlightRefresh
  }

  const currentRefreshToken = getRefreshToken()
  if (!currentRefreshToken) {
    clearTokens()
    onSessionInvalidated?.()
    throw new ApiError(401, 'INVALID_TOKEN', '로그인이 필요해요. 다시 로그인해 주세요.')
  }

  inFlightRefresh = (async () => {
    try {
      const refreshed = await apiClient.refresh({ refreshToken: currentRefreshToken })
      // refresh 토큰 회전: 응답으로 받은 새 refresh 토큰을 저장
      setTokens(refreshed.accessToken, refreshed.refreshToken)
      return refreshed.accessToken
    } catch (error) {
      clearTokens()
      onSessionInvalidated?.()
      throw error
    } finally {
      inFlightRefresh = null
    }
  })()

  return inFlightRefresh
}

async function withAuthRetry<T>(
  action: (accessToken: string) => Promise<T>,
): Promise<{ data: T; tokenRefreshed: boolean }> {
  let token = getAccessToken()
  let tokenRefreshed = false

  if (!token) {
    token = await refreshAccessTokenOnce()
    tokenRefreshed = true
  }

  try {
    const data = await action(token)
    return { data, tokenRefreshed }
  } catch (error) {
    if (error instanceof ApiError && error.code === 'TOKEN_EXPIRED') {
      const nextToken = await refreshAccessTokenOnce()
      try {
        const data = await action(nextToken)
        return { data, tokenRefreshed: true }
      } catch (retryError) {
        if (retryError instanceof ApiError && retryError.code === 'INVALID_TOKEN') {
          clearTokens()
          onSessionInvalidated?.()
        }
        throw retryError
      }
    }

    if (error instanceof ApiError && error.code === 'INVALID_TOKEN') {
      clearTokens()
      onSessionInvalidated?.()
    }
    throw error
  }
}

export async function login(employeeId: string, password: string): Promise<User> {
  const result = await apiClient.login({ employeeId, password })
  setTokens(result.accessToken, result.refreshToken)
  // 로그인 후 GET /api/me로 헤더에 표시할 사용자 정보를 확인
  const { data: me } = await withAuthRetry((token) => apiClient.me(token))
  return me
}

export async function restoreSession(): Promise<User | null> {
  if (!getAccessToken() && !getRefreshToken()) {
    return null
  }
  try {
    const { data: me } = await withAuthRetry((token) => apiClient.me(token))
    return me
  } catch {
    clearTokens()
    return null
  }
}

export async function askQuestion(
  question: string,
): Promise<{ response: AskResponse; tokenRefreshed: boolean }> {
  const { data, tokenRefreshed } = await withAuthRetry((token) =>
    apiClient.ask({ question }, token),
  )
  return { response: data, tokenRefreshed }
}

export function logout(): void {
  clearTokens()
}
