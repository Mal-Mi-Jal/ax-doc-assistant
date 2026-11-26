import { useCallback, useEffect, useRef, useState } from 'react'
import { getDocument } from '../api/client'
import { ApiError, NetworkError, type DocumentResponse } from '../api/types'
import { SafeMarkdown } from './SafeMarkdown'

interface DocumentViewerModalProps {
  docId: string
  targetSection: string
  onClose: () => void
}

type ViewerState =
  | { status: 'loading' }
  | { status: 'loaded'; doc: DocumentResponse }
  | { status: 'not_found'; message: string }
  | { status: 'error'; message: string; retryable: boolean }

export function DocumentViewerModal({
  docId,
  targetSection,
  onClose,
}: DocumentViewerModalProps) {
  const [state, setState] = useState<ViewerState>({ status: 'loading' })
  const sectionRefs = useRef<Record<string, HTMLElement | null>>({})

  const loadDocument = useCallback(async () => {
    setState({ status: 'loading' })
    try {
      const doc = await getDocument(docId)
      setState({ status: 'loaded', doc })
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) {
        setState({ status: 'not_found', message: '문서를 찾을 수 없어요' })
      } else if (error instanceof ApiError && error.status === 401) {
        // App의 세션 만료 콜백이 로그인 화면으로 이동시킴
        onClose()
      } else if (error instanceof NetworkError) {
        setState({ status: 'error', message: error.message, retryable: true })
      } else {
        setState({
          status: 'error',
          message: '잠시 후 다시 시도해 주세요.',
          retryable: true,
        })
      }
    }
  }, [docId, onClose])

  useEffect(() => {
    let cancelled = false
    void (async () => {
      setState({ status: 'loading' })
      try {
        const doc = await getDocument(docId)
        if (!cancelled) {
          setState({ status: 'loaded', doc })
        }
      } catch (error) {
        if (cancelled) return
        if (error instanceof ApiError && error.status === 404) {
          setState({ status: 'not_found', message: '문서를 찾을 수 없어요' })
        } else if (error instanceof ApiError && error.status === 401) {
          onClose()
        } else if (error instanceof NetworkError) {
          setState({ status: 'error', message: error.message, retryable: true })
        } else {
          setState({
            status: 'error',
            message: '잠시 후 다시 시도해 주세요.',
            retryable: true,
          })
        }
      }
    })()

    return () => {
      cancelled = true
    }
  }, [docId, onClose])

  useEffect(() => {
    if (state.status !== 'loaded') return
    const targetEl = sectionRefs.current[targetSection]
    if (targetEl) {
      targetEl.scrollIntoView({ behavior: 'smooth', block: 'start' })
    }
  }, [state, targetSection])

  useEffect(() => {
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        onClose()
      }
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [onClose])

  return (
    <div
      className="viewer-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="viewer-title"
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          onClose()
        }
      }}
    >
      <div className="viewer-panel">
        <header className="viewer-header">
          <div className="viewer-header-info">
            <div className="viewer-title-row">
              <h2 id="viewer-title" className="viewer-title">
                {state.status === 'loaded' ? state.doc.title : '문서 원문 보기'}
              </h2>
              {state.status === 'loaded' && state.doc.status === 'retired' && (
                <span className="retired-badge">폐지된 규정</span>
              )}
            </div>
            <div className="viewer-meta-row">
              <code className="citation-doc-id">{docId}</code>
              {state.status === 'loaded' && (
                <span className="viewer-updated">최종 수정 {state.doc.updated}</span>
              )}
              {targetSection && (
                <span className="viewer-target-tag">인용 절: {targetSection}</span>
              )}
            </div>
          </div>

          <button
            type="button"
            className="ghost-button"
            aria-label="문서 원문 보기 닫기"
            onClick={onClose}
          >
            닫기
          </button>
        </header>

        <div className="viewer-body">
          {state.status === 'loading' && (
            <div className="viewer-state-box" role="status">
              문서를 불러오는 중…
            </div>
          )}

          {state.status === 'not_found' && (
            <div className="viewer-state-box viewer-state-error" role="alert">
              <p className="viewer-error-title">{state.message}</p>
              <p className="viewer-error-desc">
                삭제되었거나 현재 계정으로 열람할 수 없는 문서입니다.
              </p>
            </div>
          )}

          {state.status === 'error' && (
            <div className="viewer-state-box viewer-state-error" role="alert">
              <p className="viewer-error-title">{state.message}</p>
              {state.retryable && (
                <button
                  type="button"
                  className="primary-button viewer-retry-btn"
                  aria-label="문서 다시 불러오기"
                  onClick={() => void loadDocument()}
                >
                  다시 시도
                </button>
              )}
            </div>
          )}

          {state.status === 'loaded' && (
            <div className="viewer-sections">
              {state.doc.sections.map((item) => {
                const isTarget = item.section === targetSection
                return (
                  <section
                    key={item.section}
                    ref={(el) => {
                      sectionRefs.current[item.section] = el
                    }}
                    className={`viewer-section ${isTarget ? 'viewer-section-highlighted' : ''}`}
                  >
                    <div className="viewer-section-heading-row">
                      <h3 className="viewer-section-title">{item.section}</h3>
                      {isTarget && <span className="viewer-cited-pill">인용된 절</span>}
                    </div>
                    <div className="viewer-section-content">
                      <SafeMarkdown text={item.content} />
                    </div>
                  </section>
                )
              })}
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
