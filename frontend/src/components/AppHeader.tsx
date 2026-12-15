import { IS_MOCK_MODE } from '../api/client'
import type { User } from '../api/types'

export type AppTab = 'chat' | 'dashboard'

interface AppHeaderProps {
  user: User
  activeTab: AppTab
  onSelectTab: (tab: AppTab) => void
  onLogout: () => Promise<void> | void
}

export function AppHeader({
  user,
  activeTab,
  onSelectTab,
  onLogout,
}: AppHeaderProps) {
  const isAdmin = user.role === 'ADMIN'

  return (
    <header className="chat-header">
      <div className="chat-header-left">
        <span className="brand-mark brand-mark-sm" aria-hidden="true">
          M
        </span>
        <div className="chat-header-titles">
          <h1 className="chat-title">모아상회 사내 문서 AI 어시스턴트</h1>
          <p className="chat-subtitle">
            <span>열람 범위</span>
            <span className="scope-item">전사 공개</span>
            <span className="scope-item">{user.deptName}</span>
          </p>
        </div>
      </div>

      {isAdmin && (
        <nav className="header-tabs" role="tablist" aria-label="화면 전환">
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'chat'}
            aria-label="채팅 화면"
            className={`header-tab ${activeTab === 'chat' ? 'header-tab-active' : ''}`}
            onClick={() => onSelectTab('chat')}
          >
            채팅
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'dashboard'}
            aria-label="대시보드 화면"
            className={`header-tab ${activeTab === 'dashboard' ? 'header-tab-active' : ''}`}
            onClick={() => onSelectTab('dashboard')}
          >
            대시보드
          </button>
        </nav>
      )}

      <div className="chat-header-right">
        <span className={`mode-badge ${IS_MOCK_MODE ? 'mode-mock' : 'mode-live'}`}>
          {IS_MOCK_MODE ? 'Mock API' : '실제 서버'}
        </span>
        <div className="user-badge" aria-label="로그인 사용자 정보">
          <span className="user-name">
            {user.name}
            {isAdmin && <span className="role-admin-badge">관리자</span>}
          </span>
          <span className="user-dept">
            {user.deptName} ({user.dept})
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
  )
}
