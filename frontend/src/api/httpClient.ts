import {
  ApiError,
  type ApiClient,
  type ApiErrorCode,
  type ApiErrorResponse,
  type AskRequest,
  type AskResponse,
  type LoginRequest,
  type LoginResponse,
  type RefreshRequest,
  type RefreshResponse,
  type User,
} from './types'

const VALID_ERROR_CODES: ReadonlySet<string> = new Set<ApiErrorCode>([
  'BAD_REQUEST',
  'INVALID_CREDENTIALS',
  'TOKEN_EXPIRED',
  'INVALID_TOKEN',
  'RATE_LIMITED',
  'INTERNAL',
])

function isApiErrorCode(value: unknown): value is ApiErrorCode {
  return typeof value === 'string' && VALID_ERROR_CODES.has(value)
}

export class HttpApiClient implements ApiClient {
  private readonly baseUrl: string

  constructor(baseUrl: string) {
    this.baseUrl = baseUrl.replace(/\/+$/, '')
  }

  private async requestJson<T>(
    path: string,
    options: {
      method: 'GET' | 'POST'
      body?: unknown
      accessToken?: string
    },
  ): Promise<T> {
    const headers: Record<string, string> = {
      Accept: 'application/json',
    }
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json'
    }
    if (options.accessToken) {
      headers.Authorization = `Bearer ${options.accessToken}`
    }

    let response: Response
    try {
      response = await fetch(`${this.baseUrl}${path}`, {
        method: options.method,
        headers,
        body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      })
    } catch {
      throw new ApiError(500, 'INTERNAL', '서버에 연결하지 못했어요. 잠시 후 다시 시도해 주세요.')
    }

    let payload: unknown = null
    try {
      payload = await response.json()
    } catch {
      payload = null
    }

    if (!response.ok) {
      const errorObj = (payload as ApiErrorResponse | null)?.error
      const code: ApiErrorCode = isApiErrorCode(errorObj?.code)
        ? errorObj.code
        : response.status === 400
          ? 'BAD_REQUEST'
          : response.status === 401
            ? 'INVALID_TOKEN'
            : response.status === 429
              ? 'RATE_LIMITED'
              : 'INTERNAL'
      const message =
        typeof errorObj?.message === 'string' && errorObj.message.length > 0
          ? errorObj.message
          : '잠시 후 다시 시도해 주세요.'
      const retryAfterSeconds =
        typeof errorObj?.retryAfterSeconds === 'number' ? errorObj.retryAfterSeconds : undefined

      throw new ApiError(response.status, code, message, retryAfterSeconds)
    }

    return payload as T
  }

  login(request: LoginRequest): Promise<LoginResponse> {
    return this.requestJson<LoginResponse>('/api/auth/login', {
      method: 'POST',
      body: request,
    })
  }

  refresh(request: RefreshRequest): Promise<RefreshResponse> {
    return this.requestJson<RefreshResponse>('/api/auth/refresh', {
      method: 'POST',
      body: request,
    })
  }

  me(accessToken: string): Promise<User> {
    return this.requestJson<User>('/api/me', {
      method: 'GET',
      accessToken,
    })
  }

  ask(request: AskRequest, accessToken: string): Promise<AskResponse> {
    return this.requestJson<AskResponse>('/api/ask', {
      method: 'POST',
      body: request,
      accessToken,
    })
  }
}
