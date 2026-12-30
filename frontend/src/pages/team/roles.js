/** 팀 역할 이름 */
export const ROLE_LABEL = { LEADER: '팀장', MANAGER: '관리자', MEMBER: '팀원' }

/** 화면에 보일 역할 이름. 여행 팀은 '팀장' 대신 '리더' 라고 불러요 (저장되는 값은 같아요) */
export const roleLabel = (role, travel = false) => (travel && role === 'LEADER' ? '리더' : ROLE_LABEL[role] ?? role)

// 받침이 없어지니 뒤에 붙는 말도 같이 바꿔요: 팀장이 → 리더가, 팀장을 → 리더를
const LEADER_JOSA = { 이나: '나', 이: '가', 은: '는', 을: '를', 과: '와' }

/** 안내 글의 '팀장' 을 여행 팀에서는 '리더' 로 */
export const leaderText = (text, travel = false) => (travel
  ? text.replace(/팀장(이나|이|은|을|과)?/g, (_, josa) => `리더${josa ? LEADER_JOSA[josa] : ''}`)
  : text)

/** me 가 target 을 내보낼 수 있는지 (서버 규칙과 같아요: 팀장은 팀장 외 누구나, 관리자는 일반 팀원만, 자기 자신은 안 됨) */
export function canKick(me, target) {
  if (me.userId === target.userId || target.role === 'LEADER') return false
  return me.role === 'LEADER' || (me.role === 'MANAGER' && target.role === 'MEMBER')
}
