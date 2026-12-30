// 팀 대화 메시지를 누가 지울 수 있는지. 서버(ChatDeleteRule.java)와 같은 규칙이에요.
//   내가 쓴 글: 누구나
//   팀장: 관리자·팀원의 글, 보낸 사람이 없는 알림(리포트 카드 등)
//   관리자: 팀원의 글 (팀을 나간 사람의 글 포함). 팀장·다른 관리자 글은 못 지워요
// role 은 팀 역할 LEADER·MANAGER·MEMBER, 메시지의 senderRole 은 팀을 나간 사람이면 null

import { leaderText } from '../../pages/team/roles.js'

export function canDeleteMessage(message, meId, myRole) {
  const senderId = message.sender?.id
  if (senderId != null && String(senderId) === String(meId)) return true
  if (myRole === 'LEADER') return true
  if (myRole === 'MANAGER') return senderId != null && message.senderRole !== 'LEADER' && message.senderRole !== 'MANAGER'
  return false
}

/** 지운 메시지 자리에 보일 글: 남이 지웠으면 누가 지웠는지 (travel: 여행 팀은 팀장을 리더라고 불러요) */
export function deletedText(message, travel = false) {
  if (message.deletedByRole === 'LEADER') return leaderText('팀장이 지운 메시지예요', travel)
  if (message.deletedByRole === 'MANAGER') return '관리자가 지운 메시지예요'
  return '삭제된 메시지예요'
}

export const ROLE_LABEL = { LEADER: '팀장', MANAGER: '관리자', MEMBER: '팀원' }
