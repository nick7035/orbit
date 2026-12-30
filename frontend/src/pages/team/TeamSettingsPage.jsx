import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams, useSearchParams, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import TeamAvatar from '../../components/TeamAvatar.jsx'
import AiSettingsTab from './AiSettingsTab.jsx'
import InvitesTab from './InvitesTab.jsx'
import JoinRequestsTab from './JoinRequestsTab.jsx'
import MemberLogsTab from './MemberLogsTab.jsx'
import MembersTab from './MembersTab.jsx'
import MenusTab from './MenusTab.jsx'
import TeamInfoTab from './TeamInfoTab.jsx'
import ReposTab from './ReposTab.jsx'
import { roleLabel } from './roles.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import TripSettingsTab from '../trip/TripSettingsTab.jsx'
import { usePageMenu } from '../../components/AppContextMenu.jsx'
import { APP_HOME } from '../../paths.js'

/**
 * 팀 설정 (/teams/:teamId/settings?tab=info|invites|requests|members|logs|repos|menus|ai)
 * - 팀 정보: 팀 이름·프로젝트 이름·마감일·소개 (팀장). 여행 팀은 여행 이름·여행지·날짜. 개인 공간에는 없어요
 * - 초대(Invites): 팀 가입 주소 보기·복사 (누구나), 주소 바꾸기 (팀장)
 * - 가입 신청: 팀장·관리자가 수락·거절
 * - 팀원: 목록, 역할 바꾸기·팀장 넘기기(팀장), 내보내기(팀장·관리자), 팀 나가기
 * - 기록: 누가 언제 누구를 내보냈는지 등 (팀장·관리자)
 * - GitHub 저장소: 연결·끊기(팀장·관리자), 협업자 상태 (실시간 코딩·커밋용)
 * - 메뉴: 사이드바 메뉴 순서·켜기 (보기는 누구나, 바꾸기는 팀장)
 * - AI 기능: 자료 자동 요약 켜기·끄기 (보기는 누구나, 바꾸기는 팀장)
 */
export default function TeamSettingsPage() {
  const { teamId } = useParams()
  const userId = useLoginUser()?.id
  // 팀이나 계정을 바꾸면 이전 팀 정보·권한·오류가 남지 않게 새로 만들어요
  return <TeamSettings key={`${userId}:${teamId}`} teamId={teamId} />
}

/** 탭 줄. 좁은 화면에서는 옆으로 밀리니, 고른 탭이 늘 보이게 가운데로 밀어 둬요 */
function SettingsTabs({ tabs, current, onPick }) {
  const navRef = useRef(null)
  const count = tabs.length // 팀 정보를 늦게 받아 탭이 늘어나도 다시 맞춰요
  useEffect(() => {
    const nav = navRef.current
    const on = nav?.querySelector('[aria-selected="true"]')
    if (on) nav.scrollLeft = on.offsetLeft - nav.offsetLeft - (nav.clientWidth - on.offsetWidth) / 2
  }, [current, count])
  return (
    <nav className="tabs" role="tablist" ref={navRef}>
      {tabs.map((t) => (
        <button
          key={t.key}
          type="button"
          role="tab"
          aria-selected={current === t.key}
          className={current === t.key ? 'tab active' : 'tab'}
          onClick={() => onPick(t.key)}
        >
          {t.label}
        </button>
      ))}
    </nav>
  )
}

function TeamSettings({ teamId }) {
  const user = useLoginUser()
  const [params, setParams] = useSearchParams()
  const [team, setTeam] = useState(undefined) // undefined: 불러오는 중, null: 내 팀 아님
  const [error, setError] = useState('')
  const { teams } = useWorkspace()
  const listed = teams?.find((t) => String(t.id) === teamId)
  const isTravel = listed?.template === 'TRAVEL'

  const seq = useRef(0)
  const userId = user?.id
  const loadTeam = useCallback(() => {
    if (!userId) return
    const mine = ++seq.current // 늦게 온 앞 요청의 답은 버려요
    api('/api/users/me/teams')
      .then((teams) => {
        if (mine !== seq.current) return
        setTeam(teams.find((t) => String(t.teamId) === teamId) ?? null)
        setError('')
      })
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId, userId])

  useEffect(loadTeam, [loadTeam])

  const navigate = useNavigate()
  let pageMenu = null // 아래에서 탭이 정해지면 채워요
  usePageMenu(() => pageMenu)

  if (!user) {
    return (
      <main className="page">
        <section className="card">
          <p>로그인이 필요해요.</p>
          <Link className="button" to={`/login?redirect=${encodeURIComponent(`/teams/${teamId}/settings${params.size ? `?${params}` : ''}`)}`}>로그인</Link>
        </section>
      </main>
    )
  }
  const failed = error && (
    <div className="row wrap" role="alert">
      <p className="bad">팀 정보를 불러오지 못했어요. {error}</p>
      <button type="button" className="secondary small" onClick={loadTeam}>다시 시도</button>
    </div>
  )
  if (team === undefined && error) return <main className="page">{failed}</main>
  if (team === undefined) return <main className="page"><p className="muted">불러오는 중…</p></main>
  if (team === null) {
    return (
      <main className="page">
        <section className="card">
          <p>이 팀의 팀원이 아니에요.</p>
          <Link className="button secondary" to={APP_HOME}>홈으로</Link>
        </section>
      </main>
    )
  }

  const canManage = team.canManage
  // 개인 공간(나만 쓰는 팀)에는 초대 · 가입 신청이 없고, 이름도 "개인 공간 설정"이에요 (메뉴 탭도 개인 공간 모양)
  const personal = !!team.personal
  const tabs = [
    ...(isTravel ? [{ key: 'trip', label: '여행 정보' }] : []),
    // 개인 공간은 이름 · 소개를 고정해 두려고 팀 정보 탭을 두지 않아요
    ...(team.role === 'LEADER' && !personal ? [{ key: 'info', label: '팀 정보' }] : []),
    ...(personal ? [] : [{ key: 'invites', label: '초대' }]),
    ...(canManage && !personal ? [{ key: 'requests', label: '가입 신청' }] : []),
    // 개인 공간은 나 혼자라 팀원 · 권한 탭과 변동 기록 탭이 없어요 (주소에 tab=members 가 있어도 첫 탭으로 열려요)
    ...(personal ? [] : [{ key: 'members', label: isTravel ? '함께 가는 사람' : '팀원 · 권한' }]),
    ...(isTravel ? [] : [{ key: 'repos', label: 'GitHub 저장소' }]),
    ...(canManage && !personal ? [{ key: 'logs', label: '변동 기록' }] : []),
    { key: 'menus', label: '메뉴' },
    // 여행 팀은 GitHub 저장소·AI 기능(팀 클라우드 자료 요약)을 쓰지 않아요
    ...(isTravel ? [] : [{ key: 'ai', label: 'AI 기능' }]),
  ]
  const current = tabs.some((t) => t.key === params.get('tab')) ? params.get('tab') : tabs[0].key

  pageMenu = {
    title: personal ? '개인 공간 설정' : '팀 설정',
    items: [
      ...tabs.filter((t) => t.key !== current).map((t) => ({ key: `set-${t.key}`, label: `${t.label} 탭`, icon: 'settings', onSelect: () => setParams({ tab: t.key }, { replace: true }) })),
      { divider: true },
      { key: 'set-myteams', label: '내 팀 목록', icon: 'users', onSelect: () => navigate('/teams') },
    ],
  }

  return (
    <main className="page wide settings-desktop">
      <header className="team-header">
        <TeamAvatar name={team.name} imageUrl={team.imageUrl} size={56} />
        <div>
          <h1 className="title">{team.name}</h1>
          <p className="muted small">{personal ? '개인 공간 설정 · 나만 쓰는 공간' : `팀 설정 · 내 역할: ${roleLabel(team.role, isTravel)}`}</p>
        </div>
      </header>

      {failed && <div className="settings-failed">{failed}</div>}

      <SettingsTabs tabs={tabs} current={current} onPick={(key) => setParams({ tab: key }, { replace: true })} />

      <div className="settings-content">
        {personal && (params.get('tab') === 'invites' || params.get('tab') === 'requests') && (
          <p className="muted" role="status">개인 공간에는 초대할 수 없어요. 같이 하려면 새 팀을 만들어 주세요.</p>
        )}
        {current === 'trip' && <TripSettingsTab key={teamId} teamId={teamId} />}
        {current === 'info' && <TeamInfoTab key={teamId} teamId={teamId} />}
        {current === 'invites' && (
          <InvitesTab key={teamId} teamId={teamId} slug={team.slug} isLeader={team.role === 'LEADER'} onChanged={loadTeam} travel={isTravel}
            canManage={canManage} archivedAt={listed?.archivedAt} contractId={listed?.contractId} listed={!!listed} />
        )}
        {current === 'requests' && <JoinRequestsTab key={teamId} teamId={teamId} />}
        {current === 'members' && <MembersTab key={teamId} teamId={teamId} myUserId={user.id} onChanged={loadTeam} travel={isTravel} personal={personal} />}
        {current === 'logs' && <MemberLogsTab key={teamId} teamId={teamId} travel={isTravel} />}
        {current === 'repos' && <ReposTab key={teamId} teamId={teamId} canManage={canManage} myUserId={user.id} />}
        {current === 'menus' && <MenusTab key={teamId} teamId={teamId} travel={isTravel} personal={personal} />}
        {current === 'ai' && <AiSettingsTab key={teamId} teamId={teamId} />}
      </div>
    </main>
  )
}
