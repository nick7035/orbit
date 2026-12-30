import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import { TRAVEL_KEYS } from '../../teamMenus.js'
import ItineraryPage from './ItineraryPage.jsx'
import ExpensesPage from './ExpensesPage.jsx'
import PlacesPage from './PlacesPage.jsx'
import TripPlanner from './planner/TripPlanner.jsx'
import PhotosPage from './PhotosPage.jsx'
import './trip.css'
import { APP_HOME } from '../../paths.js'

/**
 * 여행 팀 메뉴 (/teams/:teamId/itinerary|places|map|expenses|packing|favorites|photos).
 * 일정·지도·즐겨찾기·준비물은 한 화면(여행 계획, planner/TripPlanner)이에요. 주소에 따라 처음 보여 줄 곳만 달라요.
 * 여행 팀이 아니거나 모르는 메뉴면 "찾을 수 없어요" 를 보여 줘요.
 */
export default function TripPage() {
  const { teamId, tripMenu } = useParams()
  const { teams, teamsError, reloadTeams } = useWorkspace()
  const team = teams?.find((t) => String(t.id) === teamId)

  if (!TRAVEL_KEYS.includes(tripMenu)) return <Missing text="요청한 화면을 찾을 수 없어요" />
  if (!teams && teamsError) return <main className="page"><TripError message={teamsError} onRetry={reloadTeams} /></main>
  if (!teams) return <main className="page"><p className="muted">불러오는 중…</p></main>
  if (!team) return <Missing text="이 팀의 팀원이 아니에요" />
  if (team.template !== 'TRAVEL') return <Missing text="여행 팀에서만 쓰는 메뉴예요" />

  return <TripBody key={`${teamId}-${tripMenu}`} teamId={Number(teamId)} team={team} menu={tripMenu} />
}

/** 여행 계획 화면으로 여는 메뉴 → 처음 보여 줄 곳 */
const PLANNER_START = { itinerary: 'top', map: 'map', favorites: 'saved', packing: 'packing' }

function TripBody({ teamId, team, menu }) {
  const [params] = useSearchParams()
  const base = useTripBase(teamId)
  if (base.error) return <main className="page"><TripError message={base.error} onRetry={base.reload} /></main>
  if (!base.data) return <main className="page"><p className="muted">불러오는 중…</p></main>

  const table = menu === 'itinerary' && params.get('view') === 'table'
  if (PLANNER_START[menu] && !table) {
    return <main><TripPlanner teamId={teamId} team={team} dash={base.data} start={PLANNER_START[menu]} reloadBase={base.reload} /></main>
  }

  const props = { teamId, info: base.data.info, members: base.data.members, reloadBase: base.reload }
  return (
    <main className="page wide trip-page">
      {menu === 'itinerary' && <ItineraryPage {...props} />}
      {menu === 'expenses' && <ExpensesPage {...props} />}
      {menu === 'places' && <PlacesPage {...props} />}
      {menu === 'photos' && <PhotosPage {...props} />}
    </main>
  )
}

/** 여행 정보 + 팀원 (대시보드 응답을 같이 써요) */
export function useTripBase(teamId) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const loaded = useRef(false)
  const reload = useCallback(() => {
    setError('')
    api(`/api/teams/${teamId}/trip/dashboard`)
      .then((d) => {
        loaded.current = true
        setData(d)
      })
      // 이미 떠 있으면 새로고침이 실패해도 화면(검색 결과·열어 둔 사진)은 그대로 둬요
      .catch((e) => { if (!loaded.current) setError(e.message) })
  }, [teamId])
  useEffect(reload, [reload])
  return { data, error, reload }
}

/** 조회 실패: 문구 + 다시 시도 */
export function TripError({ message, onRetry }) {
  return (
    <section className="sheet trip-state" role="alert">
      <strong>불러오지 못했어요</strong>
      <p className="muted small">{message}</p>
      {onRetry && <button type="button" className="btn btn-secondary btn-sm" onClick={onRetry}>다시 시도</button>}
    </section>
  )
}

function Missing({ text }) {
  return (
    <main className="page">
      <section className="sheet empty-state">
        <h2>{text}</h2>
        <Link className="btn btn-primary" to={APP_HOME}>대시보드로</Link>
      </section>
    </main>
  )
}
