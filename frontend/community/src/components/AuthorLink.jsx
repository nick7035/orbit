import { Link } from 'react-router-dom'
import { profilePath } from '../lib/avatars.js'
import ProfileAvatar from './ProfileAvatar.jsx'

export default function AuthorLink({ author, size = 24 }) {
  if (/^탈퇴회원[0-9]+$/.test(author.nickname)) return <span className="cm-author-name">{author.nickname}</span>
  return (
    <Link className="cm-author-link" to={profilePath(author.nickname)}>
      <ProfileAvatar nickname={author.nickname} avatar={author.avatar} size={size} />
      <span className="cm-author-name">{author.nickname}</span>
    </Link>
  )
}
