import { useState, type ReactNode } from 'react'
import type { AskResponse, Citation } from '../api/types'
import { formatAnswerMeta, STATUS_DISPLAY } from '../utils/chatFormat'

interface AnswerMessageProps {
  messageId: string
  response: AskResponse
  tokenRefreshed?: boolean
  onOpenDocument: (docId: string, section: string) => void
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
          aria-label={
            citation ? `출처 ${num}: ${citation.title} ${citation.section}` : `출처 ${num} 보기`
          }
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

export function AnswerMessage({
  messageId,
  response,
  tokenRefreshed = false,
  onOpenDocument,
}: AnswerMessageProps) {
  const [activeCitation, setActiveCitation] = useState<number | null>(null)
  const statusInfo = STATUS_DISPLAY[response.status]
  const isBlocked = response.status === 'BLOCKED'
  const metaText = formatAnswerMeta(response.meta)

  function handleMarkerClick(n: number) {
    setActiveCitation(n)
    const target = document.getElementById(`citation-${messageId}-${n}`)
    target?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
  }

  function handleOpenCitation(citation: Citation) {
    setActiveCitation(citation.n)
    onOpenDocument(citation.docId, citation.section)
  }

  return (
    <div className={`assistant-card ${statusInfo.className}`}>
      <div className="assistant-status-row">
        <span className={`status-pill ${statusInfo.className}`}>
          <span className="status-icon" aria-hidden="true">
            {statusInfo.icon}
          </span>
          <span>{statusInfo.label}</span>
        </span>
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
            {isBlocked ? '직접 확인할 문서' : '참고 출처 (클릭하여 원문 보기)'}
          </div>
          <div className="citations-list">
            {response.citations.map((citation) => {
              const isSelected = activeCitation === citation.n
              const encodedSection = encodeURIComponent(citation.section)
              if (isBlocked) {
                return (
                  <a
                    key={citation.n}
                    id={`citation-${messageId}-${citation.n}`}
                    href={`/api/docs/${encodeURIComponent(citation.docId)}?section=${encodedSection}`}
                    className={`citation-chip citation-link-chip ${isSelected ? 'citation-chip-active' : ''}`}
                    aria-label={`직접 확인할 문서 ${citation.n}: ${citation.title} ${citation.section}`}
                    onClick={(event) => {
                      event.preventDefault()
                      handleOpenCitation(citation)
                    }}
                  >
                    <span className="citation-chip-num">{citation.n}</span>
                    <span className="citation-chip-title">{citation.title}</span>
                    <span className="citation-chip-sep" aria-hidden="true">
                      ·
                    </span>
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
                  aria-label={`출처 ${citation.n} 원문 보기: ${citation.title} ${citation.section}`}
                  onClick={() => handleOpenCitation(citation)}
                >
                  <span className="citation-chip-num">{citation.n}</span>
                  <span className="citation-chip-title">{citation.title}</span>
                  <span className="citation-chip-sep" aria-hidden="true">
                    ·
                  </span>
                  <span className="citation-chip-section">{citation.section}</span>
                </button>
              )
            })}
          </div>
        </div>
      )}

      <div className="assistant-meta">
        <span>{metaText}</span>
        {tokenRefreshed && (
          <span className="meta-tag meta-tag-refresh">토큰 자동 갱신됨</span>
        )}
      </div>
    </div>
  )
}
