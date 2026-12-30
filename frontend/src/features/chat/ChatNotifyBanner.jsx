import Icon from '../../components/Icon.jsx'
import { askChatNotifyPermission, dismissChatNotifyAsk, useChatNotifySetting } from './chatDesktopNotify.js'

/**
 * 팀 대화 위쪽 한 줄 안내: 브라우저 알림 권한을 아직 안 물었으면 "알림 켜기" 를 보여 줘요.
 * 누르면 브라우저가 권한을 물어요. 닫으면 이 기기에서는 다시 안 보여요 (알림 설정에서 언제든 켤 수 있어요)
 */
export default function ChatNotifyBanner() {
  const { on, permission, dismissed } = useChatNotifySetting()
  if (!on || dismissed || permission !== 'default') return null
  return (
    <div className="chat-notify-ask" role="note">
      <Icon name="bell" size={15} />
      <span>창을 보고 있지 않을 때도 새 메시지를 알려 드릴까요?</span>
      <button type="button" className="btn btn-primary btn-sm" onClick={askChatNotifyPermission}>알림 켜기</button>
      <button type="button" className="icon-btn" aria-label="안내 닫기" onClick={dismissChatNotifyAsk}>
        <Icon name="close" size={14} />
      </button>
    </div>
  )
}
