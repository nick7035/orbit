import { api } from '../../api.js'
import { visibleMenus } from '../../teamMenus.js'

/** 팀에 들어간 뒤 갈 주소. 팀 종류(여행 팀 등)마다 첫 메뉴가 달라서 내 팀 목록에서 찾아요 */
export async function teamHome(teamId) {
  let first = 'board'
  try {
    const mine = await api('/api/teams')
    const t = mine.find((x) => x.id === teamId)
    if (t) first = visibleMenus(t)[0]?.key ?? first
  } catch {
    // 목록을 못 받으면 할 일 보드로 가요
  }
  return `/teams/${teamId}/${first}`
}
