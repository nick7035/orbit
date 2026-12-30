import { useEffect } from 'react'
import { TeamScopeContext, openTeamScope, toId } from '../avatars.js'

/**
 * 프로젝트 범위: 이 안의 <Avatar> 는 그 프로젝트의 사진을 써요.
 * teamId 가 null 이면 계정 사진이에요.
 */
export default function TeamScope({ teamId, children }) {
  const id = toId(teamId)
  useEffect(() => (id === null ? undefined : openTeamScope(id)), [id])
  return <TeamScopeContext.Provider value={id}>{children}</TeamScopeContext.Provider>
}
