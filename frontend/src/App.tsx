import { useCallback, useEffect, useState } from 'react'
import {
  logout,
  restoreSession,
  setSessionInvalidatedHandler,
} from './api/client'
import type { User } from './api/types'
import { ChatPage } from './components/ChatPage'
import { LoginPage } from './components/LoginPage'
import './App.css'

export default function App() {
  const [user, setUser] = useState<User | null>(null)
  const [checkingSession, setCheckingSession] = useState(true)
  const [restoreError, setRestoreError] = useState<string | null>(null)
  const [sessionNotice, setSessionNotice] = useState<string | null>(null)

  const runRestoreSession = useCallback(async () => {
    setCheckingSession(true)
    setRestoreError(null)
    const result = await restoreSession()
    if (result.status === 'authenticated') {
      setUser(result.user)
      setRestoreError(null)
    } else if (result.status === 'network_error') {
      setUser(null)
      setRestoreError(result.message)
    } else {
      setUser(null)
      setRestoreError(null)
    }
    setCheckingSession(false)
  }, [])

  useEffect(() => {
    setSessionInvalidatedHandler(() => {
      setUser(null)
      setRestoreError(null)
      setSessionNotice('인증이 만료되어 로그아웃되었습니다. 다시 로그인해 주세요.')
    })

    let cancelled = false
    void (async () => {
      const result = await restoreSession()
      if (cancelled) return
      if (result.status === 'authenticated') {
        setUser(result.user)
        setRestoreError(null)
      } else if (result.status === 'network_error') {
        setUser(null)
        setRestoreError(result.message)
      } else {
        setUser(null)
        setRestoreError(null)
      }
      setCheckingSession(false)
    })()

    return () => {
      cancelled = true
      setSessionInvalidatedHandler(null)
    }
  }, [])

  function handleLoginSuccess(loggedInUser: User) {
    setSessionNotice(null)
    setRestoreError(null)
    setUser(loggedInUser)
  }

  async function handleLogout() {
    await logout()
    setSessionNotice(null)
    setRestoreError(null)
    setUser(null)
  }

  if (checkingSession) {
    return (
      <div className="loading-screen" role="status">
        로그인 상태를 확인하는 중…
      </div>
    )
  }

  if (restoreError) {
    return (
      <div className="login-shell">
        <main className="restore-error-card" role="alert">
          <span className="brand-mark" aria-hidden="true">
            M
          </span>
          <h1 className="restore-error-title">{restoreError}</h1>
          <p className="restore-error-desc">
            잠시 후 서버 연결이 복구되면 다시 시도해 주세요. 로그인 정보는 유지됩니다.
          </p>
          <button
            type="button"
            className="primary-button"
            aria-label="서버 연결 다시 시도"
            onClick={() => void runRestoreSession()}
          >
            다시 시도
          </button>
        </main>
      </div>
    )
  }

  if (!user) {
    return (
      <LoginPage onLoginSuccess={handleLoginSuccess} noticeMessage={sessionNotice} />
    )
  }

  return <ChatPage user={user} onLogout={handleLogout} />
}
