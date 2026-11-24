import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { askQuestion, IS_MOCK_MODE } from '../api/client'
import { ApiError, NetworkError, type AskResponse, type User } from '../api/types'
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

const SAMPLE_QUESTIONS = [
  { label: '연차 신청 기한 (ANSWERED)', text: '연차는 며칠 전에 신청해야 돼요?' },
  { label: '재택근무 규정 (ANSWERED)', text: '재택근무 일주일에 며칠까지 되고 지원금도 나와요?' },
  { label: '결혼 경조휴가·경조금 (다중 출처)', text: '본인 결혼하면 경조휴가랑 경조금 얼마 나와요?' },
  { label: '회사 주차 문의 (NOT_FOUND)', text: '회사 주차는 몇 대까지 가능해요?' },
  { label: '출장 숙박비 한도 (BLOCKED)', text: '출장 숙박비 한도가 얼마예요?' },
]

const MAX_QUESTION_LENGTH = 500

export function ChatPage({ user, onLogout }: ChatPageProps) {
  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [question, setQuestion] = useState('')
  const [inputError, setInputError] = useState<string | null>(null)
  const [waiting, setWaiting] = useState(false)
  const [viewerTarget, setViewerTarget] = useState<{
    docId: string
    section: string
  } | null>(null)
  const bottomRef = useRef<HTMLDivElement | null>(null)
  const nextIdRef = useRef(1)

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages, waiting])

  async function submitQuestion(rawText: string) {
    if (waiting) return

    const trimmed = rawText.trim()
    setInputError(null)

    if (trimmed.length === 0) {
      setInputError('질문을 입력해 주세요.')
      return
    }
    if (trimmed.length > MAX_QUESTION_LENGTH) {
      setInputError('질문은 500자 이하로 입력해 주세요.')
      return
    }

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
        setInputError(error.message)
      } else if (error instanceof ApiError) {
        if (error.code === 'BAD_REQUEST') {
          setInputError(error.message)
          setQuestion(rawText)
          setMessages((prev) => prev.filter((item) => item.id !== userMsgId))
        } else if (error.code === 'RATE_LIMITED') {
          const seconds = error.retryAfterSeconds ?? 30
          setInputError(`요청이 너무 많아요. ${seconds}초 뒤에 다시 시도해 주세요.`)
        } else if (error.code === 'INVALID_TOKEN') {
          // App의 세션 만료 콜백에서 로그인 화면으로 이동
          return
        } else {
          setInputError('잠시 후 다시 시도해 주세요.')
        }
      } else {
        setInputError('잠시 후 다시 시도해 주세요.')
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
      void submitQuestion(question)
    }
  }

  const trimmedLength = question.trim().length
  const isOverLimit = trimmedLength > MAX_QUESTION_LENGTH

  return (
    <div className="chat-shell">
      <header className="chat-header">
        <div className="chat-header-left">
          <span className="brand-mark brand-mark-sm" aria-hidden="true">
            M
          </span>
          <div>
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
          <button type="button" className="ghost-button" onClick={() => void onLogout()}>
            로그아웃
          </button>
        </div>
      </header>

      <main className="chat-main">
        <div className="messages-container" aria-live="polite">
          {messages.length === 0 ? (
            <section className="welcome-box">
              <h2>무엇이 궁금하신가요?</h2>
              <p>
                {user.name}님({user.deptName})이 열람할 수 있는 사내 규정과 매뉴얼을 찾아 출처와 함께
                답해 드려요. 아래 예시 질문으로 상태별 화면을 바로 확인해 볼 수 있습니다.
              </p>
              <div className="sample-list">
                {SAMPLE_QUESTIONS.map((sample) => (
                  <button
                    key={sample.label}
                    type="button"
                    className="sample-chip"
                    onClick={() => void submitQuestion(sample.text)}
                    disabled={waiting}
                  >
                    <span className="sample-chip-label">{sample.label}</span>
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
        <form className="composer-form" onSubmit={handleFormSubmit} noValidate>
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
              disabled={waiting}
              aria-label="질문 입력"
              aria-invalid={Boolean(inputError) || isOverLimit}
            />
            <div className="composer-actions">
              <span className={`char-counter ${isOverLimit ? 'char-counter-over' : ''}`}>
                {trimmedLength} / {MAX_QUESTION_LENGTH}
              </span>
              <button type="submit" className="send-button" disabled={waiting}>
                {waiting ? '답변 중…' : '질문하기'}
              </button>
            </div>
          </div>

          {inputError && (
            <p className="field-error composer-error" role="alert">
              {inputError}
            </p>
          )}
        </form>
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
