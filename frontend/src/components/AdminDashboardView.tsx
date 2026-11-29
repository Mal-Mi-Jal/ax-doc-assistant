import type { AdminMetricsResponse, AdminQuestionItem, DayMetric } from '../api/types'
import {
  DASHBOARD_DAY_OPTIONS,
  formatAdminStatusLabel,
  formatLatencyPair,
  formatQuestionTimestamp,
  formatRatePercent,
  formatRatioPercent,
  formatShortDate,
  type DashboardDays,
} from '../utils/adminFormat'

export type AdminDashboardState =
  | { status: 'loading' }
  | { status: 'error'; message: string; forbidden?: boolean }
  | { status: 'loaded'; metrics: AdminMetricsResponse; questions: AdminQuestionItem[] }

interface AdminDashboardViewProps {
  days: DashboardDays
  state: AdminDashboardState
  onSelectDays: (days: DashboardDays) => void
  onRefresh: () => void
}

function ByDayBarChart({ byDay }: { byDay: DayMetric[] }) {
  const maxTotal = Math.max(1, ...byDay.map((d) => d.total))
  const barWidth = byDay.length > 14 ? 18 : 34
  const gap = byDay.length > 14 ? 8 : 14
  const padLeft = 28
  const padRight = 12
  const padTop = 18
  const chartHeight = 140
  const padBottom = 34
  const svgWidth = Math.max(
    320,
    padLeft + padRight + byDay.length * (barWidth + gap),
  )
  const svgHeight = padTop + chartHeight + padBottom

  return (
    <div className="admin-chart-wrap">
      <svg
        className="admin-bar-svg"
        viewBox={`0 0 ${svgWidth} ${svgHeight}`}
        width={svgWidth}
        height={svgHeight}
        role="img"
        aria-label="일별 질문 상태 막대그래프"
      >
        <line
          x1={padLeft}
          y1={padTop + chartHeight}
          x2={svgWidth - padRight}
          y2={padTop + chartHeight}
          stroke="#cbd5e1"
          strokeWidth="1"
        />

        {byDay.map((day, idx) => {
          const x = padLeft + idx * (barWidth + gap) + Math.floor(gap / 2)
          const answeredH = (day.answered / maxTotal) * chartHeight
          const notFoundH = (day.notFound / maxTotal) * chartHeight
          const blockedH = (day.blocked / maxTotal) * chartHeight

          const yAnswered = padTop + chartHeight - answeredH
          const yNotFound = yAnswered - notFoundH
          const yBlocked = yNotFound - blockedH
          const topY = day.total > 0 ? yBlocked : padTop + chartHeight - 2
          const showLabel =
            byDay.length <= 10 || idx === 0 || idx === byDay.length - 1 || idx % 5 === 0

          return (
            <g key={day.date} data-date={day.date} data-total={day.total}>
              <title>
                {`${day.date}: 총 ${day.total}건 (답변됨 ${day.answered}, 찾지 못함 ${day.notFound}, 차단됨 ${day.blocked})`}
              </title>

              {day.total === 0 ? (
                <rect
                  x={x}
                  y={padTop + chartHeight - 2}
                  width={barWidth}
                  height={2}
                  rx={1}
                  fill="#e2e8f0"
                />
              ) : (
                <>
                  {answeredH > 0 && (
                    <rect
                      x={x}
                      y={yAnswered}
                      width={barWidth}
                      height={answeredH}
                      fill="#16a34a"
                    />
                  )}
                  {notFoundH > 0 && (
                    <rect
                      x={x}
                      y={yNotFound}
                      width={barWidth}
                      height={notFoundH}
                      fill="#94a3b8"
                    />
                  )}
                  {blockedH > 0 && (
                    <rect
                      x={x}
                      y={yBlocked}
                      width={barWidth}
                      height={blockedH}
                      fill="#d97706"
                    />
                  )}
                </>
              )}

              {day.total > 0 && (
                <text
                  x={x + barWidth / 2}
                  y={Math.max(12, topY - 4)}
                  textAnchor="middle"
                  className="admin-svg-value"
                >
                  {day.total}
                </text>
              )}

              {showLabel && (
                <text
                  x={x + barWidth / 2}
                  y={padTop + chartHeight + 18}
                  textAnchor="middle"
                  className="admin-svg-label"
                >
                  {formatShortDate(day.date)}
                </text>
              )}
            </g>
          )
        })}
      </svg>
    </div>
  )
}

export function AdminDashboardView({
  days,
  state,
  onSelectDays,
  onRefresh,
}: AdminDashboardViewProps) {
  return (
    <main className="admin-main">
      <div className="admin-container">
        <div className="admin-toolbar">
          <div>
            <h2 className="admin-heading">운영 지표 대시보드</h2>
            <p className="admin-subheading">
              질문 로그 기준 기간별 현황과 최근 질문을 확인합니다.
            </p>
          </div>

          <div className="admin-controls">
            <div className="days-selector" role="group" aria-label="조회 기간 선택">
              {DASHBOARD_DAY_OPTIONS.map((option) => (
                <button
                  key={option}
                  type="button"
                  aria-pressed={days === option}
                  aria-label={`최근 ${option}일 조회`}
                  className={`days-btn ${days === option ? 'days-btn-active' : ''}`}
                  onClick={() => onSelectDays(option)}
                >
                  {option}일
                </button>
              ))}
            </div>
            <button
              type="button"
              className="ghost-button"
              aria-label="대시보드 새로고침"
              onClick={onRefresh}
            >
              새로고침
            </button>
          </div>
        </div>

        {state.status === 'loading' && (
          <div className="admin-state-card" role="status">
            지표를 불러오는 중…
          </div>
        )}

        {state.status === 'error' && (
          <div
            className={`admin-state-card ${state.forbidden ? 'admin-state-forbidden' : 'admin-state-error'}`}
            role="alert"
          >
            <p className="admin-error-title">{state.message}</p>
            {!state.forbidden && (
              <button
                type="button"
                className="primary-button admin-retry-btn"
                aria-label="대시보드 다시 시도"
                onClick={onRefresh}
              >
                다시 시도
              </button>
            )}
          </div>
        )}

        {state.status === 'loaded' && (
          <>
            {state.metrics.total === 0 && (
              <div className="admin-empty-banner" role="status">
                선택한 기간({state.metrics.from} ~ {state.metrics.to})에 질문 기록이 아직 없어요.
              </div>
            )}

            <section className="kpi-grid" aria-label="핵심 지표">
              <article className="kpi-card">
                <span className="kpi-label">총 질문</span>
                <strong className="kpi-value">
                  {state.metrics.total.toLocaleString('ko-KR')}건
                </strong>
                <span className="kpi-sub">
                  {state.metrics.from} ~ {state.metrics.to} ({state.metrics.days}일)
                </span>
              </article>

              <article className="kpi-card">
                <span className="kpi-label">상태별 비율</span>
                <div className="kpi-ratios">
                  <span className="kpi-ratio-item ratio-answered">
                    답변됨 {formatRatioPercent(state.metrics.answered, state.metrics.total)} (
                    {state.metrics.answered})
                  </span>
                  <span className="kpi-ratio-item ratio-not-found">
                    찾지 못함 {formatRatioPercent(state.metrics.notFound, state.metrics.total)} (
                    {state.metrics.notFound})
                  </span>
                  <span className="kpi-ratio-item ratio-blocked">
                    차단됨 {formatRatioPercent(state.metrics.blocked, state.metrics.total)} (
                    {state.metrics.blocked})
                  </span>
                </div>
              </article>

              <article className="kpi-card">
                <span className="kpi-label">캐시 적중률</span>
                <strong className="kpi-value">
                  {formatRatePercent(state.metrics.cacheHitRate)}
                </strong>
                <span className="kpi-sub">캐시 응답 {state.metrics.cached}건</span>
              </article>

              <article className="kpi-card">
                <span className="kpi-label">LLM 호출</span>
                <strong className="kpi-value">
                  {state.metrics.llmCalls.toLocaleString('ko-KR')}회
                </strong>
                <span className="kpi-sub">캐시·기준값 미만 제외</span>
              </article>

              <article className="kpi-card">
                <span className="kpi-label">응답 지연 p50 / p95 (비캐시)</span>
                <strong className="kpi-value kpi-value-sm" data-testid="latency-non-cached">
                  {formatLatencyPair(state.metrics.latencyMs)}
                </strong>
                <span className="kpi-sub">서버 처리 시간</span>
              </article>

              <article className="kpi-card">
                <span className="kpi-label">캐시 응답 지연 p50 / p95</span>
                <strong className="kpi-value kpi-value-sm" data-testid="latency-cached">
                  {formatLatencyPair(state.metrics.cachedLatencyMs)}
                </strong>
                <span className="kpi-sub">Redis 캐시 적중</span>
              </article>
            </section>

            <section className="admin-panels-grid">
              <div className="admin-card">
                <div className="admin-card-header">
                  <h3 className="admin-card-title">일별 질문 추이</h3>
                  <div className="chart-legend" aria-label="그래프 범례">
                    <span className="legend-item">
                      <span className="legend-dot dot-answered" aria-hidden="true" />
                      답변됨
                    </span>
                    <span className="legend-item">
                      <span className="legend-dot dot-not-found" aria-hidden="true" />
                      찾지 못함
                    </span>
                    <span className="legend-item">
                      <span className="legend-dot dot-blocked" aria-hidden="true" />
                      차단됨
                    </span>
                  </div>
                </div>
                <ByDayBarChart byDay={state.metrics.byDay} />
              </div>

              <div className="admin-card">
                <div className="admin-card-header">
                  <h3 className="admin-card-title">부서별 현황</h3>
                </div>
                <div className="admin-table-wrap">
                  <table className="admin-table">
                    <thead>
                      <tr>
                        <th>부서</th>
                        <th className="num-col">총 질문</th>
                        <th className="num-col">답변됨</th>
                        <th className="num-col">찾지 못함</th>
                        <th className="num-col">차단됨</th>
                        <th className="num-col">답변 비율</th>
                      </tr>
                    </thead>
                    <tbody>
                      {state.metrics.byDept.map((row) => (
                        <tr key={row.dept}>
                          <td>
                            <strong>{row.deptName}</strong>{' '}
                            <span className="dept-code-muted">{row.dept}</span>
                          </td>
                          <td className="num-col">{row.total}</td>
                          <td className="num-col">{row.answered}</td>
                          <td className="num-col">{row.notFound}</td>
                          <td className="num-col">{row.blocked}</td>
                          <td className="num-col">
                            {formatRatioPercent(row.answered, row.total)}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            </section>

            <section className="admin-card" aria-labelledby="recent-questions-heading">
              <div className="admin-card-header">
                <h3 id="recent-questions-heading" className="admin-card-title">
                  최근 질문 ({state.questions.length}건)
                </h3>
              </div>

              <div className="admin-table-wrap">
                <table className="admin-table admin-questions-table">
                  <thead>
                    <tr>
                      <th>시각</th>
                      <th>사번</th>
                      <th>부서</th>
                      <th>질문</th>
                      <th>상태</th>
                      <th>캐시</th>
                      <th className="num-col">지연</th>
                      <th>출처 문서</th>
                      <th>사유</th>
                    </tr>
                  </thead>
                  <tbody>
                    {state.questions.length === 0 ? (
                      <tr>
                        <td colSpan={9} className="admin-empty-cell">
                          최근 질문 기록이 없어요.
                        </td>
                      </tr>
                    ) : (
                      state.questions.map((item) => (
                        <tr key={item.id}>
                          <td className="nowrap-col">
                            {formatQuestionTimestamp(item.createdAt)}
                          </td>
                          <td className="nowrap-col">{item.employeeId}</td>
                          <td className="nowrap-col">{item.dept}</td>
                          <td className="question-col">{item.question}</td>
                          <td className="nowrap-col">
                            <span
                              className={`admin-status-badge status-${item.status.toLowerCase().replace('_', '-')}`}
                            >
                              {formatAdminStatusLabel(item.status)}
                            </span>
                          </td>
                          <td className="nowrap-col">{item.cached ? '적중' : '미적중'}</td>
                          <td className="num-col nowrap-col">
                            {item.latencyMs.toLocaleString('ko-KR')}ms
                          </td>
                          <td className="cited-col">
                            {item.citedDocIds.length > 0 ? item.citedDocIds.join(', ') : '—'}
                          </td>
                          <td className="reason-col">{item.reason ?? '—'}</td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </section>
          </>
        )}
      </div>
    </main>
  )
}
