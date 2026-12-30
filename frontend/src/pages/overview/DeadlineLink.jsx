import { Link } from 'react-router-dom'

/** 마감일이 없을 때 팀장(여행 팀은 리더)에게만 보이는 설정 링크. team: /overview 의 team */
export default function DeadlineLink({ team }) {
  if (team.myRole !== 'LEADER') return null
  const travel = team.templateName === '여행'
  return <Link to={`/teams/${team.id}/settings?tab=${travel ? 'trip' : 'info'}`}>{travel ? '여행 날짜 설정' : '마감일 설정'}</Link>
}
