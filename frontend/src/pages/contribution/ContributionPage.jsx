import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useParams, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import { kstDayKey, kstParts } from '../../format.js'
import Avatar from '../../components/Avatar.jsx'
import { usePresence } from '../../features/presence/presence.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import WriteDialog from './WriteDialog.jsx'
import './contribution.css'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'

/**
 * 기여도 (/teams/:teamId/contribution)
 * "몇 번 했나"가 아니라 "실제로 해낸 일"을 보여 줘요: 업무 완료(승인된 카드) · 업무 생성 · 파일 기여(승인된 첨부) · 업무 검증 · 회의 참석 · 코드 커밋.
 * 팀 점수 요약 → 팀원별 기여(막대/표, 누르면 상세) → 주차별 점수.
 * 점수표(1건당 점수)는 서버가 줘요. 여기서는 숫자를 정하지 않아요.
 * 그래프 색은 항목마다 하나로 고정이고, 표에도 같은 숫자가 있어요.
 */
const PERIODS = [
  { days: 7, label: '최근 7일' },
  { days: 28, label: '최근 4주' },
  { days: 0, label: '전체' },
]
/**
 * 항목: 건수 키(members[]) · 점수 키(points·weights) · 활동 종류(상세 목록).
 * 색은 순서대로 고정 (색약 구분 검사를 통과한 순서예요)
 */
const PARTS = [
  { key: 'tasksDone', part: 'taskDone', kind: 'TASK_DONE', label: '업무 완료', color: '#2a78d6' },
  { key: 'tasksCreated', part: 'taskCreated', kind: 'TASK_CREATED', label: '업무 생성', color: '#eb6834' },
  { key: 'files', part: 'file', kind: 'FILE', label: '파일 기여', color: '#1baf7a' },
  { key: 'reviews', part: 'review', kind: 'REVIEW', label: '업무 검증', color: '#eda100' },
  { key: 'meetings', part: 'meeting', kind: 'MEETING', label: '회의 참석', color: '#8a5cd6' },
  { key: 'commits', part: 'code', kind: 'CODE', label: '코드 커밋', color: '#d4487f' },
]
const PART_BY_KIND = Object.fromEntries(PARTS.map((p) => [p.kind, p]))

export default function ContributionPage() {
  const { teamId } = useParams()
  const user = useLoginUser()
  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>기여도</h2>
          <p className="muted">로그인한 팀원만 볼 수 있어요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent(`/teams/${teamId}/contribution`)}`}>로그인</Link>
        </section>
      </main>
    )
  }
  // 다른 탭에서 계정을 바꾸면 앞 계정의 화면 상태를 버리고 새로 그려요
  return <Contribution key={`${user.id}-${teamId}`} teamId={teamId} />
}

function Contribution({ teamId }) {
  const statusOf = usePresence(teamId)
  const [days, setDays] = useState(28) // 고른 기간
  const [data, setData] = useState(null)
  const [shownDays, setShownDays] = useState(28) // 지금 보이는 숫자의 기간 (새 기간을 못 받으면 고른 것과 달라요)
  const [again, setAgain] = useState(0) // 다시 시도
  const [error, setError] = useState('')
  const [tip, setTip] = useState(null) // { x, y, title, rows: [[label, value, color?]] }
  const [openMember, setOpenMember] = useState(null) // 상세를 연 팀원 id
  const [view, setView] = useState('bar') // 팀원별 기여: 막대 | 표
  const [showRules, setShowRules] = useState(false)
  const [showExport, setShowExport] = useState(false)
  const [showWrite, setShowWrite] = useState(false)

  useEffect(() => {
    let alive = true
    setError('')
    api(`/api/teams/${teamId}/contribution?days=${days}`)
      .then((d) => alive && (setData(d), setShownDays(days), setError('')))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, days, again])
  const retry = <button type="button" className="link-button" onClick={() => setAgain((n) => n + 1)}>다시 시도</button>

  const navigate = useNavigate()
  usePageMenu(() => (data ? {
    title: '기여도',
    items: [
      ...PERIODS.filter((p) => p.days !== days).map((p) => ({ key: `cg-${p.days}`, label: `${p.label} 보기`, icon: 'calendar', onSelect: () => setDays(p.days) })),
      { divider: true },
      { key: 'cg-view', label: view === 'bar' ? '표로 보기' : '막대로 보기', icon: view === 'bar' ? 'grid' : 'chart', onSelect: () => setView(view === 'bar' ? 'table' : 'bar') },
      { key: 'cg-rules', label: '점수 기준', icon: 'note', onSelect: () => setShowRules(true) },
      { key: 'cg-write', label: '내가 한 일 글로 정리', icon: 'edit', onSelect: () => setShowWrite(true) },
      { key: 'cg-export', label: '내보내기 (CSV · PDF)', icon: 'download', onSelect: () => setShowExport(true) },
      { key: 'cg-board', label: '할 일 보드', icon: 'board', onSelect: () => navigate(`/teams/${teamId}/board`) },
    ],
  } : null))

  if (!data) {
    return <main className="page">{error ? <p className="error-banner" role="alert">기여도를 불러오지 못했어요. {error} {retry}</p> : <p className="muted">불러오는 중…</p>}</main>
  }
  // 화면만 새 버전이고 서버(백엔드)가 예전 버전이면 항목별 점수(points)가 없어요.
  // 그대로 그리면 화면 전체가 하얗게 멈춰서, 서버를 다시 켜 달라고 알려 줘요
  if (!isCurrentShape(data)) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>기여도</h2>
          <p className="muted">서버가 예전 버전이라 새 기여도를 보여 줄 수 없어요.<br />최신 develop 을 받은 뒤 서버(백엔드)를 다시 켜 주세요. (예: 2_서버 실행.bat)</p>
        </section>
      </main>
    )
  }

  const { members, weights } = data
  const total = members.reduce((s, m) => s + m.score, 0)
  const periodText = data.period.from ? `${data.period.from.replaceAll('-', '.')} ~ 오늘` : '팀을 만든 날부터 오늘까지'
  const showTip = (e, title, rows) => {
    // 키보드 포커스에는 마우스 위치가 없어서 막대 가운데를 써요
    const box = e.type === 'focus' ? e.currentTarget.getBoundingClientRect() : null
    setTip({ x: box ? box.left + box.width / 2 : e.clientX, y: box ? box.top + box.height / 2 : e.clientY, title, rows })
  }
  const hideTip = () => setTip(null)
  const openDetail = (userId) => {
    setTip(null)
    setOpenMember(userId)
  }

  return (
    <main className="cg-page">
      <header className="cg-head">
        <div>
          <h1>기여도</h1>
          <p>{periodText} · 승인된 업무와 첨부 파일, 검토 기록으로 계산해요</p>
        </div>
        <div className="cg-head-side">
          <div className="seg" role="tablist" aria-label="기간">
            {PERIODS.map((p) => (
              <button key={p.days} type="button" role="tab" className="seg-btn" aria-selected={days === p.days}
                onClick={() => setDays(p.days)}>{p.label}</button>
            ))}
          </div>
          <button type="button" className="btn btn-surface btn-sm" onClick={() => setShowWrite(true)}>
            <Icon name="edit" size={14} /> 내가 한 일 글로 정리
          </button>
          <button type="button" className="btn btn-surface btn-sm" onClick={() => setShowRules(true)}>
            <Icon name="note" size={14} /> 점수 기준
          </button>
          <button type="button" className="btn btn-surface btn-sm" onClick={() => setShowExport(true)}>
            <Icon name="download" size={14} /> 내보내기
          </button>
          <Link className="btn btn-surface btn-sm" to={`/teams/${teamId}/board`}>
            <Icon name="board" size={14} /> 할 일 보드
          </Link>
        </div>
      </header>

      {error && <p className="error-banner" role="alert">새로 불러오지 못해서 이전 내용을 보여 줘요: {error} {retry}</p>}

      <TeamSummary members={members} total={total} fileReady={data.fileReviewReady} previous={data.previous}
        prevLabel={prevLabel(shownDays)} />

      <div className="cg-split">
      <Sheet title="팀원별 기여" count={members.length}
        note={view === 'bar' ? '점수 높은 순 · 이름이나 막대를 누르면 활동 내역이 보여요' : '항목마다 건수와 점수 · 이름을 누르면 활동 내역이 보여요'}
        side={(
          <div className="seg cg-view-tabs" role="tablist" aria-label="보기">
            {[['bar', '막대'], ['table', '표']].map(([key, label]) => (
              <button key={key} type="button" role="tab" className="seg-btn" aria-selected={view === key}
                onClick={() => setView(key)}>{label}</button>
            ))}
          </div>
        )}>
        {view === 'bar'
          ? <MemberList members={members} statusOf={statusOf} onTip={showTip} onLeave={hideTip} onOpen={openDetail} />
          : <DetailTable members={members} statusOf={statusOf} onOpen={openDetail} />}
      </Sheet>

      <Sheet title="주차별 점수" note="최근 8주 · 기간 선택과 상관없이 늘 8주예요"
        side={(
          <ul className="cg-legend">
            <li><i style={{ background: 'var(--cg-me)' }} />나</li>
            <li><i style={{ background: 'var(--cg-others)' }} />다른 팀원</li>
          </ul>
        )}>
        <WeekChart weeks={data.weeks} members={members} onTip={showTip} onLeave={hideTip} />
      </Sheet>
      </div>

      {showRules && (
        <Modal title="점수는 이렇게 계산해요" onClose={() => setShowRules(false)} width={600}>
          <div className="cg-rules-box">
            <ul className="cg-rules">
              <li><i style={{ background: PARTS[0].color }} /><b>업무 완료 {weights.taskDone}점</b> 담당자가 있는 카드가 승인되어 완료되면 담당자에게. 다시 열리면 빠져요.</li>
              <li><i style={{ background: PARTS[1].color }} /><b>업무 생성 {weights.taskCreated}점</b> 카드를 만든 사람에게. 지운 카드는 빠지고, 한 사람이 하루에 {weights.taskCreatedDailyCap}점까지만 받아요.</li>
              <li><i style={{ background: PARTS[2].color }} /><b>파일 기여 {weights.file}점</b> 올리기만 해서는 0점. 업무를 제출할 때 첨부한 파일이 그 업무와 함께 승인되면 올린 사람에게, 파일 하나에 한 번 (새 버전·이름 바꾸기는 다시 안 줘요). 업무가 다시 열리면 빠져요.</li>
              <li><i style={{ background: PARTS[3].color }} /><b>업무 검증 {weights.review}점</b> 다른 사람이 제출한 업무를 승인한 사람에게. 본인 카드를 승인했으면 0점이에요.</li>
              <li><i style={{ background: PARTS[4].color }} /><b>회의 참석 {weights.meeting}점</b> 끝난 회의에 10분 넘게 있었으면, 회의 하나에 한 번. 들어왔다 바로 나간 건 빼요.</li>
              <li><i style={{ background: PARTS[5].color }} /><b>코드 커밋 {weights.code}점</b> 팀 저장소에 커밋했거나 실시간 코딩으로 함께 고친 커밋마다. 한 사람이 하루에 {weights.codeDailyCap}점까지, 머지 커밋은 빼요.</li>
            </ul>
            <p>
              점수는 따로 쌓아 두지 않고 볼 때마다 실제 기록에서 다시 계산해서, 같은 일이 두 번 잡히지 않고 승인이 취소되면 저절로 빠져요.
              기간은 일이 일어난 날로 나눠요 (완료·검증·파일은 승인한 날, 생성은 만든 날, 회의는 시작한 날, 커밋은 커밋한 날). 대화와 AI 회의록은 점수에 넣지 않아요.
              ▲▼ 는 바로 앞 같은 길이 기간(최근 7일이면 그 전 7일)과 비교한 점수예요. 기한 준수는 기한이 있던 완료 카드 중 기한 안에 제출한 비율로, 보여 주기만 하고 점수에는 넣지 않아요.
              누가 더 애썼는지 가볍게 보려는 참고용이에요.
            </p>
          </div>
        </Modal>
      )}

      {showWrite && <WriteDialog teamId={teamId} teamName={data.team.name} days={shownDays} periodText={periodText} onClose={() => setShowWrite(false)} />}

      {showExport && <ExportDialog data={data} periodText={periodText} onClose={() => setShowExport(false)} />}

      {openMember != null && (
        <MemberDetail teamId={teamId} userId={openMember} days={shownDays} periodText={periodText}
          onClose={() => setOpenMember(null)} />
      )}

      {tip && <Tip tip={tip} />}
    </main>
  )
}

/** 가리킨 곳 오른쪽 아래에 뜨는 숫자. 화면 끝이면 반대쪽으로 뒤집고, 잘리지 않게 안쪽에 둬요 */
function Tip({ tip }) {
  const ref = useRef(null)
  useLayoutEffect(() => {
    const el = ref.current
    const { offsetWidth: w, offsetHeight: h } = el
    const [vw, vh] = [document.documentElement.clientWidth, window.innerHeight]
    const x = tip.x + 14 + w > vw - 8 ? tip.x - 14 - w : tip.x + 14
    el.style.left = `${Math.max(8, Math.min(x, vw - w - 8))}px`
    el.style.top = `${Math.max(8, Math.min(tip.y + 14, vh - h - 8))}px`
  }, [tip])
  return (
    <div className="cg-tip" role="tooltip" ref={ref}>
      <b>{tip.title}</b>
      {tip.rows.map(([label, value, color], i) => (
        <span key={`${i}-${label}`}>{color && <i style={{ background: color }} />}{label}<em>{value}</em></span>
      ))}
    </div>
  )
}

/** 지금 서버가 주는 모양인지 (항목별 점수·점수표가 있어야 해요) */
function isCurrentShape(data) {
  return Boolean(data?.weights && 'meeting' in data.weights && 'code' in data.weights && Array.isArray(data.members)
    && data.members.every((m) => m.points && typeof m.points === 'object'))
}

function Sheet({ title, count, note, side, children, className = '' }) {
  return (
    <section className={`cg-sheet ${className}`}>
      <header className="cg-sheet-head">
        <h2>{title}{count != null && <span className="num">{count}</span>}</h2>
        {side}
        {note && <p className="cg-sheet-note">{note}</p>}
      </header>
      {children}
    </section>
  )
}

/** 팀 활동: 항목별 합계(건수·점수·최다 팀원) + 팀 점수가 어디서 왔는지(한 줄 막대) */
function TeamSummary({ members, total, fileReady, previous, prevLabel: label }) {
  const parts = PARTS.map((p) => {
    const count = members.reduce((s, m) => s + m[p.key], 0)
    const points = members.reduce((s, m) => s + m.points[p.part], 0)
    const best = [...members].sort((a, b) => b.points[p.part] - a.points[p.part] || b[p.key] - a[p.key])[0]
    return { ...p, count, points, best }
  })
  const due = members.reduce((s, m) => s + (m.dueDone ?? 0), 0)
  const kept = members.reduce((s, m) => s + (m.onTime ?? 0), 0)
  return (
    <section className="cg-sheet cg-summary">
      <div className="cg-stats" aria-label="항목별 팀 합계">
        {parts.map((p) => (
          <div key={p.key} className="cg-stat">
            <span className="cg-stat-label"><i style={{ background: p.color }} />{p.label}</span>
            <span className="cg-stat-value">
              <span className="num">{p.count}</span><small>건</small>
              <span className="cg-stat-points">{p.points}점</span>
              {previous && <Delta now={p.points} before={previous.points[p.part]} title={`${label} ${previous.points[p.part]}점`} />}
            </span>
            <span className="cg-stat-foot">
              {p.part === 'file' && !fileReady
                ? '파일 기록 준비 전이에요'
                : p.count > 0 && p.best && p.best[p.key] > 0
                  ? <>최다 <b>{p.best.name}</b> <span className="num">{p.best.points[p.part]}점</span></>
                  : '아직 없어요'}
            </span>
            {p.part === 'taskDone' && due > 0 && (
              <span className="cg-stat-foot" title="기한이 있던 완료 카드 중 기한 안에 제출한 카드">
                기한 준수 <b className="num">{kept}/{due}</b> <span className="num">({pct(kept, due)}%)</span>
              </span>
            )}
          </div>
        ))}
      </div>
      <div className="cg-mix">
        <div className="cg-mix-head">
          <span>
            팀 점수 <b className="num">{total}점</b>
            {previous && <> <Delta now={total} before={previous.total} title={`${label} ${previous.total}점`} />
              <span className="cg-prev-note">{label} {previous.total}점</span></>}
          </span>
          <span className="cg-mix-note">항목별 점수 비율</span>
        </div>
        {total > 0 ? (
          <>
            <span className="cg-mix-bar" role="img"
              aria-label={parts.map((p) => `${p.label} ${pct(p.points, total)}%`).join(', ')}>
              {parts.map((p) => p.points > 0 && <span key={p.key} style={{ flexGrow: p.points, background: p.color }} />)}
            </span>
            <ul className="cg-legend">
              {parts.map((p) => (
                <li key={p.key}>
                  <i style={{ background: p.color }} />{p.label}
                  <span className="num">{p.count}건</span>
                  <b className="num">{p.points}점</b>
                  <span className="num">{pct(p.points, total)}%</span>
                </li>
              ))}
            </ul>
          </>
        ) : (
          <p className="cg-empty">이 기간에는 아직 점수가 된 활동이 없어요.</p>
        )}
      </div>
    </section>
  )
}

/** 팀원별 기여: 순위 · 이름 · 항목별 누적 막대 · 점수 · 비중 (한 줄에 한 사람). 누르면 상세 */
function MemberList({ members, statusOf, onTip, onLeave, onOpen }) {
  const max = Math.max(1, ...members.map((m) => m.score))
  if (members.every((m) => m.score === 0)) return <p className="cg-empty">이 기간에는 아직 점수가 된 활동이 없어요.</p>
  return (
    <ol className="cg-members">
      {members.map((m, i) => {
        const rows = PARTS.map((p) => [p.label, `${m[p.key]}건 · ${m.points[p.part]}점`, p.color])
        if (m.dueDone > 0) rows.push(['기한 준수', `${m.onTime}/${m.dueDone} (${pct(m.onTime, m.dueDone)}%)`])
        if (m.prevScore != null) rows.push(['앞 기간', `${m.prevScore}점`])
        const title = `${m.name} · ${m.score}점`
        return (
          <li key={m.userId} className={m.me ? 'me' : ''} tabIndex={0} role="button" data-user-name={m.me ? undefined : m.name} data-user-id={m.me ? undefined : m.userId}
            ref={menuScope(() => ({ title: m.name, items: [{ key: 'cg-detail', label: '활동 내역 보기', icon: 'history', onSelect: () => onOpen(m.userId) }] }))}
            aria-label={`${i + 1}위 ${title}, 팀의 ${m.share}%. ${rows.map(([label, value]) => `${label} ${value}`).join(', ')}. 눌러서 활동 내역 보기`}
            onClick={() => onOpen(m.userId)}
            onKeyDown={(e) => (e.key === 'Enter' || e.key === ' ') && (e.preventDefault(), onOpen(m.userId))}
            onMouseMove={(e) => onTip(e, title, rows)} onMouseLeave={onLeave}
            onFocus={(e) => onTip(e, title, rows)} onBlur={onLeave}>
            <span className="cg-rank num">{m.score > 0 ? i + 1 : '–'}</span>
            <span className="cg-who">
              <Avatar user={{ id: m.userId, name: m.name }} size="sm" status={statusOf(m.userId)} />
              <span className="cg-who-name">{m.name}</span>
              {m.me && <span className="cg-me">나</span>}
            </span>
            <span className="cg-track" aria-hidden="true">
              <span className="cg-fill" style={{ width: `${(m.score / max) * 100}%` }}>
                {PARTS.map((p) => m.points[p.part] > 0 && <span key={p.key} style={{ flexGrow: m.points[p.part], background: p.color }} />)}
              </span>
            </span>
            <span className="cg-score num">
              {m.score}<small>점</small>
              {m.prevScore != null && <Delta now={m.score} before={m.prevScore} title={`앞 기간 ${m.prevScore}점`} />}
            </span>
            <span className="cg-share num">{m.share}%</span>
          </li>
        )
      })}
    </ol>
  )
}

/** 팀원 상세: 항목별 건수·점수·총점 + 활동 목록 (날짜·종류·내용·점수·바로가기) */
function MemberDetail({ teamId, userId, days, periodText, onClose }) {
  const [detail, setDetail] = useState(null)
  const [error, setError] = useState('')
  const [filter, setFilter] = useState('ALL')
  const [fileView, setFileView] = useState(null) // { id, name }: 창 안에서 보고 있는 파일
  const [fileLinks, setFileLinks] = useState(null)

  useEffect(() => {
    let alive = true
    api(`/api/teams/${teamId}/contribution/members/${userId}?days=${days}`)
      .then((d) => alive && setDetail(d))
      .catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, userId, days])

  const list = detail ? detail.activities.filter((a) => filter === 'ALL' || a.kind === filter) : []
  const title = detail ? `${detail.name}${detail.me ? ' (나)' : ''}의 기여` : '기여 내역'
  // 파일을 누르면 페이지를 떠나지 않고 이 창 안에서 내용을 보여 줘요 (← 로 목록으로 돌아가요)
  if (fileView) {
    return (
      <Modal title={fileView.name} onClose={onClose} width={860}
        footer={(
          <>
            {fileLinks?.downloadUrl && (
              <a className="btn btn-ghost btn-sm cg-pv-download" href={fileLinks.downloadUrl} download>
                <Icon name="download" size={14} /> 내려받기
              </a>
            )}
            <button type="button" className="btn btn-surface" onClick={() => (setFileView(null), setFileLinks(null))}>
              <Icon name="arrowLeft" size={14} /> 활동 목록
            </button>
          </>
        )}>
        <div className="cg-pv">
          <p className="cg-detail-period">{title} · 파일 기여</p>
          <FileContent fileId={fileView.id} name={fileView.name} onLinks={setFileLinks} />
        </div>
      </Modal>
    )
  }
  return (
    <Modal title={title} onClose={onClose} width={720}>
      {error && <p className="error-banner" role="alert">{error}</p>}
      {!detail && !error && <p className="muted">불러오는 중…</p>}
      {detail && (
        <div className="cg-detail">
          <p className="cg-detail-period">
            {periodText} · 총 <b className="num">{detail.score}점</b> · 팀의 <span className="num">{detail.share}%</span>
            {detail.dueDone > 0 && <> · 기한 준수 <b className="num">{detail.onTime}/{detail.dueDone}</b> <span className="num">({pct(detail.onTime, detail.dueDone)}%)</span></>}
          </p>
          <div className="cg-detail-parts">
            {PARTS.map((p) => (
              <button key={p.key} type="button" className="cg-detail-part" aria-pressed={filter === p.kind}
                onClick={() => setFilter(filter === p.kind ? 'ALL' : p.kind)}>
                <span className="cg-stat-label"><i style={{ background: p.color }} />{p.label}</span>
                <span className="num"><b>{detail.counts[p.part]}</b>건 · <b>{detail.points[p.part]}</b>점</span>
              </button>
            ))}
          </div>
          {list.length === 0 ? (
            <p className="cg-empty">{filter === 'ALL' ? '이 기간에는 활동이 없어요.' : '이 항목의 활동이 없어요.'}</p>
          ) : (
            <ul className="cg-acts">
              {list.map((a, i) => (
                <Activity key={`${a.kind}-${a.taskId ?? ''}-${a.fileId ?? ''}-${a.refId ?? i}-${a.at}`} a={a} teamId={teamId} onNavigate={onClose}
                  onOpenFile={() => setFileView({ id: a.fileId, name: a.fileName })} />
              ))}
            </ul>
          )}
          {detail.truncated && <p className="muted small">최근 200개까지만 보여 줘요.</p>}
        </div>
      )}
    </Modal>
  )
}

function Activity({ a, teamId, onNavigate, onOpenFile }) {
  const p = PART_BY_KIND[a.kind]
  const task = a.taskId != null && (
    <Link className="cg-act-link" to={`/teams/${teamId}/board?task=${a.taskId}`} onClick={onNavigate}>
      <span className="num">#{a.taskNumber}</span> {a.taskTitle}
    </Link>
  )
  const file = a.fileId != null && (
    <button type="button" className="cg-act-link cg-act-file" onClick={onOpenFile} title="눌러서 내용 보기">
      <Icon name="file" size={13} /> {a.fileName}
    </button>
  )
  return (
    <li className="cg-act">
      <time className="cg-act-date num" dateTime={a.at}>{shortDate(a.at)}</time>
      <span className="cg-act-kind"><i style={{ background: p.color }} />{p.label}</span>
      <span className="cg-act-body">
        {a.kind === 'FILE' ? <>{file}{task && <span className="cg-act-sub">관련 {task}</span>}</>
          : a.kind === 'MEETING' ? (
            <Link className="cg-act-link" to={`/teams/${teamId}/meeting`} onClick={onNavigate}>
              <Icon name="video" size={13} /> {a.refTitle}
            </Link>
          ) : a.kind === 'CODE' ? (
            <>
              <span className="cg-act-link cg-act-commit"><Icon name="commit" size={13} /> {a.refTitle}</span>
              {task && <span className="cg-act-sub">관련 {task}</span>}
            </>
          ) : task}
        {a.kind === 'REVIEW' && a.counterpartName && <span className="cg-act-sub">담당 {a.counterpartName}</span>}
        {a.onTime === true && <span className="cg-due ok">기한 안</span>}
        {a.onTime === false && <span className="cg-due late">기한 지남</span>}
        {a.note && <span className="cg-act-note">{a.note}</span>}
      </span>
      <span className={`cg-act-points num${a.points === 0 ? ' zero' : ''}`}>{a.points > 0 ? `+${a.points}` : 0}점</span>
    </li>
  )
}

const PREVIEW_TEXT_LIMIT = 200_000

/** 파일 내용만 보여 줘요 (팀원 상세에서 파일을 누르면). 내려받기 주소는 onLinks 로 알려 줘요 */
function FileContent({ fileId, name, onLinks }) {
  const [detail, setDetail] = useState(null)
  const [links, setLinks] = useState(null)
  const [text, setText] = useState(null)
  const [loadError, setLoadError] = useState('')
  const onLinksRef = useRef(onLinks)
  onLinksRef.current = onLinks

  useEffect(() => {
    let stopped = false
    let timer = null
    let tries = 0
    const load = (d) => api(`/api/files/${fileId}/links`).then(async (l) => {
      if (stopped) return
      setLinks(l)
      onLinksRef.current?.(l)
      // 문서(PPT·워드·엑셀)는 서버가 PDF 로 바꾸는 동안 잠시 뒤 다시 물어봐요
      if (l.previewStatus === 'PENDING') {
        // 100초가 넘으면 그만 기다리고 내려받기를 권해요. 다시 물을 때 난 오류도 화면에 보여요
        if (++tries >= 40) throw new Error('미리보기를 만드는 데 너무 오래 걸려요. 내려받아서 확인해 주세요.')
        timer = setTimeout(() => load(d).catch((e) => !stopped && setLoadError(e.message)), 2500)
        return
      }
      if (l.previewUrl && d.file.kind === 'TEXT') {
        const res = await fetch(l.previewUrl)
        if (!res.ok) throw new Error(`내용을 불러오지 못했어요 (${res.status})`)
        const body = await res.text()
        if (!stopped) setText(body.length > PREVIEW_TEXT_LIMIT ? `${body.slice(0, PREVIEW_TEXT_LIMIT)}\n\n… (앞부분만 보여 줘요)` : body)
      }
    })
    api(`/api/files/${fileId}`)
      .then((d) => {
        if (stopped) return
        setDetail(d)
        return load(d)
      })
      .catch((e) => !stopped && setLoadError(e.message))
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [fileId])

  const kind = detail?.file.kind
  return (
    <div className="cg-pv-stage">
      {loadError ? <p className="cg-empty">{loadError}</p>
        : !links ? <p className="cg-empty">불러오는 중…</p>
          : links.previewStatus === 'PENDING' ? <p className="cg-empty">미리보기를 만들고 있어요… (문서는 몇 초에서 1분쯤 걸려요)</p>
            : !links.previewUrl ? <p className="cg-empty">{links.previewError ?? '이 형식은 미리보기를 지원하지 않아요. 내려받아서 확인해 주세요.'}</p>
              : kind === 'IMAGE' ? <img src={links.previewUrl} alt={name} />
                : kind === 'VIDEO' ? <video src={links.previewUrl} controls />
                  : kind === 'AUDIO' ? <audio src={links.previewUrl} controls />
                    : kind === 'TEXT' ? <pre className="cg-pv-text">{text ?? '불러오는 중…'}</pre>
                      : <iframe src={links.previewUrl} title={`${name} 내용`} />}
    </div>
  )
}

/** 그릇 너비를 따라가요. SVG 를 늘리지 않고 실제 픽셀로 그려서 글자 크기가 그대로예요 */
function useWidth() {
  const ref = useRef(null)
  const [width, setWidth] = useState(0)
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const ro = new ResizeObserver(([e]) => setWidth(Math.round(e.contentRect.width)))
    ro.observe(el)
    setWidth(Math.round(el.getBoundingClientRect().width))
    return () => ro.disconnect()
  }, [])
  return [ref, width]
}

/** 주차별 세로 막대: 내 점수(진하게) 위에 다른 팀원 점수(연하게) */
function WeekChart({ weeks, members, onTip, onLeave }) {
  const [ref, measured] = useWidth()
  const W = Math.max(280, measured), H = 220, padL = 32, padB = 28, padT = 22
  const me = members.find((m) => m.me)
  const sums = weeks.map((w) => {
    const all = members.reduce((s, m) => s + (w.scores[m.userId] ?? 0), 0)
    const mine = me ? (w.scores[me.userId] ?? 0) : 0
    return { all, mine, others: all - mine }
  })
  const top = Math.max(4, ...sums.map((s) => s.all))
  const nice = Math.ceil(top / 4) * 4
  const colW = (W - padL) / weeks.length
  const barW = Math.min(36, colW * 0.46)
  const y = (v) => H - padB - (v / nice) * (H - padB - padT)
  const last = weeks.length - 1
  // 좁은 화면(휴대폰)에서는 날짜를 한 주 걸러 보여 줘요 (이번 주는 늘 보여요)
  const narrow = colW < 46

  return (
    <div className="cg-chart-wrap" ref={ref}>
      {measured > 0 && (
        <svg className="cg-chart" width={W} height={H} viewBox={`0 0 ${W} ${H}`} role="group" aria-label="최근 8주 주차별 팀 점수">
          {[0, 0.25, 0.5, 0.75, 1].map((f) => (
            <g key={f}>
              <line x1={padL} x2={W} y1={y(nice * f)} y2={y(nice * f)} className={f === 0 ? 'cg-base' : 'cg-grid'} />
              <text x={padL - 10} y={y(nice * f) + 4} textAnchor="end" className="cg-axis">{Math.round(nice * f)}</text>
            </g>
          ))}
          {weeks.map((w, i) => {
            const s = sums[i]
            const cx = padL + colW * i + colW / 2
            const label = i === last ? '이번 주' : w.weekStart.slice(5).replace('-', '/')
            const rows = [...members]
              .map((m) => [m.name + (m.me ? ' (나)' : ''), w.scores[m.userId] ?? 0])
              .sort((a, b) => b[1] - a[1])
              .map(([n, v]) => [n, `${v}점`])
            const yMine = y(s.mine), yAll = y(s.all)
            const title = `${w.weekStart.slice(5).replace('-', '/')} 주 · 팀 ${s.all}점`
            return (
              <g key={w.weekStart} tabIndex={0} role="img" className={i === last ? 'is-now' : undefined}
                aria-label={`${title}. ${rows.map(([n, v]) => `${n} ${v}`).join(', ')}`}
                onMouseMove={(e) => onTip(e, title, rows)} onMouseLeave={onLeave}
                onFocus={(e) => onTip(e, title, rows)} onBlur={onLeave}>
                <rect x={cx - colW / 2 + 4} y={padT - 14} width={colW - 8} height={H - padB - padT + 14} rx="8" className="cg-hit" />
                {s.mine > 0 && <Bar x={cx - barW / 2} y={yMine} w={barW} h={y(0) - yMine} top={s.others === 0} fill="var(--cg-me)" />}
                {s.others > 0 && <Bar x={cx - barW / 2} y={yAll} w={barW} h={yMine - yAll - (s.mine > 0 ? 2 : 0)} top fill="var(--cg-others)" />}
                {s.all > 0 && <text x={cx} y={yAll - 7} textAnchor="middle" className="cg-axis strong">{s.all}</text>}
                {(!narrow || (last - i) % 2 === 0) && (
                  <text x={narrow && i === last ? W - 2 : cx} y={H - 8} textAnchor={narrow && i === last ? 'end' : 'middle'}
                    className={`cg-axis${i === last ? ' strong' : ''}`}>{label}</text>
                )}
              </g>
            )
          })}
        </svg>
      )}
    </div>
  )
}

/** 위쪽 끝만 둥근 막대 (바닥은 기준선에 딱 붙여요) */
function Bar({ x, y, w, h, top, fill }) {
  if (h <= 0) return null
  const r = top ? Math.min(5, h, w / 2) : 0
  const d = `M${x},${y + h} V${y + r} Q${x},${y} ${x + r},${y} H${x + w - r} Q${x + w},${y} ${x + w},${y + r} V${y + h} Z`
  return <path d={d} fill={fill} />
}

function DetailTable({ members, statusOf, onOpen }) {
  return (
    <div className="cg-table-wrap">
      <table className="cg-table">
        <thead>
          <tr>
            <th scope="col">순위</th>
            <th scope="col">팀원</th>
            {PARTS.map((p) => <th key={p.key} scope="col" className="num"><i style={{ background: p.color }} />{p.label}</th>)}
            <th scope="col" className="num" title="기한이 있던 완료 카드 중 기한 안에 제출한 카드">기한 준수</th>
            <th scope="col" className="num">총점</th>
            <th scope="col">비중</th>
          </tr>
        </thead>
        <tbody>
          {members.map((m, i) => (
            <tr key={m.userId} className={m.me ? 'me' : ''} data-user-name={m.me ? undefined : m.name} data-user-id={m.me ? undefined : m.userId}
              ref={menuScope(() => ({ title: m.name, items: [{ key: 'cg-row', label: '활동 내역 보기', icon: 'history', onSelect: () => onOpen(m.userId) }] }))}>
              <td className="cg-td-rank num">{m.score > 0 ? i + 1 : '–'}</td>
              <td>
                <button type="button" className="cg-who cg-who-btn" onClick={() => onOpen(m.userId)}>
                  <Avatar user={{ id: m.userId, name: m.name }} size="sm" status={statusOf(m.userId)} />
                  <span className="cg-who-name">{m.name}</span>
                  {m.me && <span className="cg-me">나</span>}
                </button>
              </td>
              {PARTS.map((p) => (
                <td key={p.key} className="num">{m[p.key]}<small className="cg-td-pts">{m.points[p.part]}점</small></td>
              ))}
              <td className="num">{m.dueDone > 0 ? <>{m.onTime}/{m.dueDone}<small className="cg-td-pts">{pct(m.onTime, m.dueDone)}%</small></> : <span className="muted">–</span>}</td>
              <td className="num"><b>{m.score}</b>{m.prevScore != null && <Delta now={m.score} before={m.prevScore} title={`앞 기간 ${m.prevScore}점`} />}</td>
              <td className="num muted">{m.share}%</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/** 앞 기간보다 늘었는지 줄었는지: ▲3 · ▼2 · 같으면 – */
function Delta({ now, before, title }) {
  const d = now - before
  const word = d > 0 ? `${d}점 늘었어요` : d < 0 ? `${-d}점 줄었어요` : '같아요'
  return (
    <span className={`cg-delta num ${d > 0 ? 'up' : d < 0 ? 'down' : 'same'}`} title={title} aria-label={`앞 기간보다 ${word}`}>
      {d > 0 ? `▲${d}` : d < 0 ? `▼${-d}` : '–'}
    </span>
  )
}

/** 비교하는 앞 기간 이름 */
function prevLabel(days) {
  return days === 28 ? '그 전 4주' : `그 전 ${days}일`
}

function pct(part, total) {
  return total === 0 ? 0 : Math.round((part / total) * 100)
}

/** 2026-11-25T10:00:00+09:00 → 11.25 (올해가 아니면 2025.11.25) */
function shortDate(iso) {
  if (!iso) return ''
  const d = kstParts(iso)
  const md = `${d.m}.${d.d}`
  return d.y === kstParts().y ? md : `${d.y}.${md}`
}

// ── 내보내기 (CSV · 인쇄/PDF) ──────────────────────────────────────────
// 서버를 따로 부르지 않고 지금 화면의 숫자 그대로 내보내요 (화면과 파일 숫자가 늘 같아요)

function ExportDialog({ data, periodText, onClose }) {
  return (
    <Modal title="기여도 내보내기" onClose={onClose} width={460}>
      <div className="cg-export">
        <p className="muted">{data.team.name} · {periodText} · 지금 화면의 숫자 그대로 내보내요.</p>
        <button type="button" className="cg-export-btn" onClick={() => (downloadCsv(data, periodText), onClose())}>
          <Icon name="download" size={18} />
          <span><b>CSV 파일</b><small>엑셀·구글 시트에서 열 수 있어요. 팀원별 항목 건수·점수·기한 준수·총점</small></span>
        </button>
        <button type="button" className="cg-export-btn" onClick={() => (printReport(data, periodText), onClose())}>
          <Icon name="file" size={18} />
          <span><b>인쇄 · PDF</b><small>인쇄 창에서 "PDF로 저장"을 고르면 제출용 PDF가 돼요</small></span>
        </button>
      </div>
    </Modal>
  )
}

function csvCell(v) {
  const s = v == null ? '' : String(v)
  return /[",\n]/.test(s) ? `"${s.replaceAll('"', '""')}"` : s
}

function downloadCsv(data, periodText) {
  const { members, weights } = data
  const head = ['순위', '팀원',
    ...PARTS.flatMap((p) => [`${p.label} 건수`, `${p.label} 점수`]),
    '기한 있던 완료', '기한 안 제출', '총점', '팀 안 비중(%)', ...(data.previous ? ['앞 기간 점수'] : [])]
  const rows = members.map((m, i) => [
    m.score > 0 ? i + 1 : '-', m.name,
    ...PARTS.flatMap((p) => [m[p.key], m.points[p.part]]),
    m.dueDone, m.onTime, m.score, m.share, ...(data.previous ? [m.prevScore] : []),
  ])
  const lines = [
    [`${data.team.name} 기여도`],
    [`기간: ${periodText}`],
    [`1건당 점수: ${PARTS.map((p) => `${p.label} ${weights[p.part]}`).join(' · ')} (업무 생성 하루 ${weights.taskCreatedDailyCap}점, 코드 커밋 하루 ${weights.codeDailyCap}점까지)`],
    [`내보낸 날: ${new Date().toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })}`],
    [],
    head,
    ...rows,
  ]
  // 엑셀에서 한글이 깨지지 않게 BOM 을 붙여요
  const blob = new Blob(['﻿' + lines.map((r) => r.map(csvCell).join(',')).join('\r\n')], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `기여도_${data.team.name}_${kstDayKey()}.csv`
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}

function esc(v) {
  return String(v ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;')
}

/** 인쇄용 보고서를 새 창에 그려서 인쇄 창을 열어요 (PDF 로 저장 가능) */
function printReport(data, periodText) {
  const { members, weights } = data
  const total = members.reduce((s, m) => s + m.score, 0)
  const partTotals = PARTS.map((p) => ({
    ...p,
    count: members.reduce((s, m) => s + m[p.key], 0),
    points: members.reduce((s, m) => s + m.points[p.part], 0),
  }))
  const bar = partTotals.filter((p) => p.points > 0)
    .map((p) => `<span style="flex-grow:${p.points};background:${p.color}"></span>`).join('')
  const html = `<!doctype html><html lang="ko"><head><meta charset="utf-8"><title>${esc(data.team.name)} 기여도</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: 'Pretendard', 'Malgun Gothic', sans-serif; color: #1b1f27; margin: 32px; font-size: 12.5px; }
  h1 { font-size: 20px; margin: 0 0 4px; }
  .sub { color: #5b6270; margin: 0 0 18px; }
  .stats { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-bottom: 14px; }
  .stat { border: 1px solid #dfe3ea; border-radius: 8px; padding: 8px 10px; }
  .stat b { display: block; font-size: 16px; margin-top: 2px; }
  i { display: inline-block; width: 8px; height: 8px; border-radius: 2px; margin-right: 6px; }
  .bar { display: flex; gap: 2px; height: 8px; margin: 6px 0 18px; }
  .bar span { border-radius: 2px; }
  table { width: 100%; border-collapse: collapse; }
  th, td { border-bottom: 1px solid #e6e9ef; padding: 6px 6px; text-align: right; white-space: nowrap; }
  th { background: #f4f6f9; font-weight: 600; font-size: 11.5px; }
  th:nth-child(2), td:nth-child(2), th:first-child, td:first-child { text-align: left; }
  td small { display: block; color: #6b7280; font-size: 10.5px; }
  .rules { margin-top: 18px; color: #5b6270; font-size: 11px; line-height: 1.6; }
  @media print { body { margin: 12mm; } @page { size: A4 landscape; } }
</style></head><body>
<h1>${esc(data.team.name)} 기여도</h1>
<p class="sub">${esc(periodText)} · 팀 점수 ${total}점${data.previous ? ` (앞 기간 ${data.previous.total}점)` : ''} · 내보낸 날 ${esc(new Date().toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul' }))}</p>
<div class="stats">${partTotals.map((p) => `<div class="stat"><i style="background:${p.color}"></i>${esc(p.label)}<b>${p.count}건 · ${p.points}점</b></div>`).join('')}</div>
<div class="bar">${bar}</div>
<table><thead><tr><th>순위</th><th>팀원</th>${PARTS.map((p) => `<th><i style="background:${p.color}"></i>${esc(p.label)}</th>`).join('')}<th>기한 준수</th><th>총점</th><th>비중</th>${data.previous ? '<th>앞 기간</th>' : ''}</tr></thead>
<tbody>${members.map((m, i) => `<tr><td>${m.score > 0 ? i + 1 : '–'}</td><td>${esc(m.name)}</td>${PARTS.map((p) => `<td>${m[p.key]}<small>${m.points[p.part]}점</small></td>`).join('')}<td>${m.dueDone > 0 ? `${m.onTime}/${m.dueDone}<small>${pct(m.onTime, m.dueDone)}%</small>` : '–'}</td><td><b>${m.score}</b></td><td>${m.share}%</td>${data.previous ? `<td>${m.prevScore ?? '–'}</td>` : ''}</tr>`).join('')}</tbody></table>
<p class="rules">1건당 점수: ${PARTS.map((p) => `${esc(p.label)} ${weights[p.part]}점`).join(' · ')}. 업무 생성은 하루 ${weights.taskCreatedDailyCap}점, 코드 커밋은 하루 ${weights.codeDailyCap}점까지.
완료·검증은 승인된 업무, 파일은 업무와 함께 승인된 첨부, 회의는 10분 넘게 참석한 끝난 회의만 세요. 기한 준수는 점수에 넣지 않아요. 누가 더 애썼는지 가볍게 보려는 참고용이에요.</p>
<script>window.onload = () => setTimeout(() => window.print(), 300)</script>
</body></html>`
  const win = window.open('', '_blank')
  if (!win) {
    alert('팝업이 막혀 있어요. 이 사이트의 팝업을 허용한 뒤 다시 눌러 주세요.')
    return
  }
  win.document.open()
  win.document.write(html)
  win.document.close()
}
