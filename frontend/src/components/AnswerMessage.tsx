import { useState } from 'react'
import type { AskResponse, Citation } from '../api/types'
import { formatAnswerMeta, splitSection, STATUS_DISPLAY } from '../utils/chatFormat'
import { SafeMarkdown } from './SafeMarkdown'

interface AnswerMessageProps {
  messageId: string
  response: AskResponse
  tokenRefreshed?: boolean
  onOpenDocument: (docId: string, section: string) => void
}

// 근거 조항 한 줄: [번호] 조항 번호(크게) / 문서 제목 + 조항 제목 / 원문 보기
function CitationBody({ citation }: { citation: Citation }) {
  const { mark, name } = splitSection(citation.section)
  return (
    <>
      <span className="citation-chip-num">{citation.n}</span>
      <span className="citation-chip-mark">{mark ?? ''}</span>
      <span className="citation-chip-body">
        <span className="citation-chip-title">{citation.title}</span>
        {name && <span className="citation-chip-section">{name}</span>}
      </span>
      <span className="citation-chip-open" aria-hidden="true">
        원문 보기
      </span>
    </>
  )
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

      <div className="assistant-answer">
        <SafeMarkdown
          text={response.answer}
          citations={response.citations}
          activeCitation={activeCitation}
          onSelectCitation={handleMarkerClick}
        />
      </div>

      {response.citations.length > 0 && (
        <div className="citations-section">
          <div className="citations-heading">
            {isBlocked ? '직접 확인할 문서' : '근거 조항'}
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
                    <CitationBody citation={citation} />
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
                  <CitationBody citation={citation} />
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
