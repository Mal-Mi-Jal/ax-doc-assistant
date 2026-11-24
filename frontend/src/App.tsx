import { useEffect, useState } from 'react'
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
  const [sessionNotice, setSessionNotice] = useState<string | null>(null)

  useEffect(() => {
    setSessionInvalidatedHandler(() => {
      setUser(null)
      setSessionNotice('인증이 만료되어 로그아웃되었습니다. 다시 로그인해 주세요.')
    })

    let cancelled = false
    void (async () => {
      const restored = await restoreSession()
      if (!cancelled) {
        setUser(restored)
        setCheckingSession(false)
      }
    })()

    return () => {
      cancelled = true
      setSessionInvalidatedHandler(null)
    }
  }, [])

  function handleLoginSuccess(loggedInUser: User) {
    setSessionNotice(null)
    setUser(loggedInUser)
  }

  function handleLogout() {
    logout()
    setSessionNotice(null)
    setUser(null)
  }

  if (checkingSession) {
    return (
      <div className="loading-screen" role="status">
        로그인 상태를 확인하는 중…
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
