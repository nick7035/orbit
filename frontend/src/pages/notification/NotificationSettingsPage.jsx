import { Link, useNavigate } from 'react-router-dom'
import { useLoginUser } from '../../auth.js'
import Icon from '../../components/Icon.jsx'
import NotificationSettingsForm, { Switch } from '../../features/notification/NotificationSettingsForm.jsx'
import { setTypingIndicator, useTypingIndicatorSetting } from '../../features/chat/typing.js'
import { askChatNotifyPermission, setChatNotify, useChatNotifySetting } from '../../features/chat/chatDesktopNotify.js'
import { APP_HOME, openMarket } from '../../paths.js'

/** 팀 대화 "입력 중" 표시 켜고 끄기. 누르면 바로 적용돼요 (저장 버튼과 상관없이, 이 기기에만) */
function TypingSetting() {
  const on = useTypingIndicatorSetting()
  return (
    <section className="card">
      <div className="ns-switch">
        <span className="ns-h"><Icon name="chat" size={16} className="icon-inline" />메시지 입력 중 상태 보기</span>
        <Switch label="메시지 입력 중 상태 보기" on={on} onClick={() => setTypingIndicator(!on)} />
      </div>
      <p className="muted small">
        팀 대화에서 누가 메시지를 쓰고 있으면 "··· 입력 중"으로 보여요. 끄면 다른 사람의 입력 중도 안 보이고, 내가 입력 중인 것도 알리지 않아요.
        이 기기에만 적용되고, 누르면 바로 바뀌어요.
      </p>
    </section>
  )
}

/** 새 메시지(팀 대화 · 1:1 대화) 브라우저 알림 켜고 끄기 (이 기기에만). 켜면 브라우저가 권한을 물어요 */
function ChatNotifySetting() {
  const { on, permission } = useChatNotifySetting()
  return (
    <section className="card">
      <div className="ns-switch">
        <span className="ns-h"><Icon name="bell" size={16} className="icon-inline" />새 메시지 알림</span>
        <Switch label="새 메시지 알림" on={on && permission === 'granted'}
          onClick={() => (on && permission === 'granted' ? setChatNotify(false) : setChatNotify(true))} />
      </div>
      <p className="muted small">
        Orbit 창을 보고 있지 않을 때(다른 탭이나 창을 볼 때) 팀 대화나 1:1 대화에 새 메시지가 오면 컴퓨터 알림으로 알려요. 내가 보낸 메시지는 알리지 않아요.
        알림을 누르면 그 대화가 열려요. 이 기기에만 적용돼요.
      </p>
      {permission === 'denied' && (
        <p className="bad small">브라우저에서 이 사이트의 알림을 막아 두었어요. 주소창 왼쪽의 사이트 설정에서 알림을 허용해 주세요.</p>
      )}
      {permission === 'unsupported' && <p className="muted small">이 브라우저는 알림을 지원하지 않아요.</p>}
      {on && permission === 'default' && (
        <button type="button" className="btn btn-sm" onClick={askChatNotifyPermission}>브라우저 알림 허용하기</button>
      )}
    </section>
  )
}

/** 알림 설정 (/notifications/settings): 종류별 켜기·끄기, 방해 금지 시간. 모든 팀에 똑같이 적용돼요. 마켓 알림은 마켓 안에서 따로 정해요 (/market/notifications) */
export default function NotificationSettingsPage() {
  const user = useLoginUser()
  const navigate = useNavigate()
  if (!user) {
    return (
      <main className="page">
        <section className="card">
          <h2>알림 설정</h2>
          <Link className="button" to="/login?redirect=%2Fnotifications%2Fsettings">로그인</Link>
        </section>
      </main>
    )
  }
  // 다른 탭에서 계정을 바꾸면 앞 계정 설정으로 새 계정 설정을 덮어쓰지 않게 새로 불러요
  return (
    <main className="page" key={user.id}>
      <Link to={APP_HOME} className="ns-back">
        <Icon name="arrowLeft" size={14} /> 홈
      </Link>
      <h1 className="title">알림 설정</h1>
      <p className="muted small">
        모든 팀에 똑같이 적용돼요. 마켓 알림은 <button type="button" className="ns-link" onClick={() => openMarket('/market/notifications')}>마켓 알림 설정</button>에서 따로 정해요.
      </p>
      <NotificationSettingsForm url="/api/users/me/notification-settings"
        menuItems={[{ key: 'ns-me', label: '내 정보', icon: 'user', onSelect: () => navigate('/me') }]}>
        <TypingSetting />
        <ChatNotifySetting />
      </NotificationSettingsForm>
    </main>
  )
}
