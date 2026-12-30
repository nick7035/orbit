import { useState } from 'react'
import { avatarColors } from '../format.js'
import { toId, useAvatarUrl } from '../avatars.js'

const STATUS_LABEL = { online: '온라인', away: '자리 비움', offline: '오프라인' }

/**
 * 사람 동그라미. 사진이 있으면 사진, 없거나 못 불러오면 이름 첫 글자.
 * data-user-name·data-user-id: 우클릭하면 1:1 대화·팀 대화에서 @부르기 (components/AppContextMenu)
 * 사진 주소는 user.avatarUrl 이 아니라 사진 저장소(avatars.js)에서만 읽어요 (옛 외부 주소가 남아 있을 수 있어서).
 * status: 'online' | 'away' | 'offline' 을 주면 오른쪽 아래에 접속 상태 점을 붙여요 (features/presence/presence.js)
 */
export default function Avatar({ user, size, status }) {
  const face = <Face user={user} size={size} />
  if (!status) return face
  return (
    <span className={`avatar-wrap is-${status}`} title={STATUS_LABEL[status]}>
      {face}
      <span className={`presence-dot is-${status}`} role="img" aria-label={STATUS_LABEL[status]} />
    </span>
  )
}

function Face({ user, size }) {
  // 훅은 아래 early return 보다 먼저 항상 불러요
  const url = useAvatarUrl(user?.id)
  const [brokenUrl, setBrokenUrl] = useState(null)
  // 주소가 바뀌면 "못 불러옴" 표시를 지워요 (같은 주소로 돌아오면 다시 시도해요)
  if (brokenUrl !== null && brokenUrl !== url) setBrokenUrl(null)
  const sizeClass = size === 'sm' ? 'sm' : size === 'lg' ? 'lg' : ''

  if (!user) {
    return <span className={`avatar ${sizeClass}`} style={{ background: 'var(--surface-2)', color: 'var(--muted)' }}>?</span>
  }
  if (url && url !== brokenUrl) {
    return (
      <span className={`avatar ${sizeClass} has-img`} aria-hidden="true" data-user-name={user.name || undefined} data-user-id={toId(user.id) ?? undefined}>
        <img src={url} alt="" loading="lazy" decoding="async" draggable={false} onError={() => setBrokenUrl(url)} />
      </span>
    )
  }
  const [bg, fg] = avatarColors(user.id)
  return (
    <span className={`avatar ${sizeClass}`} style={{ background: bg, color: fg }} aria-hidden="true" data-user-name={user.name || undefined} data-user-id={toId(user.id) ?? undefined}>
      {user.name?.[0] ?? '?'}
    </span>
  )
}
