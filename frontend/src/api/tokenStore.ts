const REFRESH_TOKEN_KEY = 'moa_doc_refresh_token'

// access 토큰은 메모리에만 보관 (새로고침 시 사라지고 sessionStorage의 refresh 토큰으로 재발급)
let accessTokenInMemory: string | null = null

export function getAccessToken(): string | null {
  return accessTokenInMemory
}

export function setAccessToken(token: string | null): void {
  accessTokenInMemory = token
}

export function getRefreshToken(): string | null {
  try {
    return window.sessionStorage.getItem(REFRESH_TOKEN_KEY)
  } catch {
    return null
  }
}

export function setRefreshToken(token: string | null): void {
  try {
    if (token === null) {
      window.sessionStorage.removeItem(REFRESH_TOKEN_KEY)
    } else {
      window.sessionStorage.setItem(REFRESH_TOKEN_KEY, token)
    }
  } catch {
    // sessionStorage 접근 불가 환경 무시
  }
}

export function setTokens(accessToken: string, refreshToken: string): void {
  setAccessToken(accessToken)
  setRefreshToken(refreshToken)
}

export function clearTokens(): void {
  setAccessToken(null)
  setRefreshToken(null)
}
