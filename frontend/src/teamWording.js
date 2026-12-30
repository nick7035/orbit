import { leaderText } from './pages/team/roles.js'

/**
 * 서버가 보낸 오류 문구를 팀에 맞는 말로 바꿔요: 여행 팀에서는 '팀장' 을 '리더' 로.
 * 서버 문구는 모든 팀이 같이 써서 그대로 두고, 화면에 보이기 직전(api.js)에만 바꿔요.
 */
const travelTeams = new Set()

/** 팀 목록을 받을 때마다 불러 여행 팀 번호를 기억해요 */
export function rememberTravelTeams(teams) {
  travelTeams.clear()
  teams?.forEach((t) => { if (t.template === 'TRAVEL') travelTeams.add(String(t.id)) })
}

/**
 * @param apiPath  요청 주소. /api/teams/12/... 면 그 팀
 * @param pagePath 지금 화면 주소. 요청 주소에 팀이 없으면(/api/rooms/... 등) 보고 있는 팀
 */
export function teamMessage(message, apiPath, pagePath = globalThis.location?.pathname ?? '') {
  const id = /^\/api\/teams\/(\d+)/.exec(apiPath)?.[1] ?? /^\/(?:teams|m\/t)\/(\d+)/.exec(pagePath)?.[1]
  return leaderText(message, travelTeams.has(id))
}
