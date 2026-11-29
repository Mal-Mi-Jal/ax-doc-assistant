import { useCallback, useEffect, useState } from 'react'
import { getAdminMetrics, getAdminQuestions } from '../api/client'
import { ApiError, NetworkError } from '../api/types'
import type { DashboardDays } from '../utils/adminFormat'
import { AdminDashboardView, type AdminDashboardState } from './AdminDashboardView'

const DEFAULT_RECENT_LIMIT = 20

export function AdminDashboard() {
  const [days, setDays] = useState<DashboardDays>(7)
  const [reloadNonce, setReloadNonce] = useState(0)
  const [state, setState] = useState<AdminDashboardState>({ status: 'loading' })

  const handleSelectDays = useCallback((nextDays: DashboardDays) => {
    setDays(nextDays)
    setState({ status: 'loading' })
  }, [])

  const handleRefresh = useCallback(() => {
    setState({ status: 'loading' })
    setReloadNonce((prev) => prev + 1)
  }, [])

  useEffect(() => {
    let cancelled = false

    void (async () => {
      try {
        const [metrics, questionsResp] = await Promise.all([
          getAdminMetrics(days),
          getAdminQuestions(DEFAULT_RECENT_LIMIT),
        ])
        if (!cancelled) {
          setState({ status: 'loaded', metrics, questions: questionsResp.items })
        }
      } catch (error) {
        if (cancelled) return
        if (error instanceof ApiError && (error.code === 'FORBIDDEN' || error.status === 403)) {
          setState({
            status: 'error',
            message: '관리자만 볼 수 있어요',
            forbidden: true,
          })
        } else if (error instanceof ApiError && error.status === 401) {
          // App의 세션 만료 콜백이 로그인 화면으로 이동시킴
          return
        } else if (error instanceof NetworkError) {
          setState({ status: 'error', message: error.message })
        } else {
          setState({ status: 'error', message: '잠시 후 다시 시도해 주세요.' })
        }
      }
    })()

    return () => {
      cancelled = true
    }
  }, [days, reloadNonce])

  return (
    <AdminDashboardView
      days={days}
      state={state}
      onSelectDays={handleSelectDays}
      onRefresh={handleRefresh}
    />
  )
}
