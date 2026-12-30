import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import PersonalSpaceButton from '../team/PersonalSpaceButton.jsx'
import NoticeDialog from '../../features/notice/NoticeDialog.jsx'
import useNoticeData from '../../features/notice/useNoticeData.js'
import {
  ARRANGES, DUE_DAYS, MAX_H, MAX_WIDGETS, MIN_H, MIN_W, STICKY_COLORS, TASK_FILTERS, VIEWS, WIDGETS, WIDTHS,
  catalog, cleanText, forSpace, hasViews, isKnownType, isValidDate, normalize, presetLayout, presetsFor, sortLabel, sortsFor, stableStringify, widgetIcon, widgetLabel,
} from './dashboardLayout.js'
import { useDashboardLayout } from './useDashboardLayout.js'
import { WidgetContent } from './boardWidgets.jsx'
import TopStrip from './TopStrip.jsx'
import { TimerSettings } from './extraWidgets.jsx'
import { fillColumns, interlock } from './interlock.js'
import useMedia from '../../useMedia.js'
import { TIER_NAME, WidgetReportContext, WidgetSizeContext, observeSize, useWidgetBox } from './widgetSize.js'
import { guardLeave, setLeaveGuard } from '../../navGuard.js'
import '../../features/notice/notice.css'
import './home-dashboard.css'
import { daysBetween } from '../../format.js'
import { todayKst, useNow } from './useNow.js'

/**
 * 홈 팀 현황 대시보드
 * - GET /api/teams/:id/overview : 팀 개요 · 메모 · 일정 · 최근 파일
 * - GET /api/teams/:id/board    : 할 일 보드 칸과 카드 (진행률 · 마감 · 내 할 일 · 칸별 위젯)
 * 시계와 오늘 날씨는 위젯이 아니라 위 막대(알림·새 팀 버튼 줄)에 글자로 띄워요 (TopStrip.jsx).
 * "대시보드 편집"을 누르면 오른쪽에 사이드바가 열려요.
 *   위젯 추가(끌어다 놓기 또는 + 버튼) · 배치 방식(자유 격자/가로/세로/2단/3단) · 위젯 설정(너비·높이·정렬·보기·개수)
 *   위젯 오른쪽·아래 모서리를 끌어서 크기를 바꾸고, 위젯을 끌어서 위치를 바꿔요.
 */
export default function HomeDashboard({ teams, teamsError, onReloadTeams, teamId, onPickTeam }) {
  const user = useLoginUser()
  const navigate = useNavigate()
  const [overview, setOverview] = useState(null)
  const [board, setBoard] = useState(null)
  const [boardError, setBoardError] = useState('')
  const [error, setError] = useState('')
  const { layout: savedLayout, setLayout, saveFailed, retry, notice: layoutNotice, clearNotice } = useDashboardLayout(user?.id, teamId)
  // 개인 공간(혼자 쓰는 팀)에서는 팀원별 업무량 · 기여도 위젯을 빼고 보여요 (저장된 배치는 편집을 저장할 때 같이 정리돼요)
  const personal = !!teams?.find((t) => t.id === teamId)?.personal
  const layout = useMemo(() => forSpace(savedLayout, personal), [savedLayout, personal])
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(null) // 편집 중인 임시 배치 (완료를 눌러야 저장돼요)
  const draftSticky = useRef(new Set()) // 편집 중에 글을 고친 포스트잇 (저장할 때 다른 창과 부딪혀도 남게)
  const [leaveAsk, setLeaveAsk] = useState(null) // 저장 안 한 변경이 있을 때 묻는 창: { then, cancel }

  const dirty = editing && draft != null && stableStringify(draft) !== stableStringify(layout)

  const startEdit = useCallback(() => {
    draftSticky.current = new Set()
    setDraft(layout)
    setEditing(true)
  }, [layout])
  const editDraft = useCallback((fn, stickyId) => {
    if (stickyId) draftSticky.current.add(stickyId)
    setDraft((cur) => (cur ? normalize(typeof fn === 'function' ? fn(cur) : fn) ?? cur : cur))
  }, [])
  const saveEdit = () => {
    if (draft && dirty) setLayout(draft, [...draftSticky.current])
    setEditing(false)
    setDraft(null)
  }
  const discardEdit = () => { setEditing(false); setDraft(null) }
  const cancelLeave = () => { leaveAsk?.cancel?.(); setLeaveAsk(null) }
  // 저장 안 한 변경이 있으면 묻고, 없으면 바로 진행
  const guard = (then) => { if (dirty) setLeaveAsk({ then }); else then() }

  // 다른 팀으로 바뀌면 그 팀의 배치를 새로 불러오므로 편집 상태를 닫아요
  const prevTeam = useRef(teamId)
  useEffect(() => {
    if (prevTeam.current !== teamId) {
      prevTeam.current = teamId
      setEditing(false)
      setDraft(null)
      setLeaveAsk(null)
    }
  }, [teamId])

  // 편집 중 다른 화면으로 가는 링크(사이드바·메뉴 등)와 뒤로 가기를 가로채서 먼저 물어봐요
  const leaving = useRef(false) // "저장 안 함"으로 뒤로 가는 중이면 다시 묻지 않아요
  useEffect(() => {
    if (!dirty) return undefined
    leaving.current = false
    // 사이드바 팀 전환처럼 링크가 아닌 버튼으로 옮기는 곳도 먼저 물어봐요
    const offGuard = setLeaveGuard((then) => setLeaveAsk({ then }))
    const onClick = (e) => {
      if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return
      const a = e.target.closest?.('a[href]')
      if (!a || (a.target && a.target !== '_self') || a.hasAttribute('download')) return
      const url = new URL(a.href, window.location.href)
      if (url.origin !== window.location.origin) return
      const to = url.pathname + url.search + url.hash
      if (to === window.location.pathname + window.location.search + window.location.hash) return
      e.preventDefault()
      e.stopPropagation()
      // 뒤로 가기를 막으려고 넣어 둔 기록 칸이 맨 위면 그 칸을 새 주소로 바꿔요 (기록이 쌓이지 않게)
      setLeaveAsk({ then: () => navigate(to, { replace: !!window.history.state?.hdGuard }) })
    }
    const here = window.location.href
    window.history.pushState({ hdGuard: true }, '', here)
    const onPop = () => {
      if (leaving.current) return
      setLeaveAsk({
        then: () => {
          leaving.current = true
          window.history.go(-1)
        },
        cancel: () => window.history.pushState({ hdGuard: true }, '', here),
      })
    }
    document.addEventListener('click', onClick, true)
    window.addEventListener('popstate', onPop)
    return () => {
      offGuard()
      document.removeEventListener('click', onClick, true)
      window.removeEventListener('popstate', onPop)
      // 저장·취소로 편집이 끝났는데 막으려고 넣은 기록 칸이 남아 있으면 빼요 (편집할 때마다 쌓이지 않게)
      if (window.history.state?.hdGuard) window.history.back()
    }
  }, [dirty, navigate])

  // 새로고침·탭 닫기 전에 브라우저 기본 경고
  useEffect(() => {
    if (!dirty) return undefined
    const onBeforeUnload = (e) => { e.preventDefault(); e.returnValue = '' }
    window.addEventListener('beforeunload', onBeforeUnload)
    return () => window.removeEventListener('beforeunload', onBeforeUnload)
  }, [dirty])

  const [again, setAgain] = useState(0) // 다시 시도
  useEffect(() => {
    if (!teamId) {
      setOverview(null)
      setBoard(null)
      return
    }
    let alive = true
    setOverview(null)
    setBoard(null)
    setError('')
    setBoardError('')
    api(`/api/teams/${teamId}/overview`)
      .then((d) => alive && setOverview(d))
      .catch((e) => alive && setError(e.message))
    api(`/api/teams/${teamId}/board`)
      .then((d) => alive && setBoard(d))
      .catch((e) => alive && setBoardError(e.message))
    return () => {
      alive = false
    }
  }, [teamId, again])

  // AI 비서가 일정을 만들면(같은 팀) 개요를 다시 가져와 다가오는 일정에 바로 보이게 해요
  useEffect(() => {
    if (!teamId) return undefined
    let alive = true
    const onChanged = (e) => {
      if (String(e.detail?.teamId) !== String(teamId)) return
      api(`/api/teams/${teamId}/overview`)
        .then((d) => alive && setOverview(d))
        .catch(() => {})
    }
    window.addEventListener('orbit:calendar-changed', onChanged)
    return () => {
      alive = false
      window.removeEventListener('orbit:calendar-changed', onChanged)
    }
  }, [teamId])

  const today = todayKst(useNow()) // 자정이 지나면 남은 날을 다시 세요
  const boardData = useMemo(() => (board ? enrichBoard(board, user?.id, today) : null), [board, user?.id, today])

  if (teams === null) {
    return (
      <section className="sheet empty-state">
        {teamsError ? (
          <>
            <p className="error-banner" role="alert">내 팀 정보를 불러오지 못했어요. {teamsError}</p>
            <button type="button" className="btn btn-secondary" onClick={onReloadTeams}>다시 시도</button>
          </>
        ) : <p className="muted">내 팀 정보를 불러오는 중…</p>}
      </section>
    )
  }

  if (teams.length === 0) {
    return (
      <section className="sheet hd-empty-sheet">
        <div className="hd-empty-icon">
          <Icon name="users" size={20} />
        </div>
        <h2>아직 참여 중인 팀이 없어요</h2>
        <p className="muted">템플릿을 고르면 할 일 보드와 채팅방, 팀 클라우드가 한 번에 준비돼요.</p>
        <div className="row center">
          <Link className="btn btn-primary" to="/teams/new">
            <Icon name="plus" size={15} /> 첫 팀 만들기
          </Link>
          <PersonalSpaceButton />
        </div>
      </section>
    )
  }

  return (
    <div className="hd-root" aria-live="polite">
      {teamId && <TopStrip teamId={teamId} />}
      {teams.length > 1 && (
        <div className="hd-team-bar" role="tablist" aria-label="팀 선택">
          {teams.map((t) => (
            <button key={t.id} type="button" role="tab" aria-selected={t.id === teamId}
              className={`hd-team-pill${t.id === teamId ? ' is-on' : ''}`} onClick={() => { if (t.id !== teamId) onPickTeam?.(t.id) }}>
              {t.name}
            </button>
          ))}
        </div>
      )}

      {error && (
        <section className="sheet empty-state">
          <p className="error-banner" role="alert">대시보드를 불러오지 못했어요. {error}</p>
          <button type="button" className="btn btn-secondary" onClick={() => setAgain((n) => n + 1)}>다시 시도</button>
        </section>
      )}
      {teamId && !overview && !error && (
        <section className="sheet empty-state">
          <p className="muted">대시보드를 불러오는 중…</p>
        </section>
      )}
      {overview && (
        <Dashboard
          teamId={teamId}
          activeTeam={teams.find((t) => t.id === teamId)}
          saveFailed={saveFailed}
          onRetrySave={retry}
          layoutNotice={layoutNotice}
          onNoticeSeen={clearNotice}
          overview={overview}
          board={boardData}
          boardError={boardError}
          layout={editing && draft ? draft : layout}
          personal={personal}
          setLayout={editing ? editDraft : setLayout}
          editing={editing}
          dirty={dirty}
          onStartEdit={startEdit}
          onSave={saveEdit}
          onClose={() => guard(discardEdit)}
        />
      )}
      {leaveAsk && (
        <Modal title="저장하지 않은 변경이 있어요" onClose={cancelLeave} width={440} footer={(
          <>
            <button type="button" className="btn btn-secondary" onClick={cancelLeave}>계속 편집</button>
            <button type="button" className="btn btn-secondary" onClick={() => { const t = leaveAsk.then; setLeaveAsk(null); t() }}>저장 안 함</button>
            <button type="button" className="btn btn-primary" onClick={() => { const t = leaveAsk.then; setLeaveAsk(null); saveEdit(); if (t !== discardEdit) t() }}>저장</button>
          </>
        )}>
          <p className="muted">‘완료’를 눌러야 대시보드 편집 내용이 저장돼요. 지금 나가면 변경한 내용이 사라져요.</p>
        </Modal>
      )}
    </div>
  )
}

// ---------------------------------------------------------------- 보드 데이터

/** 보드 카드를 위젯이 쓰는 모양으로. today: 한국 날짜 'YYYY-MM-DD' */
function enrichBoard(board, meId, today) {
  const columns = board.columns.map((c, i) => ({ id: c.id, name: c.name, done: c.done, position: i, count: c.tasks.length }))
  const tasks = []
  board.columns.forEach((c, i) => {
    for (const t of c.tasks) {
      tasks.push({
        ...t,
        columnId: c.id,
        columnName: c.name,
        columnPosition: i,
        done: c.done,
        daysLeft: t.dueDate ? daysBetween(today, t.dueDate) : null,
        // 보드를 받은 뒤 자정을 넘겨도 맞게. 검토 중인 카드는 제출한 때로 따져서 서버 값 그대로예요
        overdue: !!t.overdue || (!c.done && t.stage !== 'REVIEW' && !!t.dueDate && t.dueDate < today),
        mine: meId != null && String(t.assigneeId) === String(meId),
      })
    }
  })
  return { columns, members: board.members ?? [], tasks }
}

// ---------------------------------------------------------------- 대시보드 (본문 + 편집 사이드바)

const ROW = 8 // 자유 격자 한 줄 높이(px)
const GAP = 16

function Dashboard({
  teamId, activeTeam, overview, board, boardError, layout, setLayout, editing, dirty, onStartEdit, onSave, onClose, personal = false,
  saveFailed, onRetrySave, layoutNotice, onNoticeSeen,
}) {
  const navigate = useNavigate()
  const [selKey, setSelKey] = useState(null)
  const [removed, setRemoved] = useState(null) // 방금 뺀 위젯 한 개: { widget, index }
  const [tab, setTab] = useState('add')
  const dragRef = useRef(null) // { kind: 'move', key } | { kind: 'new', make }
  // 위젯별 측정 결과 (사이드바의 "자동 (지금 N개)"와 완료 뒤 단계 표시용)
  const measures = useRef({})
  const [, bumpMeasure] = useState(0)
  const selRef = useRef(null)
  selRef.current = selKey
  const onMeasure = useCallback((id, patch) => {
    const prev = measures.current[id] ?? {}
    const next = { ...prev, ...patch }
    if (prev.viewTier === next.viewTier && prev.autoCount === next.autoCount) return
    measures.current[id] = next
    if (id === selRef.current) bumpMeasure((n) => n + 1) // 사이드바에 보이는 위젯만 다시 그려요
  }, [])
  const [dragging, setDragging] = useState(null)
  const [overKey, setOverKey] = useState(null)
  useDragAutoScroll(!!dragging)
  const columns = board?.columns ?? []
  const full = layout.widgets.length >= MAX_WIDGETS
  // 공지 데이터는 위젯이 몇 개든 한 번만 불러오고, 창은 위젯 밖에서 띄워요 (위젯 안에서는 창이 갇혀요)
  const hasNotice = layout.widgets.some((w) => w.type === 'notice')
  const notice = useNoticeData(teamId, { enabled: hasNotice })
  const [noticeOpen, setNoticeOpen] = useState(null) // { id } 보기, { compose: {} } 쓰기
  useEffect(() => setNoticeOpen(null), [teamId])
  useEffect(() => {
    if (!layoutNotice) return undefined
    const t = setTimeout(onNoticeSeen, 5000)
    return () => clearTimeout(t)
  }, [layoutNotice, onNoticeSeen])

  const custom = (fn) => setLayout((cur) => ({ ...cur, preset: null, widgets: fn(cur.widgets) }))
  const patch = (key, changes) => custom((list) => list.map((w) => (w.id === key ? { ...w, ...changes } : w)))
  // 위젯 설정(cfg)만 고치기. 포스트잇·체크리스트 내용은 따로 표시해 둬요 (다른 창과 부딪혀도 남게)
  const patchCfg = (key, changes) => {
    const sticky = layout.widgets.some((w) => w.id === key && (w.type === 'sticky' || w.type === 'checklist')) ? key : undefined
    setLayout((cur) => ({
      ...cur,
      preset: null,
      widgets: cur.widgets.map((w) => (w.id === key ? { ...w, cfg: { ...w.cfg, ...changes } } : w)),
    }), sticky)
  }
  const remove = (key) => {
    const index = layout.widgets.findIndex((w) => w.id === key)
    if (index < 0) return
    setRemoved({ widget: layout.widgets[index], index })
    custom((list) => list.filter((w) => w.id !== key))
    if (selKey === key) setSelKey(null)
  }
  // 한 단계 되돌리기: 방금 뺀 위젯을 원래 자리에 다시 넣어요
  const undoRemove = () => {
    if (!removed) return
    const { widget, index } = removed
    setRemoved(null)
    custom((list) => {
      if (list.length >= MAX_WIDGETS || list.some((x) => x.id === widget.id)) return list
      const out = [...list]
      out.splice(Math.min(index, out.length), 0, widget)
      return out
    })
    setSelKey(widget.id)
  }

  // 편집이 끝나거나 7초가 지나면 되돌리기 안내를 거둬요
  useEffect(() => {
    if (!removed) return undefined
    const t = setTimeout(() => setRemoved(null), 7000)
    return () => clearTimeout(t)
  }, [removed])
  useEffect(() => { if (!editing) setRemoved(null) }, [editing])

  // 위젯을 고르면 그 위젯이 보이는 곳으로 스크롤
  useEffect(() => {
    if (!editing || !selKey) return undefined
    const id = requestAnimationFrame(() => {
      const el = document.querySelector(`[data-widget-key="${CSS.escape(selKey)}"]`)
      el?.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' })
    })
    return () => cancelAnimationFrame(id)
  }, [editing, selKey])
  // 사이드바에서 위젯 이름을 누르면: 그 위젯을 고르고, 보이는 곳으로 스크롤해서 잠깐 반짝여요
  const guideTo = (key) => {
    setSelKey(key)
    requestAnimationFrame(() => {
      const el = document.querySelector(`[data-widget-key="${CSS.escape(key)}"]`)
      if (!el) return
      el.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' })
      el.classList.remove('is-guide')
      void el.offsetWidth // 연달아 눌러도 반짝임이 처음부터 다시 돌게 해요
      el.classList.add('is-guide')
      setTimeout(() => el.classList.remove('is-guide'), 1600)
    })
  }
  const add = (make, beforeKey) => {
    if (full) return
    const w = make()
    custom((list) => {
      if (list.length >= MAX_WIDGETS) return list
      const at = beforeKey ? list.findIndex((x) => x.id === beforeKey) : -1
      const out = [...list]
      out.splice(at < 0 ? out.length : at, 0, w)
      return out
    })
    setSelKey(w.id)
  }
  const move = (key, to) => custom((list) => {
    const i = list.findIndex((w) => w.id === key)
    if (i < 0) return list
    const j = to === 'first' ? 0 : to === 'last' ? list.length - 1 : i + to
    if (j < 0 || j >= list.length || j === i) return list
    const out = [...list]
    const [w] = out.splice(i, 1)
    out.splice(j, 0, w)
    return out
  })
  const dropOn = (targetKey) => {
    const d = dragRef.current
    dragRef.current = null
    setDragging(null)
    setOverKey(null)
    if (!d) return
    if (d.kind === 'new') {
      add(d.make, targetKey)
      return
    }
    if (d.key === targetKey) return
    custom((list) => {
      const from = list.findIndex((w) => w.id === d.key)
      const to = targetKey ? list.findIndex((w) => w.id === targetKey) : list.length - 1
      if (from < 0 || to < 0) return list // 끄는 사이에 없어진 위젯
      const out = [...list]
      const [w] = out.splice(from, 1)
      out.splice(to, 0, w)
      return out
    })
  }
  const dnd = {
    start: (payload) => { dragRef.current = payload; setDragging(payload) },
    end: () => { dragRef.current = null; setDragging(null); setOverKey(null) },
    over: setOverKey,
    overKey,
    dragging,
    drop: dropOn,
  }

  const select = (key) => {
    setSelKey(key)
    setTab('widget')
  }

  // 위젯 우클릭 메뉴: (위젯 기능) 바로가기 · 정렬 · 보기 → 설정 · 크기 · 순서 · 빼기
  // 빼기는 되돌리기가 있는 편집 중에만 바로, 아니면 편집을 열어요
  const WIDGET_PAGE = {
    tasks: ['할 일 보드 열기', 'board', 'board'],
    timeline: ['할 일 보드 열기', 'timeline', 'board'],
    workload: ['할 일 보드 열기', 'board', 'board'],
    summary: ['할 일 보드 열기', 'board', 'board'],
    contribution: ['기여도 자세히', 'vote', 'contribution'],
    recentFiles: ['팀 클라우드 열기', 'folder', 'cloud'],
    upcoming: ['캘린더 열기', 'calendar', 'calendar'],
    miniCalendar: ['캘린더 열기', 'calendar', 'calendar'],
  }
  const widgetMenu = (w) => {
    const canWidth = layout.arrange === 'grid' || layout.arrange === 'rows'
    const i = layout.widgets.findIndex((x) => x.id === w.id)
    const last = layout.widgets.length - 1
    const page = teamId && WIDGET_PAGE[w.type]
    const sorts = isKnownType(w.type) ? sortsFor(w) : null
    const views = isKnownType(w.type) && hasViews(w)
    return {
      title: `${widgetLabel(w, columns)} 위젯`,
      items: [
        page && { key: 'page', label: page[0], icon: page[1], onSelect: () => guardLeave(() => navigate(`/teams/${teamId}/${page[2]}`, { replace: !!window.history.state?.hdGuard })) },
        ...(sorts ? [{ divider: true }, { title: '정렬' }, ...sorts.map((o) => ({
          key: `sort-${o.key}`, label: sortLabel(o, w.rev && w.sort === o.key), icon: w.sort === o.key ? 'check' : undefined,
          disabled: w.sort === o.key, onSelect: () => patch(w.id, { sort: o.key, rev: undefined }),
        })), sorts.find((o) => o.key === w.sort)?.rev && { key: 'sort-rev', label: '순서 뒤집기', icon: w.rev ? 'arrowUp' : 'arrowDown', onSelect: () => patch(w.id, { rev: w.rev ? undefined : true }) }] : []),
        ...(views ? [{ divider: true }, { title: '보기' }, ...VIEWS.map((v) => ({
          key: `view-${v.key}`, label: v.label, icon: (w.view ?? 'list') === v.key ? 'check' : undefined,
          disabled: (w.view ?? 'list') === v.key, onSelect: () => patch(w.id, { view: v.key }),
        }))] : []),
        { divider: true },
        { title: '위젯' },
        { key: 'settings', label: '위젯 설정', icon: 'settings', onSelect: () => { if (!editing) onStartEdit(); select(w.id) } },
        ...(editing && canWidth ? WIDTHS.map((s) => ({
          key: `w${s.w}`, label: `크기 ${s.label} · ${s.title}`, icon: w.w === s.w ? 'check' : undefined,
          disabled: w.w === s.w, onSelect: () => patch(w.id, { w: s.w }),
        })) : []),
        editing && { key: 'prev', label: '앞으로 한 칸', icon: 'chevronLeft', disabled: i <= 0, onSelect: () => move(w.id, -1) },
        editing && { key: 'next', label: '뒤로 한 칸', icon: 'chevron', disabled: i >= last, onSelect: () => move(w.id, 1) },
        editing && { key: 'remove', label: '대시보드에서 빼기', icon: 'close', danger: true, onSelect: () => remove(w.id) },
        !editing && { key: 'edit', label: '대시보드 편집 (크기·순서·빼기)', icon: 'edit', onSelect: () => { onStartEdit(); select(w.id) } },
      ],
    }
  }

  return (
    <>
    <div className={`hd-shell${editing ? ' is-editing' : ''}`}>
      <div className="hd-main">
        <div className="hd-toolbar">
          {saveFailed && (saveFailed.canRetry ? (
            <button type="button" className="hd-save-failed" onClick={onRetrySave}>{saveFailed.message} · 다시 시도</button>
          ) : (
            <span className="hd-save-failed" role="alert">{saveFailed.message}</span>
          ))}
          {editing ? (
            <>
              <span className="hd-edit-note">
                <Icon name="edit" size={14} /> 편집 중 · 위젯을 끌어서 옮기고, 오른쪽·아래 모서리를 끌어서 크기를 바꿔요. {dirty ? '‘완료’를 눌러야 저장돼요.' : '변경 후 ‘완료’를 눌러 저장하세요.'}
              </span>
              <button type="button" className="btn btn-primary btn-sm" onClick={() => { onSave(); setSelKey(null) }}>
                <Icon name="check" size={14} /> 완료
              </button>
            </>
          ) : (
            <button type="button" className="btn btn-surface btn-sm" onClick={() => { onStartEdit(); setTab('add') }}>
              <Icon name="settings" size={14} /> 대시보드 편집
            </button>
          )}
        </div>

        <WidgetArea
          layout={layout}
          editing={editing}
          selKey={selKey}
          onSelect={select}
          onPatch={patch}
          onRemove={remove}
          dnd={dnd}
          columns={columns}
          menuFor={widgetMenu}
          onMeasure={onMeasure}
          render={(w) => (
            <WidgetContent widget={w} teamId={teamId} activeTeam={activeTeam} overview={overview} board={board}
              boardError={boardError} editing={editing} notice={notice}
              onSort={(changes) => patch(w.id, changes)} onCfg={(changes) => patchCfg(w.id, changes)}
              onOpenNotice={(id) => setNoticeOpen({ id })} onComposeNotice={() => setNoticeOpen({ compose: {} })} />
          )}
          onOpenEditor={() => { onStartEdit(); setTab('add') }}
        />
      </div>

      {editing && (
        <SideSlot>
        <EditSidebar
          personal={personal}
          layout={layout}
          setLayout={setLayout}
          columns={columns}
          selKey={selKey}
          tab={tab}
          setTab={setTab}
          onAdd={add}
          full={full}
          measures={measures.current}
          onPatch={patch}
          onPatchCfg={patchCfg}
          onRemove={remove}
          onMove={move}
          onGuide={guideTo}
          dnd={dnd}
          onClose={() => { onClose(); setSelKey(null) }}
        />
        </SideSlot>
      )}

      {editing && removed && (
        <div className="hd-undo-toast" role="status">
          <span>‘{widgetLabel(removed.widget, columns)}’ 위젯을 뺐어요</span>
          <button type="button" onClick={undoRemove}>되돌리기</button>
        </div>
      )}
    </div>
    {noticeOpen && hasNotice && (notice.data || notice.error) && (
      <NoticeDialog
        teamId={teamId}
        data={notice.data ?? { available: true, canWrite: false, notices: [] }}
        loadFailed={!notice.data}
        initialId={noticeOpen.id}
        compose={noticeOpen.compose}
        onRead={notice.markRead}
        onChanged={notice.reload}
        onClose={() => setNoticeOpen(null)}
      />
    )}
    {layoutNotice && <div className="hd-toast" role="status">{layoutNotice}</div>}
    </>
  )
}

// ---------------------------------------------------------------- 위젯 배치 영역

function WidgetArea({ layout, editing, selKey, onSelect, onPatch, onRemove, dnd, columns, render, onOpenEditor, menuFor, onMeasure }) {
  const areaRef = useRef(null)
  const { arrange, widgets } = layout
  // 높낮이 맞추기: 위젯의 원래 높이를 모아서, 옆·아래 위젯과 끝선이 맞게 늘릴 높이를 정해요
  const stacked = useMedia('(max-width: 960px)') // 한 줄로 쌓는 좁은 화면에서는 맞출 옆 위젯이 없어요
  const [heights, setHeights] = useState({}) // id → 늘리기 전 높이(px)
  const [resizing, setResizing] = useState(null) // 크기를 끄는 동안의 { id, w, h }
  const onNatural = useCallback((id, height) => {
    setHeights((cur) => (Math.abs((cur[id] ?? -1) - height) < 0.5 ? cur : { ...cur, [id]: height }))
  }, [])
  const places = useMemo(() => {
    const items = widgets.map((w) => {
      const live = resizing?.id === w.id
      const height = heights[w.id] ?? 176
      return { id: w.id, w: live ? resizing.w : w.w, height, rows: Math.max(4, Math.ceil((height + GAP) / ROW)), keep: live }
    })
    const out = new Map() // id → { fill, col, row, rows }
    if (arrange === 'grid') {
      const at = layout.dense && !stacked ? interlock(items) : null
      for (const it of items) {
        const p = at?.get(it.id)
        out.set(it.id, p ? { ...p, fill: it.keep ? 0 : p.rows * ROW - GAP - it.height } : { rows: it.rows, fill: 0 })
      }
    } else if (!stacked && (arrange === 'cols2' || arrange === 'cols3')) {
      const n = arrange === 'cols2' ? 2 : 3
      const cols = Array.from({ length: n }, (_, c) => items.filter((_it, i) => i % n === c))
      for (const [id, fill] of fillColumns(cols, GAP)) out.set(id, { fill })
    } else if (arrange === 'rows') {
      const end = Math.max(0, ...items.map((it) => it.height))
      for (const it of items) out.set(it.id, { fill: it.keep ? 0 : end - it.height })
    }
    return out
  }, [widgets, arrange, layout.dense, stacked, heights, resizing])

  if (widgets.length === 0) {
    return (
      <section
        className={`sheet hd-empty-layout${editing && dnd.dragging ? ' is-drop' : ''}`}
        onDragOver={(e) => { if (editing && dnd.dragging) e.preventDefault() }}
        onDrop={(e) => { e.preventDefault(); dnd.drop(null) }}
      >
        <Icon name="board" size={22} />
        <p>대시보드가 비어 있어요. 오른쪽 사이드바에서 위젯을 끌어다 놓거나 + 로 추가하세요.</p>
        {!editing && <button type="button" className="btn btn-primary btn-sm" onClick={onOpenEditor}><Icon name="plus" size={14} /> 위젯 추가</button>}
      </section>
    )
  }

  const frame = (w) => (
    <WidgetFrame
      key={w.id}
      widget={w}
      arrange={arrange}
      areaRef={areaRef}
      editing={editing}
      selected={selKey === w.id}
      label={widgetLabel(w, columns)}
      onSelect={() => onSelect(w.id)}
      onPatch={(changes) => onPatch(w.id, changes)}
      onRemove={() => onRemove(w.id)}
      dnd={dnd}
      menu={menuFor ? () => menuFor(w) : null}
      onMeasure={onMeasure}
      place={places.get(w.id)}
      preview={resizing?.id === w.id ? resizing : null}
      setPreview={setResizing}
      onNatural={onNatural}
    >
      {render(w)}
    </WidgetFrame>
  )

  const areaProps = {
    ref: areaRef,
    onDragOver: (e) => { if (editing && dnd.dragging) e.preventDefault() },
    onDrop: (e) => {
      if (e.target !== e.currentTarget && !e.target.classList?.contains('hd-col')) return
      e.preventDefault()
      dnd.drop(null)
    },
  }

  if (arrange === 'cols2' || arrange === 'cols3') {
    const n = arrange === 'cols2' ? 2 : 3
    const cols = Array.from({ length: n }, () => [])
    widgets.forEach((w, i) => cols[i % n].push(w))
    return (
      <div className={`hd-area arr-cols${editing ? ' is-editing' : ''}`} style={{ '--cols': n }} {...areaProps}>
        {cols.map((list, i) => <div key={i} className="hd-col">{list.map(frame)}</div>)}
      </div>
    )
  }

  return (
    <div className={`hd-area arr-${arrange}${arrange === 'grid' && layout.dense ? ' is-dense' : ''}${editing ? ' is-editing' : ''}`} {...areaProps}>
      {widgets.map(frame)}
    </div>
  )
}

const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v))

function WidgetFrame({ widget, arrange, areaRef, editing, selected, label, onSelect, onPatch, onRemove, dnd, menu, onMeasure, place, preview, setPreview, onNatural, children }) {
  const innerRef = useRef(null)
  const bodyRef = useRef(null)
  const w = preview?.w ?? widget.w
  const h = preview ? preview.h : widget.h
  // 끝선을 맞추려고 늘릴 높이. 높이를 정한 위젯은 본문을, 자동 높이 위젯은 카드 아래쪽을 늘려요 (CSS --hd-fill)
  const fill = Math.max(0, place?.fill ?? 0)
  const bodyH = h ? h + fill : null
  const canWidth = arrange === 'grid' || arrange === 'rows'
  // 본문 크기로 정한 단계 (xs·s·m·l). 위젯 안에서 useWidgetSize() 로 읽어요
  const size = useWidgetBox(bodyRef, { height: bodyH, editing, areaRef, arrange, cols12: w })
  // 보고는 편집 중에만 (보기 모드에서는 null 이라 다시 그리는 일이 없어요)
  const report = useMemo(() => (editing ? (patch) => onMeasure?.(widget.id, patch) : null), [editing, onMeasure, widget.id])
  useEffect(() => { report?.({ viewTier: size.viewTier }) }, [report, size.viewTier])

  // 늘리기 전 높이를 배치 영역에 알려요. 늘린 만큼은 빼고 알려서, 늘린 것 때문에 다시 늘어나는 일이 없어요
  const fillRef = useRef(0)
  useLayoutEffect(() => { fillRef.current = fill }, [fill])
  useLayoutEffect(() => {
    const el = innerRef.current
    if (!el) return undefined
    const update = (_, height) => onNatural(widget.id, height - fillRef.current)
    update(0, el.getBoundingClientRect().height)
    return observeSize(el, update)
  }, [onNatural, widget.id])

  // 크기를 바꾸는 도중에 위젯이 사라지면(편집 취소·팀 바꾸기) 창 이벤트와 body 표시를 치워요
  const stopResize = useRef(null)
  useEffect(() => () => stopResize.current?.(), [])

  const startResize = (e, mode) => {
    e.preventDefault()
    e.stopPropagation()
    stopResize.current?.()
    const area = areaRef.current
    const unit = area ? (area.getBoundingClientRect().width + GAP) / 12 : 80
    const startX = e.clientX
    const startY = e.clientY
    const startW = widget.w
    const startH = bodyRef.current?.getBoundingClientRect().height ?? widget.h ?? 300 // 지금 보이는 높이부터
    let last = { id: widget.id, w: startW, h: widget.h }
    const onMove = (ev) => {
      last = {
        id: widget.id,
        w: mode.includes('x') ? clamp(Math.round(startW + (ev.clientX - startX) / unit), MIN_W, 12) : startW,
        h: mode.includes('y') ? clamp(Math.round((startH + ev.clientY - startY) / 10) * 10, MIN_H, MAX_H) : widget.h,
      }
      setPreview(last)
    }
    const finish = (apply, unmounted = false) => {
      stopResize.current = null
      window.removeEventListener('pointermove', onMove)
      window.removeEventListener('pointerup', onUp)
      window.removeEventListener('pointercancel', onCancel)
      document.body.classList.remove('hd-resizing')
      setPreview(null)
      if (unmounted) return
      if (apply && (last.w !== widget.w || last.h !== widget.h)) onPatch({ w: last.w, h: last.h })
    }
    const onUp = () => finish(true)
    const onCancel = () => finish(false) // 터치가 끊기면 바꾸지 않고 정리만
    stopResize.current = () => finish(false, true)
    document.body.classList.add('hd-resizing')
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onUp)
    window.addEventListener('pointercancel', onCancel)
    onSelect()
  }

  const style = {}
  if (arrange === 'grid') {
    style.gridColumn = place?.col == null ? `span ${w}` : `${place.col + 1} / span ${w}`
    style.gridRow = place?.row == null ? `span ${place?.rows ?? 24}` : `${place.row + 1} / span ${place.rows}`
  } else if (arrange === 'rows') {
    style['--w'] = w
  }

  const isOver = dnd.overKey === widget.id && dnd.dragging && dnd.dragging.key !== widget.id
  const isDragging = dnd.dragging?.kind === 'move' && dnd.dragging.key === widget.id

  return (
    <div
      ref={menu ? menuScope(menu) : undefined}
      data-widget-key={widget.id}
      className={`hd-widget${editing ? ' is-editing' : ''}${selected ? ' is-selected' : ''}${isDragging ? ' is-dragging' : ''}${isOver ? ' is-over' : ''}${preview ? ' is-resizing' : ''}`}
      style={style}
      draggable={editing && !preview}
      onDragStart={(e) => {
        e.dataTransfer.effectAllowed = 'move'
        e.dataTransfer.setData('text/plain', widget.id)
        dnd.start({ kind: 'move', key: widget.id })
      }}
      onDragEnd={dnd.end}
      onDragOver={(e) => {
        if (!editing || !dnd.dragging) return
        e.preventDefault()
        e.stopPropagation()
        if (dnd.overKey !== widget.id) dnd.over(widget.id)
      }}
      onDrop={(e) => { e.preventDefault(); e.stopPropagation(); dnd.drop(widget.id) }}
      onClick={editing ? onSelect : undefined}
    >
      <div className="hd-widget-inner" ref={innerRef}>
        {editing && (
          <div className="hd-widget-bar">
            <Icon name="grip" size={14} className="hd-grip" />
            <Icon name={widgetIcon(widget)} size={14} />
            <b>{label}</b>
            <span className="hd-size-tag num" title={`${canWidth ? `${w}/12` : '맞춤'} · ${size.viewTier === size.tier ? '' : '완료하면 '}${TIER_NAME[size.viewTier]}${h ? ` · ${h}px` : ''}`}>
              {canWidth ? `${w}/12` : '맞춤'}
              {size.tier !== 'xs' && (size.viewTier === size.tier ? ` · ${TIER_NAME[size.tier]}` : ` · 완료하면 ${TIER_NAME[size.viewTier]}`)}
              {size.tier !== 'xs' && h ? ` · ${h}px` : ''}
            </span>
            <button type="button" className="icon-btn" aria-label={`${label} 설정`} title="설정" onClick={(e) => { e.stopPropagation(); onSelect() }}>
              <Icon name="settings" size={14} />
            </button>
            <button type="button" className="icon-btn" aria-label={`${label} 빼기`} title="대시보드에서 빼기" onClick={(e) => { e.stopPropagation(); onRemove() }}>
              <Icon name="close" size={14} />
            </button>
          </div>
        )}
        <div ref={bodyRef} className={`hd-widget-body${h ? ' is-fixed' : ''}`} style={h ? { height: bodyH } : { '--hd-fill': `${fill}px` }}
          data-tier={size.tier} data-htier={size.heightTier} inert={editing}>
          <WidgetSizeContext.Provider value={size}>
            <WidgetReportContext.Provider value={report}>{children}</WidgetReportContext.Provider>
          </WidgetSizeContext.Provider>
        </div>
      </div>

      {editing && (
        <>
          {canWidth && <span className="hd-rs hd-rs-x" onPointerDown={(e) => startResize(e, 'x')} title="끌어서 너비 바꾸기" aria-hidden="true" />}
          <span className="hd-rs hd-rs-y" onPointerDown={(e) => startResize(e, 'y')} title="끌어서 높이 바꾸기" aria-hidden="true" />
          <span className="hd-rs hd-rs-xy" onPointerDown={(e) => startResize(e, canWidth ? 'xy' : 'y')} title="끌어서 크기 바꾸기" aria-hidden="true" />
        </>
      )}
    </div>
  )
}

// ---------------------------------------------------------------- 오른쪽 편집 사이드바

/**
 * 넓은 화면: 사이드바 칸 자리는 그대로 두고, 사이드바는 화면에 고정해서 스크롤해도 늘 같은 자리에 있어요.
 * (예전 sticky 는 대시보드 영역이 끝나는 맨 아래에서 사이드바가 같이 밀려 올라갔어요)
 * 칸의 왼쪽 위치·너비를 재서 --side-left · --side-w 로 넘겨요. 좁은 화면(1180px 이하)은 CSS 의 아래 시트 그대로예요.
 */
function SideSlot({ children }) {
  const ref = useRef(null)
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return undefined
    const measure = () => {
      const r = el.getBoundingClientRect()
      el.style.setProperty('--side-left', `${Math.round(r.left)}px`)
      el.style.setProperty('--side-w', `${Math.round(r.width)}px`)
    }
    measure()
    const ro = new ResizeObserver(measure)
    ro.observe(el)
    window.addEventListener('resize', measure)
    return () => { ro.disconnect(); window.removeEventListener('resize', measure) }
  }, [])
  return <div className="hd-side-slot" ref={ref}>{children}</div>
}

/**
 * 위젯을 잡고 끄는 동안 화면 위·아래 끝 근처로 가져가면 저절로 스크롤해요 (끝에 가까울수록 빨라요).
 * 브라우저 기본 끌어 놓기는 환경에 따라 휠·가장자리 스크롤이 안 될 수 있어서 직접 내려 줘요.
 */
const EDGE = 80
const MAX_SPEED = 24
function useDragAutoScroll(active) {
  useEffect(() => {
    if (!active) return undefined
    let y = null
    let raf = 0
    const onOver = (e) => { y = e.clientY }
    const stop = () => { y = null }
    const tick = () => {
      if (y != null) {
        const top = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--topbar-h')) || 56
        // 좁은 화면에서는 아래 시트(편집 사이드바)가 아래쪽을 덮고 있어서 그 위가 아래 끝이에요
        const side = document.querySelector('.hd-side')
        const sideRect = side && getComputedStyle(side).position === 'fixed' ? side.getBoundingClientRect() : null
        const bottom = sideRect && sideRect.top > window.innerHeight / 2 ? sideRect.top : window.innerHeight
        let dy = 0
        if (y < top + EDGE) dy = -Math.ceil(MAX_SPEED * Math.min(1, (top + EDGE - y) / EDGE))
        else if (y > bottom - EDGE) dy = Math.ceil(MAX_SPEED * Math.min(1, (y - (bottom - EDGE)) / EDGE))
        if (dy) window.scrollBy(0, dy)
      }
      raf = requestAnimationFrame(tick)
    }
    document.addEventListener('dragover', onOver, true)
    document.addEventListener('drop', stop, true)
    document.addEventListener('dragend', stop, true)
    raf = requestAnimationFrame(tick)
    return () => {
      cancelAnimationFrame(raf)
      document.removeEventListener('dragover', onOver, true)
      document.removeEventListener('drop', stop, true)
      document.removeEventListener('dragend', stop, true)
    }
  }, [active])
}

function EditSidebar({ personal, layout, setLayout, columns, selKey, tab, setTab, onAdd, full, measures, onPatch, onPatchCfg, onRemove, onMove, onGuide, dnd, onClose }) {
  const selected = layout.widgets.find((w) => w.id === selKey) ?? null
  const tabs = [
    { key: 'add', label: '위젯 추가' },
    { key: 'arrange', label: '배치' },
    { key: 'widget', label: '위젯 설정' },
  ]

  return (
    <aside className="hd-side" aria-label="대시보드 편집">
      <div className="hd-side-head">
        <b>대시보드 꾸미기</b>
        <button type="button" className="icon-btn" aria-label="편집 닫기" onClick={onClose}><Icon name="close" size={16} /></button>
      </div>
      <div className="seg hd-side-tabs" role="tablist">
        {tabs.map((t) => (
          <button key={t.key} type="button" role="tab" aria-selected={tab === t.key}
            className={`seg-btn${tab === t.key ? ' is-on' : ''}`} onClick={() => setTab(t.key)}>
            {t.label}
          </button>
        ))}
      </div>

      <div className="hd-side-body">
        {tab === 'add' && (
          <CatalogPanel personal={personal} layout={layout} columns={columns} onAdd={onAdd} full={full} onGuide={onGuide} onRemove={onRemove} dnd={dnd} />
        )}
        {tab === 'arrange' && <ArrangePanel personal={personal} layout={layout} setLayout={setLayout} columns={columns} />}
        {tab === 'widget' && (
          selected ? (
            <WidgetSettings key={selected.id} widget={selected} layout={layout} columns={columns} measure={measures[selected.id]}
              onPatch={(c) => onPatch(selected.id, c)} onCfg={(c) => onPatchCfg(selected.id, c)}
              onRemove={() => onRemove(selected.id)} onMove={(to) => onMove(selected.id, to)} />
          ) : (
            <p className="hd-side-hint">
              <Icon name="settings" size={16} /> 왼쪽에서 위젯을 누르면 여기서 너비·높이·정렬·보기 방식을 바꿀 수 있어요.
            </p>
          )
        )}
      </div>
    </aside>
  )
}

function CatalogPanel({ personal, layout, columns, onAdd, full, onGuide, onRemove, dnd }) {
  // 같은 종류가 여러 개면 누를 때마다 다음 위젯으로 안내해요
  const turn = useRef({})
  const guide = (key, added) => {
    const n = (turn.current[key] ?? -1) + 1
    turn.current[key] = n
    onGuide(added[n % added.length].id)
  }
  const item = ({ key, label, desc, icon, make, match }) => {
    const added = layout.widgets.filter(match)
    const isAdded = added.length > 0
    return (
      <li key={key}
        className={`hd-cat-item${isAdded ? ' is-added' : ''}`}
        draggable={!full}
        onDragStart={(e) => { e.dataTransfer.effectAllowed = 'copy'; e.dataTransfer.setData('text/plain', key); dnd.start({ kind: 'new', make }) }}
        onDragEnd={dnd.end}
      >
        <span className="hd-cat-icon"><Icon name={icon} size={15} /></span>
        {isAdded ? (
          // 이미 넣은 위젯: 이름을 누르면 대시보드의 그 위젯으로 안내해요
          <button type="button" className="hd-cat-text hd-cat-guide" onClick={() => guide(key, added)}
            aria-label={`${label}${added.length > 1 ? ` ${added.length}개` : ''} · 대시보드에서 찾기`} title="대시보드에서 이 위젯 찾기">
            <b>{label}{added.length > 1 && <span className="hd-cat-count num"> · {added.length}개</span>}</b>
            <small>{desc}</small>
          </button>
        ) : (
          <span className="hd-cat-text">
            <b>{label}</b>
            <small>{desc}</small>
          </span>
        )}
        <span className="hd-cat-actions">
          {isAdded ? (
            // 또 추가 대신 빼기: 여러 개면 맨 뒤에 넣은 것부터 빼요 (아래 안내에서 되돌릴 수 있어요)
            <button type="button" className="hd-cat-btn is-remove" onClick={() => onRemove(added[added.length - 1].id)}
              aria-label={`${label} 위젯 삭제`}>
              <Icon name="trash" size={13} /> 삭제
            </button>
          ) : (
            <button type="button" className="hd-cat-btn" disabled={full} onClick={() => onAdd(make)}>
              <Icon name="plus" size={13} /> 추가
            </button>
          )}
        </span>
      </li>
    )
  }

  return (
    <div className="hd-catalog">
      {full && <p className="hd-side-hint small">위젯은 {MAX_WIDGETS}개까지 넣을 수 있어요.</p>}
      {catalog(columns, personal).map((g) => (
        <section key={g.key} className="hd-cat-group">
          <h3>{g.label}</h3>
          <ul>
            {g.items.length
              ? g.items.map(item)
              : <li className="hd-side-hint small">보드를 불러오면 칸(백로그·진행 중 등)이 여기에 나와요.</li>}
          </ul>
        </section>
      ))}
    </div>
  )
}

function ArrangeThumb({ kind }) {
  const cells = {
    grid: [[8, 2], [4, 3], [4, 2], [8, 2], [4, 1]],
    rows: null,
    stack: null,
    cols2: null,
    cols3: null,
  }[kind]
  if (kind === 'grid') {
    return <span className="hd-thumb is-grid" aria-hidden="true">{cells.map(([c, r], i) => <i key={i} style={{ gridColumn: `span ${c}`, gridRow: `span ${r}` }} />)}</span>
  }
  if (kind === 'rows') return <span className="hd-thumb is-rows" aria-hidden="true"><i /><i /><i /><i /></span>
  if (kind === 'stack') return <span className="hd-thumb is-stack" aria-hidden="true"><i /><i /><i /></span>
  const n = kind === 'cols2' ? 2 : 3
  return (
    <span className="hd-thumb is-cols" style={{ '--n': n }} aria-hidden="true">
      {Array.from({ length: n }, (_, i) => <span key={i}><i style={{ height: 10 + (i % 2) * 6 }} /><i style={{ height: 14 - (i % 2) * 5 }} /></span>)}
    </span>
  )
}

function ArrangePanel({ personal, layout, setLayout, columns }) {
  return (
    <div className="hd-arrange">
      <section className="hd-side-sec">
        <h3>정렬 종류</h3>
        <div className="hd-arr-list" role="radiogroup" aria-label="정렬 종류">
          {ARRANGES.map((a) => (
            <button key={a.key} type="button" role="radio" aria-checked={layout.arrange === a.key}
              className={`hd-arr${layout.arrange === a.key ? ' is-on' : ''}`}
              onClick={() => setLayout((cur) => ({ ...cur, arrange: a.key }))}>
              <ArrangeThumb kind={a.key} />
              <span className="hd-arr-text"><b>{a.label}</b><small>{a.hint}</small></span>
            </button>
          ))}
        </div>
        {layout.arrange === 'grid' && (
          <label className="hd-check">
            <input type="checkbox" checked={layout.dense} onChange={(e) => setLayout((cur) => ({ ...cur, dense: e.target.checked }))} />
            빈칸 채우고 높낮이 맞추기 <span className="muted small">(끄면 놓은 순서와 원래 높이를 그대로 지켜요)</span>
          </label>
        )}
      </section>

      <section className="hd-side-sec">
        <h3>빠른 구성</h3>
        <div className="hd-preset-list">
          {presetsFor(personal).map((p) => (
            <button key={p.key} type="button" className={`hd-preset${layout.preset === p.key ? ' is-on' : ''}`}
              onClick={() => setLayout(presetLayout(p.key, columns, personal))}>
              <b>{p.label}</b>
              <small>{p.hint}</small>
            </button>
          ))}
        </div>
        {!layout.preset && <span className="pill accent hd-custom-pill">지금: 사용자 지정</span>}
      </section>
    </div>
  )
}

function Choices({ value, options, onPick }) {
  return (
    <div className="hd-chip-list">
      {options.map((o) => (
        <button key={String(o.key)} type="button" aria-pressed={value === o.key} className={`hd-chip${value === o.key ? ' is-on' : ''}`}
          onClick={() => onPick(o.key)}>{o.label}</button>
      ))}
    </div>
  )
}

function Check({ checked, label, onChange }) {
  return (
    <label className="hd-check">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      {label}
    </label>
  )
}

/** 종류마다 다른 설정 */
function TypeSettings({ widget, columns, measure, onCfg, onPatch }) {
  const cfg = widget.cfg
  switch (widget.type) {
    case 'summary':
      return (
        <section className="hd-side-sec">
          <h3>보여 줄 것</h3>
          <Check checked={cfg.identity} label="팀 이름 · 템플릿 · 역할" onChange={(identity) => onCfg({ identity })} />
          {cfg.identity && <Check checked={cfg.links} label="메뉴 바로가기 버튼" onChange={(links) => onCfg({ links })} />}
          <Check checked={cfg.deadline} label="최종 마감" onChange={(deadline) => onCfg({ deadline })} />
          <Check checked={cfg.columns} label="칸마다 카드 수" onChange={(v) => onCfg({ columns: v })} />
        </section>
      )
    case 'tasks':
      return (
        <section className="hd-side-sec">
          <h3>보여 줄 카드</h3>
          <Choices value={cfg.filter} options={TASK_FILTERS} onPick={(filter) => {
            // 정렬은 고른 카드에 맞게 (최근 완료면 완료 순)
            onPatch({
              ...(filter === 'done' ? { sort: 'done', rev: undefined } : widget.sort === 'done' ? { sort: 'due', rev: undefined } : {}),
              cfg: { ...cfg, filter, col: filter === 'column' ? cfg.col ?? columns[0]?.id ?? null : cfg.col },
            })
          }} />
          {cfg.filter === 'due' && (
            <>
              {!cfg.overdueOnly && (
                <Choices value={cfg.days} options={DUE_DAYS.map((d) => ({ key: d, label: `${d}일 안` }))} onPick={(days) => onCfg({ days })} />
              )}
              <Check checked={cfg.overdueOnly} label="기한 지난 것만" onChange={(overdueOnly) => onCfg({ overdueOnly })} />
            </>
          )}
          {cfg.filter === 'mine' && (
            <>
              {cfg.summary !== 'only' && <Check checked={cfg.includeDone} label="완료한 카드도" onChange={(includeDone) => onCfg({ includeDone })} />}
              <h3>내 일 요약</h3>
              <Choices value={cfg.summary} onPick={(summary) => onCfg({ summary })}
                options={[{ key: 'off', label: '없이' }, { key: 'top', label: '목록 위에' }, { key: 'only', label: '요약만' }]} />
            </>
          )}
          {cfg.filter === 'column' && (
            <select value={cfg.col ?? ''} aria-label="보드 칸" onChange={(e) => onCfg({ col: Number(e.target.value) })}>
              {!columns.some((c) => c.id === cfg.col) && <option value={cfg.col ?? ''}>없어진 칸</option>}
              {columns.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          )}
        </section>
      )
    case 'pomodoro':
      return (
        <section className="hd-side-sec">
          <TimerSettings cfg={cfg} onCfg={onCfg} />
          <p className="hd-side-hint small">편집을 마친 뒤에도 위젯의 <Icon name="settings" size={12} /> 버튼으로 바로 바꿀 수 있어요.</p>
          <p className="hd-side-hint small">끝나면 화면 오른쪽 아래에 알려 주고, 브라우저 알림을 허락하면 다른 탭을 보고 있어도 알려요. 다른 화면으로 가거나 새로고침해도 남은 시간은 이어져요.</p>
        </section>
      )
    case 'checklist':
      return (
        <section className="hd-side-sec">
          <h3>체크리스트</h3>
          <input value={cfg.title} maxLength={40} placeholder="제목 (기본: 체크리스트)" aria-label="체크리스트 제목"
            onChange={(e) => onCfg({ title: cleanText(e.target.value, 40) })} />
          <Check checked={cfg.hideDone} label="완료한 항목 숨기기" onChange={(hideDone) => onCfg({ hideDone })} />
          <p className="hd-side-hint small">항목 추가·체크는 편집을 마친 뒤 위젯에서 바로 해요.</p>
        </section>
      )
    case 'miniCalendar':
      return (
        <section className="hd-side-sec">
          <h3>미니 캘린더</h3>
          <Check checked={cfg.showTasks} label="할 일 마감 표시" onChange={(showTasks) => onCfg({ showTasks })} />
          <Check checked={cfg.showEvents} label="팀 일정 · 회의 표시" onChange={(showEvents) => onCfg({ showEvents })} />
        </section>
      )
    case 'dday':
      return (
        <section className="hd-side-sec">
          <h3>D-day</h3>
          <Choices value={cfg.source} options={[{ key: 'final', label: '팀 최종 마감' }, { key: 'custom', label: '직접 정하기' }]}
            onPick={(source) => onCfg({ source })} />
          {cfg.source === 'custom' && (
            <>
              <input value={cfg.label} maxLength={40} placeholder="D-day 이름" aria-label="D-day 이름"
                onChange={(e) => onCfg({ label: cleanText(e.target.value, 40) })} />
              <input type="date" value={cfg.date ?? ''} aria-label="D-day 날짜"
                onChange={(e) => onCfg({ date: isValidDate(e.target.value) ? e.target.value : null })} />
            </>
          )}
        </section>
      )
    case 'links':
      return (
        <section className="hd-side-sec">
          <h3>바로가기</h3>
          <Check checked={cfg.team} label="화면 바로가기 버튼 보이기" onChange={(team) => onCfg({ team })} />
          <p className="hd-side-hint small">어떤 버튼을 넣을지는 위젯의 ‘항목 편집’에서 골라요. 주소는 편집을 마친 뒤 위젯에서 넣고 고쳐요.</p>
        </section>
      )
    case 'notice':
      return (
        <section className="hd-side-sec">
          <h3>공지</h3>
          <Choices value={cfg.limit} options={[{ key: null, label: measure?.autoCount != null ? `자동 (지금 ${measure.autoCount}개)` : '자동' }, ...[1, 3, 5, 10].map((n) => ({ key: n, label: `${n}개` }))]} onPick={(limit) => onCfg({ limit })} />
          {cfg.limit != null && measure?.viewTier === 'xs' && <p className="hd-side-hint small">좁아서 요약으로 보여요. 너비를 넓히면 목록으로 보여요.</p>}
          <Check checked={cfg.mustOnly} label="필독만" onChange={(mustOnly) => onCfg({ mustOnly })} />
        </section>
      )
    case 'sticky':
      return (
        <section className="hd-side-sec">
          <h3>색</h3>
          <Choices value={cfg.color} options={STICKY_COLORS} onPick={(color) => onCfg({ color })} />
          <p className="hd-side-hint small">글은 편집을 마친 뒤 위젯에 바로 적어요.</p>
        </section>
      )
    default:
      return null
  }
}

function WidgetSettings({ widget, layout, columns, measure, onPatch, onCfg, onRemove, onMove }) {
  const known = isKnownType(widget.type)
  const sorts = known ? sortsFor(widget) : null
  const tie = sorts?.find((s) => s.key === widget.sort)?.tie
  const views = known && hasViews(widget)
  const canWidth = layout.arrange === 'grid' || layout.arrange === 'rows'
  const index = layout.widgets.findIndex((w) => w.id === widget.id)
  const last = layout.widgets.length - 1

  return (
    <div className="hd-settings">
      <div className="hd-settings-title">
        <span className="hd-cat-icon"><Icon name={widgetIcon(widget)} size={15} /></span>
        <span>
          <b>{widgetLabel(widget, columns)}</b>
          <small className="muted">{known ? WIDGETS[widget.type].desc : '이 버전에서는 볼 수 없어요. 그대로 두거나 뺄 수 있어요.'}</small>
        </span>
      </div>

      {known && <TypeSettings widget={widget} columns={columns} measure={measure} onCfg={onCfg} onPatch={onPatch} />}

      <section className="hd-side-sec">
        <h3>너비 <span className="muted num">{canWidth ? `${widget.w} / 12칸` : ''}</span></h3>
        {canWidth ? (
          <>
            <div className="hd-size-seg" role="radiogroup" aria-label="너비">
              {WIDTHS.map((s) => (
                <button key={s.w} type="button" role="radio" aria-checked={widget.w === s.w} title={s.title}
                  className={widget.w === s.w ? 'is-on' : ''} onClick={() => onPatch({ w: s.w })}>{s.label}</button>
              ))}
            </div>
            <input type="range" min={MIN_W} max={12} step={1} value={widget.w} aria-label="너비 (칸)"
              onChange={(e) => onPatch({ w: Number(e.target.value) })} />
          </>
        ) : (
          <p className="hd-side-hint small">세로 정렬 · 단 배치에서는 칸 너비에 맞춰져요. 너비를 바꾸려면 배치를 ‘자유 격자’나 ‘가로 정렬’로 바꾸세요.</p>
        )}
      </section>

      <section className="hd-side-sec">
        <h3>높이 <span className="muted num">{widget.h ? `${widget.h}px` : '내용에 맞춤'}</span></h3>
        <div className="hd-size-seg">
          <button type="button" className={!widget.h ? 'is-on' : ''} onClick={() => onPatch({ h: null })}>자동</button>
          {[240, 360, 480, 640].map((v) => (
            <button key={v} type="button" className={widget.h === v ? 'is-on' : ''} onClick={() => onPatch({ h: v })}>{v}</button>
          ))}
        </div>
        <input type="range" min={MIN_H} max={MAX_H} step={20} value={widget.h ?? 360} aria-label="높이 (px)"
          onChange={(e) => onPatch({ h: Number(e.target.value) })} />
      </section>

      {sorts && (
        <section className="hd-side-sec">
          <h3>정렬</h3>
          <div className="hd-chip-list">
            {sorts.map((s) => (
              <button key={s.key} type="button" className={`hd-chip${widget.sort === s.key ? ' is-on' : ''}`} aria-pressed={widget.sort === s.key}
                onClick={() => widget.sort !== s.key && onPatch({ sort: s.key, rev: undefined })}>{sortLabel(s, widget.rev && widget.sort === s.key)}</button>
            ))}
          </div>
          {sorts.find((s) => s.key === widget.sort)?.rev && <Check checked={!!widget.rev} label="순서 뒤집기" onChange={(on) => onPatch({ rev: on || undefined })} />}
          {tie && <p className="hd-side-hint small">{tie}</p>}
        </section>
      )}

      {views && (
        <section className="hd-side-sec">
          <h3>보기</h3>
          <div className="hd-size-seg">
            {VIEWS.map((v) => (
              <button key={v.key} type="button" className={widget.view === v.key ? 'is-on' : ''} onClick={() => onPatch({ view: v.key })}>
                {v.key === 'group' ? (widget.cfg.filter === 'column' ? '담당자별' : '칸별 묶음') : v.label}
              </button>
            ))}
          </div>
        </section>
      )}

      {(sorts || views) && (
        <section className="hd-side-sec">
          <h3>보여 줄 개수</h3>
          <div className="hd-size-seg">
            <button type="button" className={!widget.limit ? 'is-on' : ''} onClick={() => onPatch({ limit: null })}>
              자동{measure?.autoCount != null ? ` (지금 ${measure.autoCount}개)` : ''}
            </button>
            {(widget.type === 'upcoming' || widget.type === 'recentFiles' ? [1, 3, 5] : [3, 5, 8, 12, 20]).map((n) => (
              <button key={n} type="button" className={widget.limit === n ? 'is-on' : ''} onClick={() => onPatch({ limit: n })}>{n}</button>
            ))}
          </div>
          {widget.limit && measure?.viewTier === 'xs' && <p className="hd-side-hint small">좁아서 요약으로 보여요. 너비를 넓히면 목록으로 보여요.</p>}
        </section>
      )}

      <section className="hd-side-sec">
        <h3>위치</h3>
        <div className="hd-move-row">
          <button type="button" className="btn btn-secondary btn-sm" disabled={index === 0} onClick={() => onMove('first')}>맨 앞</button>
          <button type="button" className="btn btn-secondary btn-sm" disabled={index === 0} onClick={() => onMove(-1)}><Icon name="arrowLeft" size={13} /> 앞으로</button>
          <button type="button" className="btn btn-secondary btn-sm" disabled={index === last} onClick={() => onMove(1)}>뒤로 <Icon name="arrowRight" size={13} /></button>
          <button type="button" className="btn btn-secondary btn-sm" disabled={index === last} onClick={() => onMove('last')}>맨 뒤</button>
        </div>
      </section>

      <button type="button" className="btn btn-ghost btn-sm hd-remove-btn" onClick={onRemove}>
        <Icon name="trash" size={14} /> 대시보드에서 빼기
      </button>
    </div>
  )
}
