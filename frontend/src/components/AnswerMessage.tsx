import { useState, type ReactNode } from 'react'
import type { AskResponse, AskStatus, Citation } from '../api/types'

interface AnswerMessageProps {
  messageId: string
  response: AskResponse
  tokenRefreshed?: boolean
}

const STATUS_META: Record<
  AskStatus,
  { label: string; description: string; className: string }
> = {
  ANSWERED: {
    label: '근거 확인됨',
    description: '권한 내 문서에서 출처를 확인해 답변했어요.',
    className: 'status-answered',
  },
  NOT_FOUND: {
    label: '문서 없음',
    description: '열람 가능한 문서에서 관련 내용을 찾지 못했어요.',
    className: 'status-not-found',
  },
  BLOCKED: {
    label: '근거 미확인',
    description: '출처 검사에서 걸러져 답변을 표시하지 않았어요.',
    className: 'status-blocked',
  },
}

function renderAnswerWithMarkers(
  answer: string,
  citations: Citation[],
  activeCitation: number | null,
  onSelectCitation: (n: number) => void,
): ReactNode[] {
  const citationNumbers = new Set(citations.map((item) => item.n))
  const tokenPattern = /\[(\d+)\]/g
  const parts: ReactNode[] = []
  let lastIndex = 0
  let match: RegExpExecArray | null = tokenPattern.exec(answer)

  while (match !== null) {
    const start = match.index
    if (start > lastIndex) {
      parts.push(answer.slice(lastIndex, start))
    }

    const num = Number(match[1])
    if (citationNumbers.has(num)) {
      const citation = citations.find((item) => item.n === num)
      parts.push(
        <button
          key={`marker-${start}-${num}`}
          type="button"
          className={`citation-marker ${activeCitation === num ? 'citation-marker-active' : ''}`}
          onClick={() => onSelectCitation(num)}
          title={citation ? `${citation.title} · ${citation.section}` : `출처 ${num}`}
          aria-label={`출처 ${num} 보기`}
        >
          {num}
        </button>,
      )
    } else {
      parts.push(match[0])
    }

    lastIndex = tokenPattern.lastIndex
    match = tokenPattern.exec(answer)
  }

  if (lastIndex < answer.length) {
    parts.push(answer.slice(lastIndex))
  }

  return parts
}

function formatModelLabel(model: AskResponse['meta']['model']): string {
  if (model === 'local') return '로컬 모델'
  if (model === 'haiku') return 'Claude Haiku'
  return 'LLM 미호출'
}

export function AnswerMessage({
  messageId,
  response,
  tokenRefreshed = false,
}: AnswerMessageProps) {
  const [activeCitation, setActiveCitation] = useState<number | null>(null)
  const statusInfo = STATUS_META[response.status]
  const isBlocked = response.status === 'BLOCKED'

  function handleMarkerClick(n: number) {
    setActiveCitation((prev) => (prev === n ? null : n))
    const target = document.getElementById(`citation-${messageId}-${n}`)
    target?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
  }

  const selectedCitation =
    activeCitation !== null
      ? response.citations.find((item) => item.n === activeCitation) ?? null
      : null

  return (
    <div className={`assistant-card ${statusInfo.className}`}>
      <div className="assistant-status-row">
        <span className={`status-pill ${statusInfo.className}`}>{statusInfo.label}</span>
        <span className="status-desc">{statusInfo.description}</span>
      </div>

      <p className="assistant-answer">
        {renderAnswerWithMarkers(
          response.answer,
          response.citations,
          activeCitation,
          handleMarkerClick,
        )}
      </p>

      {response.citations.length > 0 && (
        <div className="citations-section">
          <div className="citations-heading">
            {isBlocked ? '직접 확인할 문서' : '참고 출처'}
          </div>
          <div className="citations-list">
            {response.citations.map((citation) => {
              const isSelected = activeCitation === citation.n
              if (isBlocked) {
                return (
                  <a
                    key={citation.n}
                    id={`citation-${messageId}-${citation.n}`}
                    href={`#doc-${citation.docId}`}
                    className={`citation-chip citation-link-chip ${isSelected ? 'citation-chip-active' : ''}`}
                    onClick={(event) => {
                      event.preventDefault()
                      setActiveCitation((prev) => (prev === citation.n ? null : citation.n))
                    }}
                  >
                    <span className="citation-chip-num">{citation.n}</span>
                    <span className="citation-chip-title">{citation.title}</span>
                    <span className="citation-chip-sep">·</span>
                    <span className="citation-chip-section">{citation.section}</span>
                    <span className="citation-link-arrow" aria-hidden="true">
                      ↗
                    </span>
                  </a>
                )
              }

              return (
                <button
                  key={citation.n}
                  id={`citation-${messageId}-${citation.n}`}
                  type="button"
                  className={`citation-chip ${isSelected ? 'citation-chip-active' : ''}`}
                  onClick={() =>
                    setActiveCitation((prev) => (prev === citation.n ? null : citation.n))
                  }
                >
                  <span className="citation-chip-num">{citation.n}</span>
                  <span className="citation-chip-title">{citation.title}</span>
                  <span className="citation-chip-sep">·</span>
                  <span className="citation-chip-section">{citation.section}</span>
                </button>
              )
            })}
          </div>

          {selectedCitation && (
            <div className="citation-detail" role="region" aria-label="선택한 출처 정보">
              <div className="citation-detail-row">
                <strong>
                  [{selectedCitation.n}] {selectedCitation.title}
                </strong>
                <code className="citation-doc-id">{selectedCitation.docId}</code>
              </div>
              <p className="citation-detail-section">해당 절: {selectedCitation.section}</p>
            </div>
          )}
        </div>
      )}

      <div className="assistant-meta">
        <span>응답 {response.meta.latencyMs}ms</span>
        <span>·</span>
        <span>{formatModelLabel(response.meta.model)}</span>
        {response.meta.cached && (
          <>
            <span>·</span>
            <span className="meta-tag">캐시 응답</span>
          </>
        )}
        {tokenRefreshed && (
          <>
            <span>·</span>
            <span className="meta-tag meta-tag-refresh">토큰 자동 갱신됨</span>
          </>
        )}
      </div>
    </div>
  )
}
