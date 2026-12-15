import { useEffect, useRef, useState, type FormEvent } from 'react'
import { IS_MOCK_MODE, login } from '../api/client'
import { DEMO_USERS } from '../api/mockClient'
import { ApiError, NetworkError, type User } from '../api/types'
import {
  formatLoginRateLimitMessage,
  normalizeRetryAfterSeconds,
  tickCountdown,
} from '../utils/chatFormat'

interface LoginPageProps {
  onLoginSuccess: (user: User) => void
  noticeMessage?: string | null
}

const DEMO_ACCOUNT_LIST = Object.values(DEMO_USERS)

export function LoginPage({ onLoginSuccess, noticeMessage }: LoginPageProps) {
  const [employeeId, setEmployeeId] = useState('')
  const [password, setPassword] = useState('')
  const [errorMessage, setErrorMessage] = useState<string | null>(null)
  const [rateLimitSeconds, setRateLimitSeconds] = useState(0)
  const [submitting, setSubmitting] = useState(false)
  const passwordInputRef = useRef<HTMLInputElement | null>(null)

  useEffect(() => {
    if (rateLimitSeconds <= 0) return
    const timer = window.setInterval(() => {
      setRateLimitSeconds((prev) => tickCountdown(prev))
    }, 1000)
    return () => window.clearInterval(timer)
  }, [rateLimitSeconds])

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting || rateLimitSeconds > 0) return

    setErrorMessage(null)
    setSubmitting(true)

    try {
      const user = await login(employeeId, password)
      onLoginSuccess(user)
    } catch (error) {
      if (error instanceof NetworkError) {
        setErrorMessage(error.message)
      } else if (error instanceof ApiError) {
        if (error.code === 'RATE_LIMITED' || error.status === 429) {
          setRateLimitSeconds(normalizeRetryAfterSeconds(error.retryAfterSeconds))
          setErrorMessage(null)
        } else if (error.code === 'INTERNAL') {
          setErrorMessage('잠시 후 다시 시도해 주세요.')
        } else {
          setErrorMessage(error.message)
        }
      } else {
        setErrorMessage('잠시 후 다시 시도해 주세요.')
      }
    } finally {
      setSubmitting(false)
    }
  }

  function handleSelectDemo(demoId: string) {
    setEmployeeId(demoId)
    setErrorMessage(null)
    passwordInputRef.current?.focus()
  }

  const loginDisabled = submitting || rateLimitSeconds > 0

  return (
    <div className="login-shell">
      <main className="login-card" aria-labelledby="login-title">
        <div className="login-brand">
          <span className="brand-mark" aria-hidden="true">
            M
          </span>
          <div>
            <p className="brand-kicker">모아상회</p>
            <h1 id="login-title" className="login-title">
              사내 문서 AI 어시스턴트
            </h1>
          </div>
        </div>

        <p className="login-subtitle">
          내 부서가 열람할 수 있는 규정과 매뉴얼에서만 답을 찾고, 근거 조항을 함께 보여 드려요.
          문서에 없는 내용은 모른다고 답해요.
        </p>

        {noticeMessage && (
          <div className="alert-banner alert-warning" role="status">
            {noticeMessage}
          </div>
        )}

        <form className="login-form" onSubmit={handleSubmit} noValidate>
          <div className="field-group">
            <label htmlFor="employeeId" className="field-label">
              사번
            </label>
            <input
              id="employeeId"
              name="employeeId"
              type="text"
              autoComplete="username"
              placeholder="예: dev01"
              value={employeeId}
              onChange={(event) => setEmployeeId(event.target.value)}
              disabled={submitting}
              className="text-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="password" className="field-label">
              비밀번호
            </label>
            <input
              ref={passwordInputRef}
              id="password"
              name="password"
              type="password"
              autoComplete="current-password"
              placeholder="비밀번호 입력"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              disabled={submitting}
              className="text-input"
            />
          </div>

          {rateLimitSeconds > 0 && (
            <p className="field-error" role="alert" aria-live="polite">
              {formatLoginRateLimitMessage(rateLimitSeconds)}
            </p>
          )}

          {rateLimitSeconds === 0 && errorMessage && (
            <p className="field-error" role="alert">
              {errorMessage}
            </p>
          )}

          <button
            type="submit"
            className="primary-button"
            aria-label="로그인"
            disabled={loginDisabled}
          >
            {submitting ? '로그인 확인 중…' : '로그인'}
          </button>
        </form>

        <section className="demo-panel" aria-labelledby="demo-panel-title">
          <div className="demo-panel-header">
            <span id="demo-panel-title" className="demo-panel-title">
              부서마다 볼 수 있는 문서가 달라요
            </span>
            <span className={`mode-badge ${IS_MOCK_MODE ? 'mode-mock' : 'mode-live'}`}>
              {IS_MOCK_MODE ? 'Mock API' : '실제 서버'}
            </span>
          </div>
          <table className="demo-table">
            <caption className="sr">데모 사번 목록. 사번을 누르면 입력칸에 채워집니다.</caption>
            <thead>
              <tr>
                <th scope="col">데모 사번</th>
                <th scope="col">이름</th>
                <th scope="col">부서</th>
              </tr>
            </thead>
            <tbody>
              {DEMO_ACCOUNT_LIST.map((account) => (
                <tr key={account.employeeId}>
                  <td>
                    <button
                      type="button"
                      className={`demo-chip ${employeeId === account.employeeId ? 'demo-chip-active' : ''}`}
                      aria-label={`데모 사번 ${account.employeeId} (${account.deptName}) 선택`}
                      onClick={() => handleSelectDemo(account.employeeId)}
                      disabled={submitting}
                    >
                      {account.employeeId}
                    </button>
                  </td>
                  <td>
                    <span>{account.name}</span>
                  </td>
                  <td>
                    <span>
                      {account.deptName}
                      {account.role === 'ADMIN' && (
                        <span className="role-admin-badge">관리자</span>
                      )}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="demo-hint">
            {IS_MOCK_MODE
              ? 'Mock 모드: 사번을 고른 뒤 아무 비밀번호나 입력해 주세요.'
              : '실제 서버 모드: 로컬 환경에서 설정한 데모 비밀번호를 입력해 주세요.'}
          </p>
        </section>
      </main>
    </div>
  )
}
