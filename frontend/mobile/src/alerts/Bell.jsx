import { Link } from 'react-router-dom'
import Icon from '../../../src/components/Icon.jsx'
import { Badge } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'
import useRefresh from '../shell/useRefresh.js'

export const UNREAD = '/api/notifications/unread-count?area=ORBIT'
export const isOrbit = n => !n.type.startsWith('MARKET')

export default function Bell() {
  const { data, reload } = useData(UNREAD)
  useRefresh(reload, isOrbit)
  const count = data?.total ?? 0
  return <Link className="m-bell" to="/m/alerts" aria-label={count ? `알림, 안 읽은 알림 ${count}개` : '알림'}>
    <Icon name="bell" /><Badge count={count} />
  </Link>
}
