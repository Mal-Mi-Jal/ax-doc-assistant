import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { askQuestion, IS_MOCK_MODE } from '../api/client'
import { ApiError, NetworkError, type AskResponse, type User } from '../api/types'
import {
  formatRateLimitMessage,
  getExampleQuestions,
  getQuestionInputState,
  normalizeRetryAfterSeconds,
  tickCountdown,
} from '../utils/chatFormat'
import { AnswerMessage } from './AnswerMessage'
import { DocumentViewerModal } from './DocumentViewerModal'

interface ChatPageProps {
  user: User
  onLogout: () => Promise<void> | void
}

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  text?: string
  response?: AskResponse
  tokenRefreshed?: boolean
}

interface RetryBannerState {
  message: string
  lastQuestion: string
}

export function ChatPage({ user, onLogout }: ChatPageProps) {
  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [question, setQuestion] = useState('')
  const [inputError, setInputError] = useState<string | null>(null)
  const [retryBanner, setRetryBanner] = useState<RetryBannerState | null>(null)
  const [rateLimitSeconds, setRateLimitSeconds] = useState(0)
  const [waiting, setWaiting] = useState(false)
  const [viewerTarget, setViewerTarget] = useState<{
    docId: string
    section: string
  } | null>(null)
  const bottomRef = useRef<HTMLDivElement | null>(null)
  const nextIdRef = useRef(1)

  const exampleQuestions = getExampleQuestions(user.dept)
  const inputState = getQuestionInputState(question, { waiting, rateLimitSeconds })

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages, waiting])

  useEffect(() => {
    if (rateLimitSeconds <= 0) return
    const timer = window.setInterval(() => {
      setRateLimitSeconds((prev) => tickCountdown(prev))
    }, 1000)
    return () => window.clearInterval(timer)
  }, [rateLimitSeconds])

  async function submitQuestion(rawText: string) {
    const state = getQuestionInputState(rawText, { waiting, rateLimitSeconds })
    if (!state.canSubmit) {
      if (state.isOverLimit) {
        setInputError('질문은 1~500자로 입력해 주세요.')
      }
      return
    }

    const trimmed = rawText.trim()
    setInputError(null)
    setRetryBanner(null)

    const userMsgId = `u-${nextIdRef.current++}`
    setMessages((prev) => [...prev, { id: userMsgId, role: 'user', text: trimmed }])
    setQuestion('')
    setWaiting(true)

    try {
      const { response, tokenRefreshed } = await askQuestion(trimmed)
      const botMsgId = `a-${nextIdRef.current++}`
      setMessages((prev) => [
        ...prev,
        { id: botMsgId, role: 'assistant', response, tokenRefreshed },
      ])
    } catch (error) {
      if (error instanceof NetworkError) {
        setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
        setRetryBanner({ message: error.message, lastQuestion: trimmed })
      } else if (error instanceof ApiError) {
        if (error.code === 'BAD_REQUEST') {
          setInputError(error.message)
          setQuestion(rawText)
          setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
        } else if (error.code === 'RATE_LIMITED' || error.status === 429) {
          const seconds = normalizeRetryAfterSeconds(error.retryAfterSeconds)
          setRateLimitSeconds(seconds)
          setQuestion(rawText)
          setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
        } else if (error.code === 'INVALID_TOKEN' || error.status === 401) {
          // App의 세션 만료 콜백에서 로그인 화면으로 이동
          return
        } else {
          setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
          setRetryBanner({ message: '잠시 후 다시 시도해 주세요.', lastQuestion: trimmed })
        }
      } else {
        setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
        setRetryBanner({ message: '잠시 후 다시 시도해 주세요.', lastQuestion: trimmed })
      }
    } finally {
      setWaiting(false)
    }
  }

  function handleFormSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    void submitQuestion(question)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault()
      if (inputState.canSubmit) {
        void submitQuestion(question)
      }
    }
  }

  return (
    <div className="chat-shell">
      <header className="chat-header">
        <div className="chat-header-left">
          <span className="brand-mark brand-mark-sm" aria-hidden="true">
            M
          </span>
          <div className="chat-header-titles">
            <h1 className="chat-title">모아상회 사내 문서 AI 어시스턴트</h1>
            <p className="chat-subtitle">
              전사 공개 문서 + {user.deptName}({user.dept}) 문서 범위만 검색합니다
            </p>
          </div>
        </div>

        <div className="chat-header-right">
          <span className={`mode-badge ${IS_MOCK_MODE ? 'mode-mock' : 'mode-live'}`}>
            {IS_MOCK_MODE ? 'Mock API' : '실제 서버'}
          </span>
          <div className="user-badge" aria-label="로그인 사용자 정보">
            <span className="user-name">{user.name}</span>
            <span className="user-dept">
              {user.deptName} · {user.dept}
            </span>
          </div>
          <button
            type="button"
            className="ghost-button"
            aria-label="로그아웃"
            onClick={() => void onLogout()}
          >
            로그아웃
          </button>
        </div>
      </header>

      <main className="chat-main">
        <div className="messages-container" aria-live="polite">
          {messages.length === 0 ? (
            <section className="welcome-box" aria-labelledby="welcome-heading">
              <h2 id="welcome-heading">무엇이 궁금하신가요?</h2>
              <p>
                {user.name}님({user.deptName})이 열람할 수 있는 사내 규정과 매뉴얼을 찾아 출처와 함께
                답해 드려요.
              </p>
              <div className="sample-list">
                {exampleQuestions.map((sample) => (
                  <button
                    key={sample.text}
                    type="button"
                    className="sample-chip"
                    aria-label={`예시 질문 입력: ${sample.text}`}
                    onClick={() => void submitQuestion(sample.text)}
                    disabled={inputState.inputDisabled}
                  >
                    <span className="sample-chip-label">{sample.tag}</span>
                    <span className="sample-chip-text">{sample.text}</span>
                  </button>
                ))}
              </div>
              {IS_MOCK_MODE && (
                <p className="welcome-tip">
                  Mock 모드 안내: 로그인 후 첫 질문에서는 401 <code>TOKEN_EXPIRED</code> → 토큰 갱신 →
                  재요청 흐름이 자동으로 1회 실행됩니다.
                </p>
              )}
            </section>
          ) : (
            messages.map((message) =>
              message.role === 'user' ? (
                <div key={message.id} className="message-row message-row-user">
                  <div className="user-bubble">{message.text}</div>
                </div>
              ) : (
                <div key={message.id} className="message-row message-row-assistant">
                  {message.response && (
                    <AnswerMessage
                      messageId={message.id}
                      response={message.response}
                      tokenRefreshed={message.tokenRefreshed}
                      onOpenDocument={(docId, section) =>
                        setViewerTarget({ docId, section })
                      }
                    />
                  )}
                </div>
              ),
            )
          )}

          {waiting && (
            <div className="message-row message-row-assistant">
              <div className="thinking-bubble" role="status" aria-label="답변 생성 중">
                <span className="thinking-dots" aria-hidden="true">
                  <span />
                  <span />
                  <span />
                </span>
                <span>생각 중…</span>
              </div>
            </div>
          )}

          <div ref={bottomRef} />
        </div>
      </main>

      <footer className="composer-footer">
        <div className="composer-form">
          {retryBanner && (
            <div className="retry-banner" role="alert">
              <span className="retry-banner-message">{retryBanner.message}</span>
              <div className="retry-banner-actions">
                <button
                  type="button"
                  className="retry-banner-btn"
                  aria-label="마지막 질문 다시 시도"
                  disabled={inputState.inputDisabled}
                  onClick={() => void submitQuestion(retryBanner.lastQuestion)}
                >
                  다시 시도
                </button>
                <button
                  type="button"
                  className="retry-banner-close"
                  aria-label="오류 안내 닫기"
                  onClick={() => setRetryBanner(null)}
                >
                  닫기
                </button>
              </div>
            </div>
          )}

          <form onSubmit={handleFormSubmit} noValidate>
            <div className="composer-box">
              <textarea
                className="composer-input"
                rows={2}
                placeholder="사내 규정이나 업무 매뉴얼에 대해 질문해 보세요. (Enter 전송, Shift+Enter 줄바꿈)"
                value={question}
                onChange={(event) => {
                  setQuestion(event.target.value)
                  if (inputError) setInputError(null)
                }}
                onKeyDown={handleKeyDown}
                disabled={inputState.inputDisabled}
                aria-label="질문 입력"
                aria-invalid={Boolean(inputError) || inputState.isOverLimit}
              />
              <div className="composer-actions">
                <span
                  className={`char-counter ${inputState.isOverLimit ? 'char-counter-over' : ''}`}
                  aria-live="polite"
                >
                  {inputState.counterText}
                </span>
                <button
                  type="submit"
                  className="send-button"
                  aria-label="질문 전송"
                  disabled={!inputState.canSubmit}
                >
                  {waiting ? '답변 중…' : '질문하기'}
                </button>
              </div>
            </div>

            {rateLimitSeconds > 0 && (
              <p className="field-error composer-error" role="alert" aria-live="polite">
                {formatRateLimitMessage(rateLimitSeconds)}
              </p>
            )}

            {rateLimitSeconds === 0 && inputError && (
              <p className="field-error composer-error" role="alert">
                {inputError}
              </p>
            )}
          </form>
        </div>
      </footer>

      {viewerTarget && (
        <DocumentViewerModal
          docId={viewerTarget.docId}
          targetSection={viewerTarget.section}
          onClose={() => setViewerTarget(null)}
        />
      )}
    </div>
  )
}
