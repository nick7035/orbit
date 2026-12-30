import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import TeamAvatar from '../../components/TeamAvatar.jsx'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { visibleMenus } from '../../teamMenus.js'
import { openMarket } from '../../paths.js'
import { TripFacts, useTripSummary } from '../trip/TravelTeamEdit.jsx'
import PersonalSpaceButton from './PersonalSpaceButton.jsx'
import './team-pages.css'
import InviteJoinStrip from './InviteJoinStrip.jsx'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'

/**
 * 내 팀 목록 (/teams). 프로젝트 성격(템플릿)별로 묶어 템플릿 순서대로 보여 줘요.
 * 팀 정보 수정은 팀 설정 → 팀 정보 탭에서 해요.
 */
export default function MyTeamsPage() {
  // 계정이 바뀌면 앞 사람의 팀이 남지 않게 새로 만들어요
  return <MyTeams key={useLoginUser()?.id} />
}

function MyTeams() {
  const goTo = useNavigate()
  usePageMenu(() => ({ title: '내 팀', items: [{ key: 'teams-new', label: '새 팀 만들기', icon: 'plus', onSelect: () => goTo('/teams/new') }] }))
  const user = useLoginUser()
  const userId = user?.id
  const [teams, setTeams] = useState(null)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [showArchived, setShowArchived] = useState(false)
  const [templates, setTemplates] = useState([])

  // 성격별 묶음 순서 (조별 과제 → 개발 → … 템플릿 sort_order). 못 불러와도 이름순으로 묶어요
  useEffect(() => {
    api('/api/templates').then(setTemplates).catch(() => setTemplates([]))
  }, [])

  const load = useCallback(() => {
    if (!userId) return
    api('/api/teams').then((list) => { setTeams(list); setError('') }).catch((e) => setError(e.message))
  }, [userId])

  useEffect(load, [load])

  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>내 팀 관리</h2>
          <p className="muted">로그인하면 내가 속한 팀이 보여요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent('/teams')}`}>
            로그인
          </Link>
        </section>
      </main>
    )
  }

  const active = (teams ?? []).filter((t) => !t.archivedAt)
  // 맡은 외주([외주] 팀)는 성격별 묶음과 따로 한곳에. 맡긴 외주는 마켓에서 봐요
  const groups = groupByTemplate(active.filter((t) => !t.contractId), templates)
  const contractTeams = active.filter((t) => t.contractId)
  const archived = (teams ?? []).filter((t) => t.archivedAt)

  const done = (text) => {
    setMessage(text)
    setError('')
    load()
    notifyTeamsChanged()
  }

  return (
    <main className="page wide tp">
      <header className="tp-head">
        <div>
          <h1>
            내 팀 관리 <span className="pill num">{active.length}</span>
          </h1>
          <p className="muted">참여 중인 팀을 프로젝트 성격별로 모아 봐요. 팀 정보는 팀 설정에서 바꿔요.</p>
        </div>
        <Link className="btn btn-primary" to="/teams/new">
          <Icon name="plus" size={15} /> 새 팀 만들기
        </Link>
      </header>

      {message && <p className="ok-banner" style={{ marginBottom: 14 }}>{message}</p>}
      {error && <p className="error-banner" style={{ marginBottom: 14 }}>{error}</p>}

      {teams === null && !error && <p className="muted">팀 목록을 불러오는 중…</p>}
      {teams?.length === 0 && (
        <section className="sheet empty-state">
          <p className="muted">아직 참여 중인 팀이 없어요.</p>
          <div className="row center">
            <Link className="btn btn-primary" to="/teams/new">첫 팀 만들기</Link>
            <PersonalSpaceButton onError={(e) => setError(e.message)} />
          </div>
        </section>
      )}

      {groups.map((g) => (
        <section key={g.key} className="tp-group" aria-labelledby={`tp-group-${g.key}`}>
          <h2 id={`tp-group-${g.key}`} className="tp-group-title">
            {g.name} <span className="num">{g.teams.length}</span>
          </h2>
          <div className="tp-team-list">
            {g.teams.map((t) => (
              <TeamCard key={t.id} team={t} onDone={done} onError={(e) => setError(e.message)} />
            ))}
          </div>
        </section>
      ))}

      {contractTeams.length > 0 && (
        <section className="tp-group" aria-labelledby="tp-group-contract">
          <h2 id="tp-group-contract" className="tp-group-title">
            외주 프로젝트 <span className="num">{contractTeams.length}</span>
          </h2>
          <div className="tp-team-list">
            {contractTeams.map((t) => (
              <TeamCard key={t.id} team={t} onDone={done} onError={(e) => setError(e.message)} />
            ))}
          </div>
        </section>
      )}

      {archived.length > 0 && (
        <section className="tp-archived">
          <button type="button" className="btn btn-ghost btn-sm" onClick={() => setShowArchived((v) => !v)} aria-expanded={showArchived}>
            {showArchived ? '▾' : '▸'} 지난 외주·보관한 팀 <span className="num">{archived.length}</span>
          </button>
          <p className="muted small">외주가 끝나면 그 팀 공간은 지우지 않고 여기로 옮겨요. 할 일·회의록·자료는 그대로 볼 수 있어요.</p>
          {showArchived && (
            <div className="tp-team-list">
              {archived.map((t) => (
                <TeamCard key={t.id} team={t} onDone={done} onError={(e) => setError(e.message)} />
              ))}
            </div>
          )}
        </section>
      )}

      <InviteJoinStrip />
    </main>
  )
}

function TeamCard({ team, onDone, onError }) {
  const navigate = useNavigate()
  const menus = visibleMenus(team)
  const entry = menus.find((m) => m.key === 'board') ?? menus[0]
  const isLeader = team.myRole === 'LEADER'
  const roleClass = isLeader ? 'role-leader' : team.myRole === 'MANAGER' ? 'role-manager' : 'role-member'
  const dialog = useAsk()
  // 여행 팀은 카드에 여행 정보를 보여 줘요 (여행지·여행 날짜)
  const travel = team.template === 'TRAVEL'
  const [trip] = useTripSummary(team.id, travel)

  const remove = async () => {
    // 다른 팀원이 있으면 모두의 자료가 한 번에 사라져서 지울 수 없어요 (서버도 막아요). 대신 보관을 권해요
    if (team.memberCount > 1) {
      const others = `다른 팀원 ${team.memberCount - 1}명이 함께 쓰고 있어서 지울 수 없어요.`
      if (team.archivedAt) {
        await dialog.confirm({
          title: `"${team.name}" 팀은 아직 삭제할 수 없어요`,
          description: `${others} 지금은 보관된 상태라 그대로 두어도 돼요. 꼭 지우려면 팀원이 모두 나간 뒤에 할 수 있어요.`,
          confirmText: '확인',
          cancelText: '닫기',
        })
        return
      }
      const archive = await dialog.confirm({
        title: '삭제하는 대신 보관할까요?',
        description: `${others} 보관하면 목록에서 치워지고 자료는 그대로 남아서, 언제든 다시 꺼낼 수 있어요. 꼭 지우려면 팀원이 모두 나간 뒤에 할 수 있어요.`,
        confirmText: '보관하기',
      })
      if (archive) toggleArchive()
      return
    }
    const typed = await dialog.ask({
      title: `"${team.name}" 팀을 삭제할까요?`,
      description: '보드·대화·파일이 모두 지워지고 되돌릴 수 없어요. 나중에 다시 볼 수도 있다면 삭제 대신 보관해 주세요.',
      label: '확인을 위해 팀 이름을 똑같이 적어 주세요',
      placeholder: team.name,
      match: team.name,
      maxLength: 100,
      confirmText: '삭제',
      danger: true,
    })
    if (typed == null) return
    api(`/api/teams/${team.id}`, { method: 'DELETE' })
      .then(() => onDone(`"${team.name}" 팀을 삭제했어요.`))
      .catch(onError)
  }

  const toggleArchive = () => {
    const path = team.archivedAt ? 'unarchive' : 'archive'
    api(`/api/teams/${team.id}/${path}`, { method: 'POST' })
      .then(() => onDone(team.archivedAt ? `"${team.name}" 팀을 다시 꺼냈어요.` : `"${team.name}" 팀을 보관했어요. 아래 '지난 외주·보관한 팀' 에서 볼 수 있어요.`))
      .catch(onError)
  }

  return (
    <article className="sheet tp-team" ref={menuScope(() => ({
      title: team.name,
      items: [
        ...menus.slice(0, 6).map((m) => ({ key: `team-${m.key}`, label: `${m.label} 열기`, icon: 'arrowRight', onSelect: () => navigate(`/teams/${team.id}/${m.key}`) })),
        { divider: true },
        { key: 'team-settings', label: '팀 설정', icon: 'settings', onSelect: () => navigate(`/teams/${team.id}/settings?tab=members`) },
        // 개인 공간과 보관한 팀에는 초대할 수 없어요
        !team.personal && !team.archivedAt && { key: 'team-invite', label: '팀원 초대', icon: 'users', onSelect: () => navigate(`/teams/${team.id}/settings?tab=invites`) },
        // 개인 공간에는 팀 정보 탭이 없어요
        isLeader && !team.personal && { key: 'team-edit', label: '팀 정보 수정', icon: 'edit', onSelect: () => navigate(`/teams/${team.id}/settings?tab=info`) },
        // 개인 공간은 지울 수 없어요
        isLeader && !team.personal && { key: 'team-del', label: '팀 삭제', icon: 'trash', danger: true, onSelect: remove },
      ],
    }))}>
      <div className="tp-team-main">
        <TeamAvatar name={team.name} imageUrl={team.imageUrl} size={46} />
        <div className="tp-team-info">
          <div className="tp-team-title">
            <h2>{team.name}</h2>
            {team.personal ? <span className="pill accent">나만 쓰는 공간</span> : (
              <>
                <span className={`badge ${roleClass}`}>
                  {isLeader ? (travel ? '리더' : '팀장') : team.myRole === 'MANAGER' ? '관리자' : '팀원'}
                </span>
                <span className="pill accent">{team.templateName ?? team.template}</span>
              </>
            )}
            {team.archivedAt && <span className="pill">보관됨</span>}
          </div>
          {team.projectName && <p className="tp-team-project">{team.projectName}</p>}
          {team.intro && <p className="muted small" style={{ margin: 0 }}>{team.intro}</p>}
          <dl className="tp-meta">
            <div><dt>팀원</dt><dd className="num">{team.memberCount}명</dd></div>
            {travel ? <TripFacts info={trip} /> : (
              <>
                <div><dt>보드 칸</dt><dd className="num">{team.columnCount}개</dd></div>
                <div><dt>최종 마감</dt><dd className="num">{team.finalDeadline ?? '미설정'}</dd></div>
              </>
            )}
          </dl>
        </div>

        <div className="tp-team-actions">
          {entry && (
            <Link className="btn btn-primary btn-sm" to={`/teams/${team.id}/${entry.key}`}>
              {entry.label} 열기
            </Link>
          )}
          <Link className="btn btn-secondary btn-sm" to={`/teams/${team.id}/settings?tab=members`}>팀 설정</Link>
          {team.contractId && (
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => openMarket(`/contracts/${team.contractId}`)}>
              외주 화면
            </button>
          )}
          {/* 개인 공간은 보관할 수 없어요 */}
          {isLeader && !team.personal && (
            <button type="button" className="btn btn-ghost btn-sm" onClick={toggleArchive}>
              {team.archivedAt ? '다시 꺼내기' : '보관'}
            </button>
          )}
          {isLeader && !team.personal && (
            <button type="button" className="btn btn-danger btn-sm" onClick={remove}>
              삭제
            </button>
          )}
        </div>
      </div>

      {dialog.node}
    </article>
  )
}

const PERSONAL = 'PERSONAL'
/** 템플릿(프로젝트 성격)별로 묶기. 순서는 템플릿 sort_order, 모르는 템플릿은 뒤에 이름순 */
function groupByTemplate(teams, templates) {
  const order = new Map([[PERSONAL, -1], ...templates.map((t) => [t.code, t.sortOrder])])
  const groups = new Map()
  for (const t of teams) {
    // 개인 공간은 어떤 템플릿으로 만들었든 따로, 맨 위에
    const key = t.personal ? PERSONAL : t.template ?? 'ETC'
    if (!groups.has(key)) groups.set(key, { key, name: t.personal ? '개인 공간' : t.templateName ?? key, teams: [] })
    groups.get(key).teams.push(t)
  }
  return [...groups.values()].sort((a, b) =>
    (order.get(a.key) ?? Number.MAX_SAFE_INTEGER) - (order.get(b.key) ?? Number.MAX_SAFE_INTEGER)
    || a.name.localeCompare(b.name, 'ko'))
}
