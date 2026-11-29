import type { AskStatus, LatencyPercentiles } from '../api/types'

export const DASHBOARD_DAY_OPTIONS = [1, 7, 30] as const
export type DashboardDays = (typeof DASHBOARD_DAY_OPTIONS)[number]

export function formatRatioPercent(part: number, total: number): string {
  if (total <= 0) return '0.0%'
  return `${((part / total) * 100).toFixed(1)}%`
}

export function formatRatePercent(rate: number): string {
  if (!Number.isFinite(rate) || rate <= 0) return '0.0%'
  return `${(rate * 100).toFixed(1)}%`
}

export function formatLatencyPair(latency: LatencyPercentiles | null): string {
  if (latency === null) return '—'
  return `${latency.p50.toLocaleString('ko-KR')}ms / ${latency.p95.toLocaleString('ko-KR')}ms`
}

export function formatShortDate(isoDate: string): string {
  // YYYY-MM-DD -> MM-DD
  return isoDate.length >= 10 ? isoDate.slice(5, 10) : isoDate
}

export function formatQuestionTimestamp(isoDateTime: string): string {
  // 2026-11-30T10:21:00+09:00 -> 11-30 10:21
  const match = /^\d{4}-(\d{2}-\d{2})T(\d{2}:\d{2})/.exec(isoDateTime)
  if (match) {
    return `${match[1]} ${match[2]}`
  }
  return isoDateTime
}

export function formatAdminStatusLabel(status: AskStatus): string {
  switch (status) {
    case 'ANSWERED':
      return '답변됨'
    case 'NOT_FOUND':
      return '찾지 못함'
    case 'BLOCKED':
      return '차단됨'
  }
}
