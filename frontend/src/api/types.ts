export type Dept = 'HR' | 'DEV' | 'SALES' | 'FIN'

export type ApiErrorCode =
  | 'BAD_REQUEST'
  | 'INVALID_CREDENTIALS'
  | 'TOKEN_EXPIRED'
  | 'INVALID_TOKEN'
  | 'NOT_FOUND'
  | 'RATE_LIMITED'
  | 'INTERNAL'

export class NetworkError extends Error {
  constructor(message = '서버에 연결할 수 없어요.') {
    super(message)
    this.name = 'NetworkError'
  }
}

export interface ApiErrorBody {
  code: ApiErrorCode
  message: string
  retryAfterSeconds?: number
}

export interface ApiErrorResponse {
  error: ApiErrorBody
}

export class ApiError extends Error {
  readonly status: number
  readonly code: ApiErrorCode
  readonly retryAfterSeconds?: number

  constructor(
    status: number,
    code: ApiErrorCode,
    message: string,
    retryAfterSeconds?: number,
  ) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.retryAfterSeconds = retryAfterSeconds
  }
}

export interface User {
  employeeId: string
  name: string
  dept: Dept
  deptName: string
}

export interface LoginRequest {
  employeeId: string
  password: string
}

export interface LoginResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
  user: User
}

export interface RefreshRequest {
  refreshToken: string
}

export interface RefreshResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
}

export type AskStatus = 'ANSWERED' | 'NOT_FOUND' | 'BLOCKED'

export interface AskRequest {
  question: string
}

export interface Citation {
  n: number
  docId: string
  title: string
  section: string
}

export interface AskMeta {
  latencyMs: number
  cached: boolean
  model: 'local' | 'haiku' | null
}

export interface AskResponse {
  status: AskStatus
  answer: string
  citations: Citation[]
  meta: AskMeta
}

export type DocumentStatus = 'active' | 'retired'

export interface DocumentSection {
  section: string
  content: string
}

export interface DocumentResponse {
  docId: string
  title: string
  updated: string
  status: DocumentStatus
  sections: DocumentSection[]
}

export interface ApiClient {
  login(request: LoginRequest): Promise<LoginResponse>
  refresh(request: RefreshRequest): Promise<RefreshResponse>
  logout(refreshToken: string, accessToken: string | null): Promise<void>
  me(accessToken: string): Promise<User>
  ask(request: AskRequest, accessToken: string): Promise<AskResponse>
  getDocument(docId: string, accessToken: string): Promise<DocumentResponse>
}
