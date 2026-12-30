import { useLoginUser } from '../../../auth.js'
import NotificationSettingsForm from '../../notification/NotificationSettingsForm.jsx'
import MarketShell from './layout.jsx'

/** 끌 수 없는 알림: 돈과 기한이 걸려 있어요 (며칠 안에 확인하지 않으면 단계가 자동으로 확정돼요) */
const FIXED = [{ type: 'MARKET', label: '외주 진행·결제' }]
const HINTS = {
  MARKET: '결제, 작업물 도착, 수정 요청, 마감, 취소와 도움 요청',
  MARKET_REQUEST: '내 프로필 분야에 새 의뢰가 올라왔을 때',
  MARKET_QUOTE: '견적이 왔을 때, 나에게 온 의뢰가 있을 때, 견적 기간이 끝나 갈 때나 끝났을 때',
  MARKET_DEVLOG: '지금 상황이 새로 올라왔을 때',
}

/** 마켓 알림 설정 (/market/notifications). Orbit 알림 설정과 따로 저장돼요 */
export default function MarketNotificationSettingsPage() {
  const user = useLoginUser()
  return (
    <MarketShell title="마켓 알림 설정" description="마켓 알림에만 적용돼요. Orbit 알림은 Orbit의 알림 설정에서 바꿔요.">
      <div className="mk-notif-settings">
        <NotificationSettingsForm key={user?.id} url="/api/users/me/notification-settings/market" mention={false} fixed={FIXED} hints={HINTS} />
      </div>
    </MarketShell>
  )
}
