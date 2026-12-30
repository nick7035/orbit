import { avatarUrl } from '../lib/avatars.js'

export default function ProfileAvatar({ nickname, avatar, size = 24 }) {
  const url = avatarUrl(avatar)
  return url ? (
    <img className="cm-profile-avatar" width={size} height={size} src={url} alt="" />
  ) : (
    <span className="cm-profile-avatar" style={{ width: size, height: size, fontSize: Math.round(size * 0.43) }} aria-hidden="true">
      {Array.from(nickname ?? '')[0]?.toUpperCase()}
    </span>
  )
}
