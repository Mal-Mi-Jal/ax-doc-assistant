export interface TokenStore {
  getAccessToken(): string | null
  setAccessToken(token: string | null): void
  getRefreshToken(): string | null
  setRefreshToken(token: string | null): void
  setTokens(accessToken: string, refreshToken: string): void
  clearTokens(): void
}

const REFRESH_TOKEN_KEY = 'moa_doc_refresh_token'

export function createBrowserTokenStore(): TokenStore {
  // access 토큰은 메모리에만 보관 (새로고침 시 사라지고 sessionStorage의 refresh 토큰으로 재발급)
  let accessTokenInMemory: string | null = null

  const getRefreshToken = (): string | null => {
    try {
      return typeof window !== 'undefined'
        ? window.sessionStorage.getItem(REFRESH_TOKEN_KEY)
        : null
    } catch {
      return null
    }
  }

  const setRefreshToken = (token: string | null): void => {
    try {
      if (typeof window === 'undefined') return
      if (token === null) {
        window.sessionStorage.removeItem(REFRESH_TOKEN_KEY)
      } else {
        window.sessionStorage.setItem(REFRESH_TOKEN_KEY, token)
      }
    } catch {
      // sessionStorage 접근 불가 환경 무시
    }
  }

  return {
    getAccessToken: () => accessTokenInMemory,
    setAccessToken: (token) => {
      accessTokenInMemory = token
    },
    getRefreshToken,
    setRefreshToken,
    setTokens: (accessToken, refreshToken) => {
      accessTokenInMemory = accessToken
      setRefreshToken(refreshToken)
    },
    clearTokens: () => {
      accessTokenInMemory = null
      setRefreshToken(null)
    },
  }
}

export function createMemoryTokenStore(initial?: {
  accessToken?: string | null
  refreshToken?: string | null
}): TokenStore {
  let accessToken: string | null = initial?.accessToken ?? null
  let refreshToken: string | null = initial?.refreshToken ?? null

  return {
    getAccessToken: () => accessToken,
    setAccessToken: (token) => {
      accessToken = token
    },
    getRefreshToken: () => refreshToken,
    setRefreshToken: (token) => {
      refreshToken = token
    },
    setTokens: (access, refresh) => {
      accessToken = access
      refreshToken = refresh
    },
    clearTokens: () => {
      accessToken = null
      refreshToken = null
    },
  }
}

export const defaultTokenStore: TokenStore = createBrowserTokenStore()

export function getAccessToken(): string | null {
  return defaultTokenStore.getAccessToken()
}

export function setAccessToken(token: string | null): void {
  defaultTokenStore.setAccessToken(token)
}

export function getRefreshToken(): string | null {
  return defaultTokenStore.getRefreshToken()
}

export function setRefreshToken(token: string | null): void {
  defaultTokenStore.setRefreshToken(token)
}

export function setTokens(accessToken: string, refreshToken: string): void {
  defaultTokenStore.setTokens(accessToken, refreshToken)
}

export function clearTokens(): void {
  defaultTokenStore.clearTokens()
}
