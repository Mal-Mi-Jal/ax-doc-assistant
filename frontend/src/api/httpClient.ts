import {
  ApiError,
  NetworkError,
  type AdminMetricsResponse,
  type AdminQuestionsResponse,
  type ApiClient,
  type ApiErrorCode,
  type ApiErrorResponse,
  type AskRequest,
  type AskResponse,
  type DocumentResponse,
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
  'FORBIDDEN',
  'NOT_FOUND',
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

  private async sendRequest(
    path: string,
    options: {
      method: 'GET' | 'POST'
      body?: unknown
      accessToken?: string | null
    },
  ): Promise<Response> {
    const headers: Record<string, string> = {
      Accept: 'application/json',
    }
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json'
    }
    if (options.accessToken) {
      headers.Authorization = `Bearer ${options.accessToken}`
    }

    try {
      return await fetch(`${this.baseUrl}${path}`, {
        method: options.method,
        headers,
        body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      })
    } catch {
      throw new NetworkError('서버에 연결할 수 없어요.')
    }
  }

  private async throwResponseError(response: Response): Promise<never> {
    let payload: unknown = null
    try {
      payload = await response.json()
    } catch {
      payload = null
    }

    const errorObj = (payload as ApiErrorResponse | null)?.error
    const code: ApiErrorCode = isApiErrorCode(errorObj?.code)
      ? errorObj.code
      : response.status === 400
        ? 'BAD_REQUEST'
        : response.status === 401
          ? 'INVALID_TOKEN'
          : response.status === 403
            ? 'FORBIDDEN'
            : response.status === 404
              ? 'NOT_FOUND'
              : response.status === 429
                ? 'RATE_LIMITED'
                : 'INTERNAL'
    const message =
      code === 'FORBIDDEN'
        ? '관리자만 볼 수 있어요'
        : typeof errorObj?.message === 'string' && errorObj.message.length > 0
          ? errorObj.message
          : code === 'NOT_FOUND'
            ? '문서를 찾을 수 없어요'
            : '잠시 후 다시 시도해 주세요.'
    const retryAfterSeconds =
      typeof errorObj?.retryAfterSeconds === 'number' ? errorObj.retryAfterSeconds : undefined

    throw new ApiError(response.status, code, message, retryAfterSeconds)
  }

  private async requestJson<T>(
    path: string,
    options: {
      method: 'GET' | 'POST'
      body?: unknown
      accessToken?: string | null
    },
  ): Promise<T> {
    const response = await this.sendRequest(path, options)
    if (!response.ok) {
      await this.throwResponseError(response)
    }
    try {
      return (await response.json()) as T
    } catch {
      throw new ApiError(response.status, 'INTERNAL', '잠시 후 다시 시도해 주세요.')
    }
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

  async logout(refreshToken: string, _accessToken: string | null): Promise<void> {
    // api.md 2-1 (v1.2): 로그아웃은 Authorization 헤더 없이 본문의 refreshToken만으로 처리
    const response = await this.sendRequest('/api/auth/logout', {
      method: 'POST',
      body: { refreshToken },
    })
    if (!response.ok && response.status !== 204) {
      await this.throwResponseError(response)
    }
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

  getDocument(docId: string, accessToken: string): Promise<DocumentResponse> {
    return this.requestJson<DocumentResponse>(`/api/docs/${encodeURIComponent(docId)}`, {
      method: 'GET',
      accessToken,
    })
  }

  getAdminMetrics(days: number, accessToken: string): Promise<AdminMetricsResponse> {
    return this.requestJson<AdminMetricsResponse>(
      `/api/admin/metrics?days=${encodeURIComponent(String(days))}`,
      {
        method: 'GET',
        accessToken,
      },
    )
  }

  getAdminQuestions(limit: number, accessToken: string): Promise<AdminQuestionsResponse> {
    return this.requestJson<AdminQuestionsResponse>(
      `/api/admin/questions?limit=${encodeURIComponent(String(limit))}`,
      {
        method: 'GET',
        accessToken,
      },
    )
  }
}
