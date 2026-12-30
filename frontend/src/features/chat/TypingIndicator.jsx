import Avatar from '../../components/Avatar.jsx'
import { typingText } from './typing.js'

/**
 * 대화 맨 아래 "입력 중" 말풍선 (카톡처럼). 여러 명이면 말풍선 하나로 묶어요:
 * "김철수님이 입력 중" · "김철수님, 이영희님이 입력 중" · "김철수님 외 2명이 입력 중"
 * 맨 앞(프로필 사진)은 가장 먼저 입력을 시작한 사람이에요.
 */
export default function TypingIndicator({ userIds, members }) {
  if (!userIds.length) return null
  const people = userIds.map((id) => members.find((m) => String(m.id) === String(id)) ?? { id, name: '팀원' })
  const text = typingText(people.map((p) => p.name))
  return (
    <div className="msg typing-row" role="status" aria-label={text}>
      <div className="msg-gutter"><Avatar user={people[0]} /></div>
      <div className="msg-body">
        <div className="msg-meta"><b>{text}</b></div>
        <div className="msg-line">
          <span className="msg-bubble typing-bubble" aria-hidden="true">
            <i /><i /><i />
          </span>
        </div>
      </div>
    </div>
  )
}
