import { Navigate } from 'react-router-dom'
import { useLoginUser } from '../../auth.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import HomeDashboard from '../overview/HomeDashboard.jsx'
import ContractStrip from '../project/ContractStrip.jsx'
import TripDashboard from '../trip/TripDashboard.jsx'
import { usesTripPlan } from '../../teamMenus.js'

/**
 * 앱 첫 화면 (/app). 디스코드처럼 로그인 안 했으면 바로 로그인 화면으로 보내고,
 * 로그인하면 곧장 여기로 돌아와요 (로그인 화면의 기본 이동이 /app). 소개는 / 에 따로 있어요.
 */
export default function HomePage() {
  const user = useLoginUser()

  if (!user) {
    return <Navigate to="/login" replace />
  }

  return <WorkspaceHome />
}

function WorkspaceHome() {
  const { teams, teamsError, reloadTeams, activeTeam, activeTeamId, selectTeam } = useWorkspace()

  // 여행 팀의 첫 화면은 여행 계획이에요. 여행 계획을 끄거나 숨긴 팀만 여행 대시보드를 보여 줘요
  if (usesTripPlan(activeTeam)) {
    return <Navigate to={`/teams/${activeTeam.id}/itinerary`} replace />
  }

  if (activeTeam?.template === 'TRAVEL') {
    return (
      <main className="page full home-wrap">
        <TripDashboard key={activeTeam.id} team={activeTeam} />
      </main>
    )
  }

  return (
    <main className="page full home-wrap">
      {activeTeam?.contractId && <ContractStrip key={activeTeam.id} teamId={activeTeam.id} contractId={activeTeam.contractId} />}
      <HomeDashboard teams={teams} teamsError={teamsError} onReloadTeams={reloadTeams} teamId={activeTeamId} onPickTeam={selectTeam} />
    </main>
  )
}
