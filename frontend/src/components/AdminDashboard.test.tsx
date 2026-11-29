import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import type { AdminMetricsResponse, AdminQuestionItem, User } from '../api/types'
import { AdminDashboardView } from './AdminDashboardView'
import { AppHeader } from './AppHeader'

const NORMAL_USER: User = {
  employeeId: 'dev01',
  name: '정태호',
  dept: 'DEV',
  deptName: '개발팀',
  role: 'USER',
}

const ADMIN_USER: User = {
  employeeId: 'admin01',
  name: '박지현',
  dept: 'HR',
  deptName: '인사팀',
  role: 'ADMIN',
}

function sampleMetrics(overrides: Partial<AdminMetricsResponse> = {}): AdminMetricsResponse {
  return {
    from: '2026-11-28',
    to: '2026-11-30',
    days: 3,
    total: 5,
    answered: 3,
    notFound: 1,
    blocked: 1,
    cached: 0,
    cacheHitRate: 0,
    llmCalls: 4,
    latencyMs: { p50: 640, p95: 1800 },
    cachedLatencyMs: null,
    byDept: [
      { dept: 'HR', deptName: '인사팀', total: 1, answered: 1, notFound: 0, blocked: 0 },
      { dept: 'DEV', deptName: '개발팀', total: 2, answered: 1, notFound: 1, blocked: 0 },
      { dept: 'SALES', deptName: '영업팀', total: 2, answered: 1, notFound: 0, blocked: 1 },
      { dept: 'FIN', deptName: '재무팀', total: 0, answered: 0, notFound: 0, blocked: 0 },
    ],
    byDay: [
      { date: '2026-11-28', total: 2, answered: 2, notFound: 0, blocked: 0 },
      { date: '2026-11-29', total: 0, answered: 0, notFound: 0, blocked: 0 },
      { date: '2026-11-30', total: 3, answered: 1, notFound: 1, blocked: 1 },
    ],
    ...overrides,
  }
}

describe('AppHeader — 역할별 대시보드 탭 표시', () => {
  it('일반 USER에게는 대시보드 탭이 숨겨지고, ADMIN에게만 대시보드 탭이 보인다', () => {
    const userHtml = renderToStaticMarkup(
      <AppHeader
        user={NORMAL_USER}
        activeTab="chat"
        onSelectTab={vi.fn()}
        onLogout={vi.fn()}
      />,
    )
    expect(userHtml).not.toContain('대시보드')
    expect(userHtml).not.toContain('role="tablist"')

    const adminHtml = renderToStaticMarkup(
      <AppHeader
        user={ADMIN_USER}
        activeTab="dashboard"
        onSelectTab={vi.fn()}
        onLogout={vi.fn()}
      />,
    )
    expect(adminHtml).toContain('role="tablist"')
    expect(adminHtml).toContain('대시보드')
    expect(adminHtml).toContain('ADMIN')
  })
})

describe('AdminDashboardView — 지표·막대그래프·오류·XSS 방어', () => {
  it('질문이 0건인 날(zero-filled day)도 빠짐없이 막대그래프에 렌더링된다', () => {
    const html = renderToStaticMarkup(
      <AdminDashboardView
        days={7}
        state={{ status: 'loaded', metrics: sampleMetrics(), questions: [] }}
        onSelectDays={vi.fn()}
        onRefresh={vi.fn()}
      />,
    )

    expect(html).toContain('data-date="2026-11-28" data-total="2"')
    expect(html).toContain('data-date="2026-11-29" data-total="0"')
    expect(html).toContain('data-date="2026-11-30" data-total="3"')
    expect(html).toContain('11-29')
  })

  it('latencyMs 또는 cachedLatencyMs가 null이면 "—"를 표시한다', () => {
    const html = renderToStaticMarkup(
      <AdminDashboardView
        days={7}
        state={{
          status: 'loaded',
          metrics: sampleMetrics({
            total: 0,
            answered: 0,
            notFound: 0,
            blocked: 0,
            llmCalls: 0,
            latencyMs: null,
            cachedLatencyMs: null,
          }),
          questions: [],
        }}
        onSelectDays={vi.fn()}
        onRefresh={vi.fn()}
      />,
    )

    expect(html).toContain('data-testid="latency-non-cached">—</strong>')
    expect(html).toContain('data-testid="latency-cached">—</strong>')
    expect(html).toContain('질문 기록이 아직 없어요.')
  })

  it('403 FORBIDDEN 오류 상태에서는 "관리자만 볼 수 있어요" 메시지를 표시한다', () => {
    const html = renderToStaticMarkup(
      <AdminDashboardView
        days={7}
        state={{
          status: 'error',
          message: '관리자만 볼 수 있어요',
          forbidden: true,
        }}
        onSelectDays={vi.fn()}
        onRefresh={vi.fn()}
      />,
    )

    expect(html).toContain('관리자만 볼 수 있어요')
    expect(html).not.toContain('다시 시도')
  })

  it('질문·사유에 "<img src=x onerror=alert(1)>"나 마크다운이 있어도 HTML/마크다운이 아닌 일반 텍스트로 렌더링한다', () => {
    const xssItem: AdminQuestionItem = {
      id: 99,
      createdAt: '2026-11-30T10:21:00+09:00',
      employeeId: 'dev01',
      dept: 'DEV',
      question: '<img src=x onerror=alert(1)> **굵게**',
      status: 'BLOCKED',
      cached: false,
      model: 'local',
      latencyMs: 520,
      citedDocIds: ['pub-leave'],
      reason: '사유: <img src=x onerror=alert(2)> `code`',
    }

    const html = renderToStaticMarkup(
      <AdminDashboardView
        days={7}
        state={{
          status: 'loaded',
          metrics: sampleMetrics(),
          questions: [xssItem],
        }}
        onSelectDays={vi.fn()}
        onRefresh={vi.fn()}
      />,
    )

    expect(html).not.toContain('<img')
    expect(html).toContain('&lt;img src=x onerror=alert(1)&gt; **굵게**')
    expect(html).toContain('사유: &lt;img src=x onerror=alert(2)&gt; `code`')
    expect(html).not.toContain('<strong>굵게</strong>')
    expect(html).not.toContain('<code>code</code>')
  })
})
