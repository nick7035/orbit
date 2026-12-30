import { Suspense, lazy, useCallback, useEffect, useState } from 'react'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import { ensureConnectedAs } from '../../realtime.js'
import { teamMenus } from '../../teamMenus.js'
import ChatPage from '../../features/chat/ChatPage.jsx'
import CloudPage from '../../features/cloud/CloudPage.jsx'
import MeetingPage from '../../features/meeting/MeetingPage.jsx'
import CalendarPage from '../calendar/CalendarPage.jsx'
import DocsPage from '../../features/docs/DocsPage.jsx'

// 편집기(Monaco)가 커서 실시간 코딩 화면을 열 때만 받아요
const CodePage = lazy(() => import('../../features/code/CodePage.jsx'))

/**
 * 한 번 받은 "내 팀 정보(역할 등)"를 기억해요 ("회원 id:팀 id" → 팀).
 * 사이드바에서 대화 → 클라우드처럼 옮길 때마다 이 화면이 새로 만들어지는데,
 * 기억해 둔 게 있으면 기다리지 않고 바로 그리고, 서버에는 뒤에서 조용히 다시 물어봐요
 */
const teamCache = new Map()
const cacheKey = (userId, teamId) => `${userId}:${teamId}`

/** 처음 들어갈 때만 보이는 자리 표시. 0.3초 안에 오면 아무것도 안 보여요 */
function WorkspaceSkeleton() {
  const [shown, setShown] = useState(false)
  useEffect(() => {
    const t = setTimeout(() => setShown(true), 300)
    return () => clearTimeout(t)
  }, [])
  return (
    <div className="workspace-panel" aria-busy="true" aria-label="팀 공간을 불러오는 중">
      {shown && (
        <div className="ws-skeleton" aria-hidden="true">
          <span className="ws-skeleton-head" />
          <span className="ws-skeleton-line w1" />
          <span className="ws-skeleton-line w2" />
          <span className="ws-skeleton-line w3" />
        </div>
      )}
    </div>
  )
}

/**
 * 팀 작업 공간 (AppShell 공통 사이드바 내부에서 전체 높이 모듈 시트로 렌더링):
 *   /teams/:teamId/chat   팀 대화 (채팅·투표·AI 요약)
 *   /teams/:teamId/cloud  팀 클라우드
 *   /teams/:teamId/docs   문서 (개인 공간에만. .md 파일을 쓰고 고쳐요)
 *   /teams/:teamId/meeting 회의실 (음성·화면 공유·회의 채팅)
 *   /teams/:teamId/code   실시간 코딩 (GitHub 불러오기·커밋)
 *   /teams/:teamId/calendar 캘린더 (프로젝트 기간·카드 마감·내가 완료한 일)
 */
export default function TeamWorkspacePage({ tab }) {
  const { teamId, fileId } = useParams()
  const user = useLoginUser()
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams] = useSearchParams()
  const [team, setTeam] = useState(() => (user ? teamCache.get(cacheKey(user.id, teamId)) : undefined))
  const [error, setError] = useState('')

  const fileParam = Number(searchParams.get('file'))
  const openFileId = location.state?.openFileId ?? (fileParam > 0 ? fileParam : null)
  // 할 일 제출 파일은 낼 때의 버전으로 열어요 (?file=번호&version=번호)
  const versionParam = Number(searchParams.get('version'))
  const openVersionId = fileParam > 0 && openFileId === fileParam && versionParam > 0 ? versionParam : null
  // 알림에서 온 폴더 바로 열기 (?folder=번호, 양의 정수일 때만)
  const folderParam = searchParams.get('folder')
  const openFolderId = /^[1-9]\d{0,15}$/.test(folderParam ?? '') ? Number(folderParam) : null

  useEffect(() => {
    if (!user) return undefined
    let alive = true
    const cached = teamCache.get(cacheKey(user.id, teamId))
    // 기억해 둔 게 있으면 그대로 보여 주고, 없을 때만 "불러오는 중"으로 바꿔요
    setTeam(cached)
    setError('')
    api('/api/users/me/teams')
      .then((teams) => {
        teams.forEach((t) => teamCache.set(cacheKey(user.id, t.teamId), t))
        const mine = teams.find((t) => String(t.teamId) === teamId) ?? null
        if (!mine) teamCache.delete(cacheKey(user.id, teamId))
        if (!alive) return
        // 역할 등이 그대로면 같은 객체를 써서 화면을 다시 그리지 않아요
        setTeam((cur) => (cur && mine && JSON.stringify(cur) === JSON.stringify(mine) ? cur : mine))
      })
      .catch((e) => {
        // 뒤에서 다시 물어본 것이 실패하면, 기억해 둔 정보로 계속 써요
        if (alive && !cached) setError(e.message)
      })
    return () => {
      alive = false
    }
  }, [teamId, user?.id])

  useEffect(() => {
    if (user) ensureConnectedAs(user.id)
  }, [user?.id])

  // 팀 클라우드를 끈 팀(여행 템플릿 등)은 채팅 파일의 "팀 클라우드에서 보기" 를 숨겨요
  const [hasCloud, setHasCloud] = useState(true)
  useEffect(() => {
    let alive = true
    api('/api/teams')
      .then((list) => {
        const t = list.find((x) => String(x.id) === teamId)
        if (!alive || !t) return
        setHasCloud(teamMenus(t).some((m) => m.key === 'cloud' && m.on))
      })
      .catch(() => {})
    return () => {
      alive = false
    }
  }, [teamId])
  const toCloud = useCallback(
    (file) => navigate(`/teams/${teamId}/cloud`, file ? { state: { openFileId: file.id } } : undefined),
    [navigate, teamId],
  )
  const onOpenFile = hasCloud ? toCloud : undefined
  const onOpenedMeeting = useCallback(() => navigate(location.pathname, { replace: true }), [navigate, location.pathname])
  const onOpenedFile = useCallback(() => navigate('.', { replace: true, state: null }), [navigate])

  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <p>로그인이 필요해요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent(location.pathname + location.search)}`}>
            로그인
          </Link>
        </section>
      </main>
    )
  }
  if (error) {
    return (
      <main className="page">
        <p className="error-banner">{error}</p>
      </main>
    )
  }
  // 팀을 막 바꾼 순간에는 아직 이전 팀 정보라서 기다려요
  if (team === undefined || (team && String(team.teamId) !== teamId)) {
    return <WorkspaceSkeleton />
  }
  if (team === null) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <p>이 팀의 팀원이 아니에요.</p>
          <Link className="btn btn-secondary" to="/teams">내 팀 목록</Link>
        </section>
      </main>
    )
  }

  const id = Number(teamId)
  const me = { id: user.id, name: user.name }
  const isLeader = team.role === 'LEADER'

  return (
    <div className="workspace-panel">
      {tab === 'chat' && (
        <ChatPage
          key={`${user.id}-${id}`}
          teamId={id}
          me={me}
          role={team.role}
          onOpenFile={onOpenFile}
        />
      )}
      {tab === 'meeting' && (
        <MeetingPage
          key={`${user.id}-${id}`}
          teamId={id}
          me={me}
          isLeader={isLeader}
          initialMeetingId={Number(searchParams.get('meeting')) || null}
          onOpenedInitial={onOpenedMeeting}
        />
      )}
      {tab === 'code' && (
        <Suspense fallback={<p className="muted" style={{ padding: 20 }}>편집기를 불러오는 중…</p>}>
          <CodePage key={`${user.id}-${id}`} teamId={id} me={me} canManage={!!team.canManage || isLeader} />
        </Suspense>
      )}
      {tab === 'cloud' && (
        <CloudPage
          key={`${user.id}-${id}`}
          teamId={id}
          openFileId={openFileId}
          openVersionId={openVersionId}
          onOpenedFile={onOpenedFile}
          openFolderId={openFolderId}
          onOpenedFolder={onOpenedFile}
        />
      )}
      {tab === 'docs' && <DocsPage key={`${user.id}-${id}`} teamId={id} fileId={fileId} />}
      {tab === 'calendar' && <CalendarPage key={`${user.id}-${id}`} teamId={id} me={me} personal={!!team.personal} />}
    </div>
  )
}
