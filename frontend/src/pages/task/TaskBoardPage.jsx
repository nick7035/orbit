import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom'
import {
  DndContext,
  DragOverlay,
  KeyboardSensor,
  MouseSensor,
  TouchSensor,
  pointerWithin,
  rectIntersection,
  useDraggable,
  useDroppable,
  useSensor,
  useSensors,
} from '@dnd-kit/core'
import { api } from '../../api.js'
import { DISCARD } from '../../unsaved.jsx'
import { useLoginUser } from '../../auth.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import TaskDetailPanel from './TaskDetailPanel.jsx'
import TaskDropDialog from './TaskDropDialog.jsx'
import { ACTION_LABEL, canDragTask, dropRule } from './taskDrag.js'
import ContextMenu, { tidyMenu } from '../../components/ContextMenu.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { useWorkspace } from '../../components/AppShell.jsx'
import ContractStrip from '../project/ContractStrip.jsx'
import useNotices from '../../features/notice/useNotices.jsx'
import {
  PRIORITIES,
  PRIORITY_RANK,
  canReviewTask,
  formatDue,
  isMyProposal,
  isDueSoon,
  labelTone,
  priorityOf,
} from './taskCommon.js'
import './task-board.css'
import { APP_HOME } from '../../paths.js'
import { kstDayKey } from '../../format.js'

/**
 * 할 일 보드 (/teams/:teamId/board)
 * 할 일 → 진행 중 → 검토 중 → 완료 (설계: docs/할일검토.md)
 * 카드는 상세 창 버튼으로 옮기거나, 보드에서 끌어서 옮겨요. 끌기는 그 버튼을 대신 누르는 것뿐이라 규칙이 같아요 (taskDrag.js)
 *   마우스는 조금 끌면, 휴대폰은 꾹 누르면 잡혀요. 키보드는 스페이스로 들고 ←→ 로 칸을 고른 뒤 스페이스로 놓아요
 * - 팀장·관리자: 만들고 배정하기, 승인·반려·다시 열기
 * - 담당자: 시작·제출·제출 취소
 * - 팀원: 담당자 없이 할 일 제안
 * 보드/목록 보기, 담당자·우선순위·라벨 필터, 정렬·묶기, 카드를 누르면 넓은 상세 창 (Plane 참고)
 * 칸·카드 모양은 Kibo UI Kanban 참고: 옅은 칸 바탕 + 단계 점·개수, 카드는 제목과 담당자 → 번호·우선순위·마감 → 라벨 → 체크리스트
 */
export default function TaskBoardPage() {
  const location = useLocation()
  const { teamId } = useParams()
  const user = useLoginUser()

  if (!user) {
    return (
      <main className="page">
        <section className="sheet empty-state">
          <h2>할 일 보드</h2>
          <p className="muted">로그인한 팀원만 볼 수 있어요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent(location.pathname + location.search)}`}>
            로그인
          </Link>
        </section>
      </main>
    )
  }
  return <Board key={teamId} teamId={teamId} meId={user.id} />
}

/** base: 고치기 창을 열 때의 값. 서버가 이걸로 그 사이 남이 고친 칸을 알아봐요 (담당자는 여기서 안 바뀌어요) */
function toPayload({ title, description, assigneeId, dueDate, base }) {
  return {
    title,
    description,
    assigneeId: assigneeId ? Number(assigneeId) : null,
    dueDate: dueDate || null,
    base: base && { ...base, dueDate: base.dueDate || null },
  }
}

/** 카드 한 장을 다른 칸 맨 아래로 (화면에서만). 이미 그 칸이면 그대로예요 */
function moveCard(columns, taskId, toStage) {
  const task = columns.flatMap((c) => c.tasks).find((t) => t.id === taskId)
  if (!task || task.stage === toStage) return columns
  return columns.map((c) => {
    const rest = c.tasks.filter((t) => t.id !== taskId)
    return { ...c, tasks: c.stage === toStage ? [...rest, { ...task, stage: toStage }] : rest }
  })
}

/** 보기 설정(보드/목록, 정렬, 묶기)은 팀마다 이 브라우저에 기억해요 */
function useStoredState(key, initial) {
  const [value, setValue] = useState(() => {
    try {
      return window.localStorage.getItem(key) ?? initial
    } catch {
      return initial
    }
  })
  const set = (v) => {
    setValue(v)
    try {
      window.localStorage.setItem(key, v)
    } catch {
      // 저장이 막힌 브라우저면 이번만 기억해요
    }
  }
  return [value, set]
}

const SORTS = [
  { key: 'manual', label: '기본 순서' },
  { key: 'due', label: '마감 빠른 순' },
  { key: 'priority', label: '우선순위 높은 순' },
  { key: 'created', label: '최근 만든 순' },
]

function sortTasks(tasks, sort) {
  const list = [...tasks]
  if (sort === 'due') list.sort((a, b) => (a.dueDate ?? '9999').localeCompare(b.dueDate ?? '9999') || a.number - b.number)
  else if (sort === 'priority') list.sort((a, b) => PRIORITY_RANK[a.priority ?? 'NONE'] - PRIORITY_RANK[b.priority ?? 'NONE'] || a.number - b.number)
  else if (sort === 'created') list.sort((a, b) => b.number - a.number)
  return list
}

function Board({ teamId, meId }) {
  // 개인 공간은 나 혼자라 담당자를 고르지 않아요 (board.me.personal 로 규칙·카드·상세 창이 같이 봐요)
  const { teams } = useWorkspace()
  const contractId = teams?.find((t) => String(t.id) === String(teamId))?.contractId // [외주] 팀 공간이면
  const [loaded, setBoard] = useState(null)
  const personal = loaded?.me.personal ?? !!teams?.find((t) => String(t.id) === String(teamId))?.personal
  const board = useMemo(() => (loaded ? { ...loaded, me: { ...loaded.me, personal } } : null), [loaded, personal])
  const [selectedId, setSelectedId] = useState(null)
  const [cardMenu, setCardMenu] = useState(null) // 카드 우클릭 메뉴 { task, x, y }
  const [filter, setFilter] = useState('all') // all | mine | due | review
  const [assigneeFilter, setAssigneeFilter] = useState('') // '' | none | 사람 id
  const [priorityFilter, setPriorityFilter] = useState('')
  const [searchText, setSearchText] = useState('')
  const [labelFilter, setLabelFilter] = useState('')
  const [timeline, setTimeline] = useState(null)
  const [sort, setSort] = useStoredState(`orbit.board.${teamId}.sort`, 'manual')
  const [showAdd, setShowAdd] = useState(false)
  const [error, setError] = useState('')
  const dialog = useAsk()
  const notices = useNotices(teamId)

  // 끌어서 옮기기: 마우스는 6px 끌면, 휴대폰은 0.25초 꾹 누르면, 키보드는 스페이스로 잡아요
  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: { distance: 6 } }),
    useSensor(TouchSensor, { activationConstraint: { delay: 250, tolerance: 8 } }),
    useSensor(KeyboardSensor, { keyboardCodes: DRAG_KEYS, coordinateGetter: columnCoordinates }),
  )
  const [draggingId, setDraggingId] = useState(null)
  const [dropping, setDropping] = useState(null) // { taskId, action } 놓은 뒤 더 받을 게 있을 때 여는 창
  const [toast, setToast] = useState('')
  const dragEndedAt = useRef(0) // 놓은 직후의 클릭으로 상세 창이 열리지 않게
  useEffect(() => {
    if (!toast) return
    const t = setTimeout(() => setToast(''), 3500)
    return () => clearTimeout(t)
  }, [toast])

  // 여러 장 선택: 고른 카드를 한꺼번에 다른 칸으로 옮기거나 지워요.
  //   '여러 장 선택' 버튼·카드 우클릭 메뉴로 켜거나, 카드를 Ctrl(⌘)·Shift 를 누른 채 눌러도 켜져요. Esc 로 끝내요
  const [picking, setPicking] = useState(false)
  const [picked, setPicked] = useState(() => new Set()) // 고른 카드 id
  const [bulkBusy, setBulkBusy] = useState(false)
  const stopPicking = useCallback(() => {
    setPicking(false)
    setPicked(new Set())
  }, [])
  const togglePick = (taskId) => setPicked((prev) => {
    const next = new Set(prev)
    if (next.has(taskId)) next.delete(taskId)
    else next.add(taskId)
    return next
  })
  useEffect(() => {
    if (!picking) return undefined
    const onKey = (e) => {
      // 확인 창이 떠 있으면 그 창의 Esc 예요
      if (e.key === 'Escape' && !e.defaultPrevented && !document.querySelector('[role="dialog"]')) stopPicking()
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [picking, stopPicking])

  // 요청을 여러 번 보내면 늦게 온 옛 답이 새 화면을 덮지 않게 마지막 답만 써요
  const loadSeq = useRef(0)
  // 서버 답을 기다리는 카드 (카드 번호 → 옮긴 칸). 그 사이 보드를 다시 받아도 옮긴 자리에 둬요
  const moving = useRef(new Map())
  /** 보드를 다시 받아요. keepError: 방금 띄운 실패 안내를 지우지 않아요 (옮기기 실패 뒤 되돌릴 때). 성공하면 true */
  const load = useCallback(async ({ keepError = false } = {}) => {
    const seq = ++loadSeq.current
    try {
      const data = await api(`/api/teams/${teamId}/board`)
      if (seq !== loadSeq.current) return true
      if (!data?.me || data.columns?.some((c) => !c.stage)) {
        setBoard(null)
        setError('보드 정보를 불러오지 못했어요. 잠시 뒤 새로고침해 주세요.')
        return false
      }
      let columns = data.columns
      moving.current.forEach((stage, id) => { columns = moveCard(columns, id, stage) })
      setBoard({ ...data, columns, labels: data.labels ?? [] })
      if (!keepError) setError('')
      api(`/api/teams/${teamId}/timeline`).then(setTimeline).catch(() => setTimeline(null))
      return true
    } catch (e) {
      if (seq !== loadSeq.current) return true
      if (!keepError) setError(e.message)
      return false
    }
  }, [teamId])

  useEffect(() => {
    load()
  }, [load])

  const [flashId, setFlashId] = useState(null)
  // 상세 창에 쓰던 글이 있으면 닫거나 다른 카드로 바꾸기 전에 물어봐요
  const unsaved = useRef(new Set()).current
  const selectedRef = useRef(null)
  selectedRef.current = selectedId
  const confirmLeave = dialog.confirm
  const selectTask = useCallback(async (taskId) => {
    if (taskId === selectedRef.current) return
    if (unsaved.size && !(await confirmLeave(DISCARD))) return
    setSelectedId(taskId)
  }, [unsaved, confirmLeave])
  const openTask = useCallback((taskId) => {
    selectTask(taskId)
    setFlashId(taskId)
  }, [selectTask])
  const closeTask = useCallback(() => selectTask(null), [selectTask])

  useEffect(() => {
    if (!flashId) return
    const scroll = setTimeout(() => {
      document.querySelector(`[data-task-id="${flashId}"]`)?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    }, 300)
    const clear = setTimeout(() => setFlashId(null), 1800)
    return () => {
      clearTimeout(scroll)
      clearTimeout(clear)
    }
  }, [flashId])

  const [searchParams, setSearchParams] = useSearchParams()
  const location = useLocation()
  const handledLink = useRef('')
  useEffect(() => {
    if (!board) return
    const key = location.search + location.hash
    if (handledLink.current === key) return
    handledLink.current = key

    if (searchParams.has('view')) {
      // 예전 주소(?view=list · ?view=timeline)는 보드로 열어요
      searchParams.delete('view')
      setSearchParams(searchParams, { replace: true })
    }
    const taskId = Number(searchParams.get('task'))
    if (taskId) {
      const exists = board.columns.some((c) => c.tasks.some((t) => t.id === taskId))
      if (exists) openTask(taskId)
      else setError('그 카드를 찾을 수 없어요. 삭제됐을 수 있어요.')
      searchParams.delete('task')
      setSearchParams(searchParams, { replace: true })
    }
  }, [board, location.search, location.hash, searchParams, setSearchParams, openTask])

  // ?milestone= : 커뮤니티에서 설계도를 발사하고 들어오면 그 마일스톤의 카드만 보여요.
  // 카드의 마일스톤은 타임라인(taskMilestones)으로 봐요. 없는 마일스톤이면 거르지 않고 주소에서 지워요
  const milestoneParam = Number(searchParams.get('milestone')) || null
  useEffect(() => {
    if (!milestoneParam || !timeline) return
    if (!(timeline.milestones ?? []).some((m) => m.id === milestoneParam)) {
      searchParams.delete('milestone')
      setSearchParams(searchParams, { replace: true })
    }
  }, [milestoneParam, timeline, searchParams, setSearchParams])
  // 필터 메뉴에서 마일스톤을 고르면 같은 주소 값(?milestone=)을 바꿔요
  const setMilestone = (id) => {
    if (id) searchParams.set('milestone', String(id))
    else searchParams.delete('milestone')
    setSearchParams(searchParams, { replace: true })
  }
  const clearMilestone = () => setMilestone(null)

  /** report 를 넘기면 오류를 보드 위 대신 그쪽(열려 있는 창·폼)에 보여요. 창에 가려서 못 보는 일이 없게 */
  const run = async (request, report) => {
    try {
      await request()
      await load()
      return true
    } catch (e) {
      // 409: 그 사이 다른 사람이 바꿨어요. 바뀐 모습을 바로 보여 줘요
      if (e.status === 409) {
        await load({ keepError: true })
        bumpHistory()
      }
      if (report) report(e.message || '저장하지 못했어요. 잠시 뒤 다시 해 주세요.')
      else setError(e.message)
      return false
    }
  }

  const [historyVersion, setHistoryVersion] = useState(0)
  const bumpHistory = () => setHistoryVersion((v) => v + 1)

  const createTask = (fields) =>
    run(() => api(`/api/teams/${teamId}/tasks`, {
      method: 'POST',
      body: JSON.stringify({ ...toPayload(fields), startDate: fields.startDate || null }),
    }))

  const updateTask = (taskId, fields, report) =>
    run(() => api(`/api/teams/${teamId}/tasks/${taskId}`, { method: 'PATCH', body: JSON.stringify(toPayload(fields)) }), report)
      .then((ok) => {
        if (ok) bumpHistory()
        return ok
      })

  // 단계 바꾸기: start · complete · submit · cancel-submit · approve · reject · reopen
  const stepTask = async (taskId, action, body, report) => {
    const ok = await run(() => api(`/api/teams/${teamId}/tasks/${taskId}/${action}`, {
      method: 'POST',
      body: body ? JSON.stringify(body) : undefined,
    }), report)
    if (ok) bumpHistory()
    return ok
  }

  /** 실패하면 오류 문구, 되면 null 을 돌려줘서 그 칸 바로 아래에 보여 줘요 */
  const quiet = async (request) => {
    try {
      await request()
      await load()
      bumpHistory()
      return null
    } catch (e) {
      return e.message || '저장하지 못했어요. 잠시 뒤 다시 해 주세요.'
    }
  }

  // 담당자 배정 (팀장·관리자). 배정하면 서버가 바로 진행 중으로 옮겨요
  const assignTask = (taskId, assigneeId) => quiet(() => api(`/api/teams/${teamId}/tasks/${taskId}/assignee`, {
    method: 'PATCH',
    body: JSON.stringify({ assigneeId: assigneeId ? Number(assigneeId) : null }),
  }))

  // 우선순위·라벨·시작일·마감일
  const saveProperties = (taskId, payload) => quiet(() => api(`/api/teams/${teamId}/tasks/${taskId}/properties`, {
    method: 'PATCH',
    body: JSON.stringify(payload),
  }))


  const deleteTask = async (task) => {
    const ok = await dialog.confirm({
      title: `#${task.number} 카드를 삭제할까요?`,
      description: '삭제한 카드는 되돌릴 수 없어요.',
      confirmText: '삭제',
      danger: true,
    })
    if (!ok) return
    const deleted = await run(() => api(`/api/teams/${teamId}/tasks/${task.id}`, { method: 'DELETE' }))
    if (deleted) setSelectedId(null)
  }

  const stats = useMemo(() => {
    if (!board) return { total: 0, done: 0, pct: 0, mine: 0, mineDone: 0, minePct: 0, dueCount: 0, reviewCount: 0 }
    let total = 0
    let done = 0
    let mine = 0
    let mineDone = 0
    let dueCount = 0
    let reviewCount = 0
    for (const c of board.columns) {
      for (const t of c.tasks) {
        total++
        if (t.stage === 'REVIEW' && canReviewTask(t, board.me)) reviewCount++
        if (c.done) done++
        if (String(t.assigneeId) === String(meId)) {
          mine++
          if (c.done) mineDone++
        }
        if (!c.done && isDueSoon(t)) dueCount++
      }
    }
    return {
      total,
      done,
      pct: total ? Math.round((done / total) * 100) : 0,
      mine,
      mineDone,
      minePct: mine ? Math.round((mineDone / mine) * 100) : 0,
      dueCount,
      reviewCount,
    }
  }, [board, meId])

  if (!board) {
    return (
      <main className="page">
        {error ? (
          <section className="sheet empty-state">
            <p className="error-banner" role="alert">{error}</p>
            <div className="row center">
              <button type="button" className="btn btn-primary" onClick={() => { setError(''); load() }}>다시 시도</button>
              <Link className="btn btn-secondary" to={APP_HOME}>홈으로</Link>
            </div>
          </section>
        ) : (
          <section className="sheet empty-state">
            <p className="muted">보드를 불러오는 중…</p>
          </section>
        )}
      </main>
    )
  }

  const allTasks = board.columns.flatMap((c) => c.tasks)
  const selected = allTasks.find((t) => t.id === selectedId) || null
  const milestone = milestoneParam && timeline ? (timeline.milestones ?? []).find((m) => m.id === milestoneParam) ?? null : null
  const inMilestone = milestone
    ? new Set((timeline.taskMilestones ?? []).filter((x) => x.milestoneId === milestone.id).map((x) => x.taskId))
    : null
  const keyword = searchText.trim().toLowerCase()
  const show = (t) => {
    if (keyword && ![t.title, t.assigneeName, '#' + t.number, ...(t.labels ?? [])]
      .some((value) => String(value ?? '').toLowerCase().includes(keyword))) return false
    if (inMilestone && !inMilestone.has(t.id)) return false
    if (filter === 'mine' && String(t.assigneeId) !== String(meId)) return false
    if (filter === 'due' && (t.stage === 'DONE' || !isDueSoon(t))) return false
    if (filter === 'review' && !(t.stage === 'REVIEW' && canReviewTask(t, board.me))) return false
    if (assigneeFilter === 'none' && t.assigneeId) return false
    if (assigneeFilter && assigneeFilter !== 'none' && String(t.assigneeId) !== assigneeFilter) return false
    if (priorityFilter && (t.priority ?? 'NONE') !== priorityFilter) return false
    if (labelFilter && !(t.labels ?? []).includes(labelFilter)) return false
    return true
  }
  const filtering = keyword || assigneeFilter || priorityFilter || labelFilter || milestone
  const visibleCount = allTasks.filter(show).length

  // ── 끌어서 옮기기 ───────────────────────────────────────
  const findTask = (id) => allTasks.find((t) => t.id === id)
  const dragging = draggingId != null ? findTask(draggingId) ?? null : null
  const columnName = (stage) => board.columns.find((c) => c.stage === stage)?.name ?? stage

  /** 서버 답을 기다리지 않고 카드를 먼저 옮겨 보여요. 실패하면 load() 로 되돌려요 */
  /** 칸 이름 바꾸기 (팀장·관리자). 이름만 바뀌고 칸의 단계·순서는 그대로예요 */
  const renameColumn = async (column) => {
    const name = await dialog.ask({
      title: '칸 이름 바꾸기',
      description: `이름만 바뀌어요. 이 칸은 그대로 '${STAGE_NAMES[column.stage] ?? column.stage}' 단계예요.`,
      label: '칸 이름', defaultValue: column.name, confirmText: '바꾸기', icon: 'edit', maxLength: 50,
    })
    const next = name?.trim()
    if (!next || next === column.name) return
    try {
      const saved = await api(`/api/teams/${teamId}/columns/${column.id}`, { method: 'PATCH', body: JSON.stringify({ name: next }) })
      setBoard((b) => (b ? { ...b, columns: b.columns.map((c) => (c.id === saved.id ? { ...c, name: saved.name } : c)) } : b))
    } catch (e) {
      setError(e.message)
    }
  }

  const moveLocal = (taskId, toStage) => setBoard((b) => ({ ...b, columns: moveCard(b.columns, taskId, toStage) }))

  /**
   * 카드를 먼저 옮겨 보이고 저장해요. request 는 되면 true 를 돌려줘요.
   * 실패하면 서버 값으로 되돌리고, 그것도 못 받으면 이 카드만 원래 칸으로 (다른 카드와 실패 안내는 그대로 둬요)
   */
  const moveAndSave = async (task, toStage, request) => {
    moving.current.set(task.id, toStage)
    moveLocal(task.id, toStage)
    const ok = await request()
    moving.current.delete(task.id)
    if (!ok && !(await load({ keepError: true }))) moveLocal(task.id, task.stage)
  }
  const assignOrTell = async (taskId, assigneeId) => {
    const failed = await assignTask(taskId, assigneeId)
    if (failed) setError(failed)
    return !failed
  }

  const applyDrop = async (task, action, toStage) => {
    // 같은 카드를 저장이 끝나기 전에 또 옮기면 순서가 뒤바뀔 수 있어요
    if (moving.current.has(task.id)) {
      setToast('이 카드를 옮기는 중이에요. 잠시만 기다려 주세요')
      return
    }
    if (action === 'start' || action === 'complete') {
      moveAndSave(task, toStage, () => stepTask(task.id, action))
    } else if (action === 'take' || action === 'untake') {
      // 검토 중이던 카드를 되돌리면 제출이 지워져서 그때만 물어봐요
      if (action === 'untake' && task.stage === 'REVIEW') {
        const yes = await dialog.confirm({
          title: `#${task.number} 카드를 '${columnName(toStage)}' 칸으로 되돌릴까요?`,
          description: '검토 중이던 제출이 지워져요.',
          confirmText: '되돌리기',
          danger: true,
        })
        if (!yes) return
      }
      moveAndSave(task, toStage, () => assignOrTell(task.id, action === 'take' ? meId : ''))
    } else if (action === 'cancel-submit') {
      const yes = await dialog.confirm({
        title: `#${task.number} 제출을 취소할까요?`,
        description: '검토 요청을 거두고 진행 중으로 돌아가요. 고친 뒤 다시 제출하면 돼요.',
        confirmText: '제출 취소',
      })
      if (!yes) return
      moveAndSave(task, toStage, () => stepTask(task.id, 'cancel-submit'))
    } else if (action === 'unassign') {
      const yes = await dialog.confirm({
        title: `#${task.number} 담당자를 뺄까요?`,
        description: `${task.assigneeName ?? '담당자'}님을 담당에서 빼고 할 일 칸으로 돌려요.`
          + (task.stage === 'REVIEW' ? ' 검토 중이던 제출도 지워져요.' : ''),
        confirmText: '담당자 빼기',
        danger: true,
      })
      if (!yes) return
      moveAndSave(task, toStage, () => assignOrTell(task.id, ''))
    } else {
      setDropping({ taskId: task.id, action })
    }
  }

  const onDragStart = ({ active, activatorEvent }) => {
    setDraggingId(active.id)
    // 꾹 눌러 잡히면 살짝 진동 (브라우저는 화면을 한 번이라도 누른 뒤에만 진동을 허락해요)
    if (typeof TouchEvent !== 'undefined' && activatorEvent instanceof TouchEvent
      && navigator.userActivation?.hasBeenActive) navigator.vibrate?.(12)
  }
  const onDragEnd = ({ active, over }) => {
    dragEndedAt.current = Date.now()
    setDraggingId(null)
    const task = findTask(active.id)
    if (!task || !over) return
    const rule = dropRule(task, over.id, board.me)
    if (!rule) return
    if (!rule.ok) {
      setToast(rule.reason)
      return
    }
    applyDrop(task, rule.action, over.id)
  }
  const onDragCancel = () => {
    dragEndedAt.current = Date.now()
    setDraggingId(null)
  }
  const openCard = (taskId) => {
    if (Date.now() - dragEndedAt.current < 300) return
    selectTask(taskId)
  }
  /** 카드를 눌렀을 때: 고르는 중이거나 Ctrl(⌘)·Shift 를 누르고 있으면 고르기, 아니면 상세 창 */
  const clickCard = (task, e) => {
    if (picking || e.ctrlKey || e.metaKey || e.shiftKey) {
      e.preventDefault()
      setPicking(true)
      togglePick(task.id)
      return
    }
    openCard(task.id)
  }

  // ---------------------------------------------------------- 여러 장 한꺼번에
  // 고른 뒤 필터를 바꿔 안 보이게 된 카드는 세지도, 옮기거나 지우지도 않아요
  const visibleTasks = allTasks.filter(show)
  const pickedTasks = visibleTasks.filter((t) => picked.has(t.id))
  const allVisiblePicked = visibleTasks.length > 0 && visibleTasks.every((t) => picked.has(t.id))
  const pickAllVisible = () => setPicked(allVisiblePicked ? new Set() : new Set(visibleTasks.map((t) => t.id)))

  /** 한꺼번에 옮기기: 끌어서 놓는 것과 같은 규칙. 담당자·제출 내용·반려 이유처럼 카드마다 따로 받아야 하는 건 빼요 */
  const bulkMove = async (stage) => {
    const name = columnName(stage)
    const go = []
    const skip = []
    for (const t of pickedTasks) {
      const rule = dropRule(t, stage, board.me)
      if (!rule) continue // 이미 그 칸
      if (rule.ok && BULK_ACTIONS.has(rule.action)) go.push({ task: t, action: rule.action })
      else skip.push({ task: t, reason: rule.ok ? BULK_ONE_BY_ONE[rule.action] : rule.reason })
    }
    if (!go.length) {
      setToast(skip.length ? `'${name}' 칸으로 옮길 수 있는 카드가 없어요. ${skip[0].reason}` : `선택한 카드가 모두 이미 '${name}' 칸에 있어요`)
      return
    }
    const unassigning = go.some((x) => x.action === 'unassign')
    const losing = go.some((x) => x.action === 'untake' && x.task.stage === 'REVIEW')
    const ok = await dialog.confirm({
      title: `카드 ${go.length}개를 '${name}' 칸으로 옮길까요?`,
      description: [
        go.map((x) => `#${x.task.number}`).join(', '),
        unassigning && `담당자를 빼고 '${name}' 칸으로 돌려요. 검토 중이던 제출은 지워져요.`,
        losing && '검토 중이던 제출은 지워져요.',
        skip.length > 0 && `옮길 수 없는 ${skip.length}개는 그대로 둬요.\n${skip.map((x) => `#${x.task.number} ${x.reason}`).join('\n')}`,
      ].filter(Boolean).join('\n\n'),
      confirmText: '옮기기',
      danger: unassigning || losing,
    })
    if (!ok) return
    setBulkBusy(true)
    const failed = []
    for (const { task: t, action } of go) {
      try {
        if (action === 'unassign' || action === 'untake' || action === 'take') {
          await api(`/api/teams/${teamId}/tasks/${t.id}/assignee`, {
            method: 'PATCH',
            body: JSON.stringify({ assigneeId: action === 'take' ? Number(meId) : null }),
          })
        } else {
          await api(`/api/teams/${teamId}/tasks/${t.id}/${action}`, {
            method: 'POST',
            body: action === 'approve' ? JSON.stringify({ message: null, submissionId: t.submissionId })
              : action === 'reopen' ? JSON.stringify({ message: null }) : undefined,
          })
        }
      } catch (e) {
        failed.push(`#${t.number} ${e.message || '저장하지 못했어요'}`)
      }
    }
    await load({ keepError: true })
    bumpHistory()
    setBulkBusy(false)
    if (failed.length) {
      setError(`${failed.length}개는 옮기지 못했어요. ${failed.join(' · ')}`)
    } else {
      setError('')
      setToast({ text: `카드 ${go.length}개를 '${name}' 칸으로 옮겼어요`, icon: 'check' })
      stopPicking()
    }
  }

  /** 한꺼번에 지우기: 지울 수 있는 카드(팀장·관리자, 또는 내가 제안한 카드)만 */
  const bulkDelete = async () => {
    const can = pickedTasks.filter((t) => board.me.canManage || isMyProposal(t, board.me))
    if (!can.length) {
      setToast('지울 수 있는 카드가 없어요. 팀장·관리자, 또는 내가 제안한 카드만 지울 수 있어요')
      return
    }
    const cant = pickedTasks.length - can.length
    const ok = await dialog.confirm({
      title: `카드 ${can.length}개를 삭제할까요?`,
      description: [
        can.map((t) => `#${t.number}`).join(', '),
        '삭제한 카드는 되돌릴 수 없어요.',
        cant > 0 && `지울 권한이 없는 ${cant}개는 그대로 둬요.`,
      ].filter(Boolean).join('\n\n'),
      confirmText: '삭제',
      danger: true,
    })
    if (!ok) return
    setBulkBusy(true)
    const failed = []
    for (const t of can) {
      try {
        await api(`/api/teams/${teamId}/tasks/${t.id}`, { method: 'DELETE' })
      } catch (e) {
        failed.push(`#${t.number} ${e.message || '삭제하지 못했어요'}`)
      }
    }
    if (can.some((t) => t.id === selectedId)) setSelectedId(null)
    await load({ keepError: true })
    setBulkBusy(false)
    if (failed.length) {
      setError(`${failed.length}개는 삭제하지 못했어요. ${failed.join(' · ')}`)
    } else {
      setError('')
      setToast({ text: `카드 ${can.length}개를 삭제했어요`, icon: 'check' })
      stopPicking()
    }
  }

  // ---------------------------------------------------------- 카드 우클릭 메뉴 (상태는 맨 위 cardMenu)
  const openCardMenu = (task, e) => {
    e.preventDefault()
    // 키보드(메뉴 키·Shift+F10)는 좌표가 0 이라 카드 오른쪽 위에서 열어요
    const r = e.currentTarget.getBoundingClientRect()
    setCardMenu({ task, x: e.clientX || r.right - 8, y: e.clientY || r.top + 8 })
  }
  const cardItems = (task) => {
    const moves = board.columns
      .map((c) => ({ c, rule: dropRule(task, c.stage, board.me) }))
      .filter((x) => x.rule?.ok)
      .map(({ c, rule }) => ({
        key: `move-${c.stage}`,
        label: `${ACTION_LABEL[rule.action] ?? '옮기기'} → ${c.name}`,
        icon: 'arrowRight',
        onSelect: () => applyDrop(task, rule.action, c.stage),
      }))
    const mine = String(task.assigneeId) === String(meId)
    return tidyMenu([
      { key: 'open', label: '열기', icon: 'eye', hint: 'Enter', onSelect: () => selectTask(task.id) },
      {
        key: 'pick', label: picked.has(task.id) ? '선택 풀기' : '여러 장 선택', icon: 'check', hint: 'Ctrl+클릭',
        onSelect: () => { setPicking(true); togglePick(task.id) },
      },
      { divider: true },
      { title: '단계 옮기기' },
      ...moves,
      { divider: true },
      { title: '이 카드처럼 보기' },
      task.assigneeId && {
        key: 'same-person', label: mine ? '내 카드만' : `${task.assigneeName ?? '담당자'}님 카드만`, icon: 'user',
        disabled: assigneeFilter === String(task.assigneeId),
        onSelect: () => { setFilter('all'); setAssigneeFilter(String(task.assigneeId)) },
      },
      task.priority && task.priority !== 'NONE' && {
        key: 'same-pri', label: `우선순위 ${priorityOf(task.priority).label}만`, icon: priorityOf(task.priority).icon,
        disabled: priorityFilter === task.priority, onSelect: () => setPriorityFilter(task.priority),
      },
      ...(task.labels ?? []).slice(0, 3).map((l) => ({
        key: `same-label-${l}`, label: `라벨 '${l}'만`, icon: 'tag', disabled: labelFilter === l, onSelect: () => setLabelFilter(l),
      })),
      (board.me.canManage || isMyProposal(task, board.me)) && { divider: true },
      (board.me.canManage || isMyProposal(task, board.me)) && {
        key: 'delete', label: '삭제…', icon: 'trash', danger: true, onSelect: () => deleteTask(task),
      },
    ])
  }

  // ---------------------------------------------------------- 보드 버튼 우클릭 메뉴
  const clearFilters = () => {
    setSearchText('')
    setAssigneeFilter('')
    setPriorityFilter('')
    setLabelFilter('')
    if (milestone) clearMilestone()
  }
  const QUICK = [
    ['all', '전체', stats.total],
    ['mine', '내 할 일', stats.mine],
    ['due', '마감 임박', stats.dueCount],
    ...(board.me.canManage ? [['review', '검토할 일', stats.reviewCount]] : []),
  ]
  const addLabel = board.me.canManage ? '할 일 추가' : '할 일 제안'
  const boardMenus = {
    // 페이지 어디서든: 추가 · 필터 지우기 · 새로고침
    page: (t) => ({
      title: '할 일 보드',
      items: [
        !t.closest('.tb-add-trigger') && !showAdd && { key: 'add', label: addLabel, icon: 'plus', onSelect: () => setShowAdd(true) },
        (filtering || filter !== 'all') && { key: 'reset', label: '모든 카드 보기', icon: 'restore', onSelect: () => { setFilter('all'); clearFilters() } },
        { key: 'reload', label: '보드 새로고침', icon: 'refresh', onSelect: load },
      ],
    }),
    add: () => ({
      title: addLabel,
      items: [
        showAdd
          ? { key: 'close', label: '입력 창 닫기', icon: 'close', onSelect: () => setShowAdd(false) }
          : { key: 'add', label: `${addLabel} 창 열기`, icon: 'plus', onSelect: () => setShowAdd(true) },
      ],
    }),
    quick: () => ({
      title: '빠른 필터',
      items: QUICK.map(([key, label, count]) => ({
        key: `q-${key}`, label: `${label} (${count})`, icon: filter === key ? 'check' : undefined,
        disabled: filter === key, onSelect: () => setFilter(key),
      })),
    }),
    filter: () => ({
      title: '필터',
      items: [
        { key: 'f-me', label: '내가 맡은 카드만', icon: assigneeFilter === String(meId) ? 'check' : 'user', disabled: assigneeFilter === String(meId), onSelect: () => setAssigneeFilter(String(meId)) },
        { key: 'f-none', label: '담당자 없는 카드만', icon: assigneeFilter === 'none' ? 'check' : 'user', disabled: assigneeFilter === 'none', onSelect: () => setAssigneeFilter('none') },
        { divider: true },
        ...PRIORITIES.filter((pr) => pr.key !== 'NONE').map((pr) => ({
          key: `f-${pr.key}`, label: `우선순위 ${pr.label}`, icon: priorityFilter === pr.key ? 'check' : pr.icon,
          disabled: priorityFilter === pr.key, onSelect: () => setPriorityFilter(pr.key),
        })),
        { divider: true },
        { key: 'f-clear', label: '필터 모두 지우기', icon: 'close', disabled: !filtering, onSelect: clearFilters },
      ],
    }),
    sort: () => ({
      title: '정렬',
      items: SORTS.map((o) => ({
        key: `s-${o.key}`, label: o.label, icon: sort === o.key ? 'check' : undefined, disabled: sort === o.key, onSelect: () => setSort(o.key),
      })),
    }),
    chip: (clear) => () => ({
      title: '적용된 필터',
      items: [
        { key: 'c-one', label: '이 조건 빼기', icon: 'close', onSelect: clear },
        { key: 'c-all', label: '필터 모두 지우기', icon: 'close', onSelect: clearFilters },
      ],
    }),
  }

  // 화면 읽기 프로그램 안내 (키보드로 옮길 때)
  const ruleText = (taskId, stage) => {
    const task = findTask(taskId)
    const rule = task && dropRule(task, stage, board.me)
    return !rule ? '지금 칸이에요' : rule.ok ? rule.hint : `놓을 수 없어요. ${rule.reason}`
  }
  const accessibility = {
    screenReaderInstructions: { draggable: DRAG_HELP },
    announcements: {
      onDragStart: ({ active }) => `#${findTask(active.id)?.number ?? ''} 카드를 들었어요. ${DRAG_HELP}`,
      onDragOver: ({ active, over }) => (over ? `${columnName(over.id)} 칸 위예요. ${ruleText(active.id, over.id)}` : '놓을 칸 밖이에요'),
      onDragEnd: ({ over }) => (over ? `${columnName(over.id)} 칸에 놓았어요` : '제자리에 놓았어요'),
      onDragCancel: () => '옮기기를 취소했어요',
    },
  }
  const droppingTask = dropping ? findTask(dropping.taskId) : null

  return (
    <main className="page full tb-page" ref={menuScope(boardMenus.page)}>
      {contractId && <ContractStrip teamId={teamId} contractId={contractId} columns={board.columns} />}
      {/* 머리: 제목 · 진행률 · 할 일 추가 */}
      <header className="tb-head">
        <div className="tb-head-title">
          <h1>할 일 보드</h1>
          <p>
            {board.team.name} · 카드 <span className="num">{stats.total}</span>개 중 <span className="num">{stats.done}</span>개 완료
          </p>
        </div>
        <div className="tb-meters" aria-label="진행률">
          <Meter label={personal ? '전체' : '팀 전체'} pct={stats.pct} />
          {!personal && <Meter label="나" pct={stats.minePct} accent />}
        </div>
        <div className="tb-head-actions">
          {notices.button}
          <button type="button" className="btn btn-primary btn-sm tb-add-trigger" onClick={() => setShowAdd((v) => !v)} aria-expanded={showAdd}
            ref={menuScope(boardMenus.add)}>
            <Icon name="plus" size={14} /> {board.me.canManage ? '할 일 추가' : '할 일 제안'}
          </button>
        </div>
      </header>

      {notices.bar}

      {showAdd && (
        <section className="sheet tb-add-sheet">
          <AddTaskForm canManage={board.me.canManage} onCreate={createTask} onClose={() => setShowAdd(false)} />
        </section>
      )}

      {error && <p className="error-banner" role="alert">{error}</p>}

      <section className="sheet tb-board-sheet">
        <div className="tb-board-head">
          <div className="seg tb-quick" role="tablist" aria-label="빠른 필터">
            {QUICK.map(([key, label, count]) => (
              <button
                key={key}
                type="button"
                role="tab"
                aria-selected={filter === key}
                className="seg-btn"
                onClick={() => setFilter(key)}
                ref={menuScope(boardMenus.quick)}
              >
                {label} <span className="num">{count}</span>
              </button>
            ))}
          </div>
          <div className="tb-head-tools">
            <label className="board-find">
              <Icon name="search" size={16} />
              <input type="search" aria-label="할 일 검색" placeholder="제목, 담당자, 라벨 검색" value={searchText} onChange={(e) => setSearchText(e.target.value)} />
            </label>
            <button
              type="button"
              className={`tb-menu-btn${picking ? ' is-active' : ''}`}
              aria-pressed={picking}
              onClick={() => (picking ? stopPicking() : setPicking(true))}
              title="여러 카드를 선택해 한꺼번에 옮기거나 삭제해요 (카드를 Ctrl+클릭해도 돼요)"
            >
              <Icon name="check" size={14} /> {picking ? '선택 끝내기' : '여러 장 선택'}
            </button>
            <Menu icon="filter" label="필터" menu={boardMenus.filter} count={(assigneeFilter ? 1 : 0) + (priorityFilter ? 1 : 0) + (labelFilter ? 1 : 0) + (milestone ? 1 : 0)}>
              <MenuGroup title="담당자">
                <MenuOption on={!assigneeFilter} onClick={() => setAssigneeFilter('')}>모두</MenuOption>
                <MenuOption on={assigneeFilter === 'none'} onClick={() => setAssigneeFilter('none')}>
                  <Icon name="user" size={14} /> 담당자 없음
                </MenuOption>
                {board.members.map((m) => (
                  <MenuOption key={m.userId} on={assigneeFilter === String(m.userId)} onClick={() => setAssigneeFilter(String(m.userId))}>
                    <Avatar user={{ id: m.userId, name: m.name }} size="sm" /> {m.name}
                  </MenuOption>
                ))}
              </MenuGroup>
              <MenuGroup title="우선순위">
                <MenuOption on={!priorityFilter} onClick={() => setPriorityFilter('')}>모두</MenuOption>
                {PRIORITIES.map((pr) => (
                  <MenuOption key={pr.key} on={priorityFilter === pr.key} onClick={() => setPriorityFilter(pr.key)}>
                    <Icon name={pr.icon} size={14} className={`is-pri-${pr.tone}`} /> {pr.label}
                  </MenuOption>
                ))}
              </MenuGroup>
              {board.labels.length > 0 && (
                <MenuGroup title="라벨">
                  <MenuOption on={!labelFilter} onClick={() => setLabelFilter('')}>모두</MenuOption>
                  {board.labels.map((l) => (
                    <MenuOption key={l} on={labelFilter === l} onClick={() => setLabelFilter(l)}>
                      <i className={`tb-dot ${labelTone(l)}`} /> {l}
                    </MenuOption>
                  ))}
                </MenuGroup>
              )}
              {(timeline?.milestones ?? []).length > 0 && (
                <MenuGroup title="마일스톤">
                  <MenuOption on={!milestone} onClick={() => setMilestone(null)}>모두</MenuOption>
                  {timeline.milestones.map((m) => (
                    <MenuOption key={m.id} on={milestone?.id === m.id} onClick={() => setMilestone(m.id)}>
                      <Icon name="flag" size={14} /> {m.title}
                    </MenuOption>
                  ))}
                </MenuGroup>
              )}
            </Menu>
            <Menu icon="sliders" label="보기" menu={boardMenus.sort}>
              <MenuGroup title="정렬">
                {SORTS.map((o) => (
                  <MenuOption key={o.key} on={sort === o.key} onClick={() => setSort(o.key)}>{o.label}</MenuOption>
                ))}
              </MenuGroup>
            </Menu>
          </div>
        </div>

        {filtering && (
          <div className="tb-applied">
            {keyword && (
              <button type="button" className="tb-chip" onClick={() => setSearchText('')} aria-label="검색어 지우기">
                <span className="tb-chip-text">{searchText.trim()}</span> <Icon name="close" size={10} />
              </button>
            )}
            {milestone && (
              <button type="button" className="tb-chip is-milestone" onClick={clearMilestone} aria-label={`「${milestone.title}」만 보기 끄기`}>
                <span className="tb-chip-text">「{milestone.title}</span>」만 보는 중 <Icon name="close" size={10} />
              </button>
            )}
            {assigneeFilter && (
              <button type="button" className="tb-chip" onClick={() => setAssigneeFilter('')} ref={menuScope(boardMenus.chip(() => setAssigneeFilter('')))}>
                담당자: {assigneeFilter === 'none' ? '없음' : board.members.find((m) => String(m.userId) === assigneeFilter)?.name} <Icon name="close" size={10} />
              </button>
            )}
            {priorityFilter && (
              <button type="button" className="tb-chip" onClick={() => setPriorityFilter('')} ref={menuScope(boardMenus.chip(() => setPriorityFilter('')))}>
                우선순위: {priorityOf(priorityFilter).label} <Icon name="close" size={10} />
              </button>
            )}
            {labelFilter && (
              <button type="button" className="tb-chip" onClick={() => setLabelFilter('')} ref={menuScope(boardMenus.chip(() => setLabelFilter('')))}>
                라벨: {labelFilter} <Icon name="close" size={10} />
              </button>
            )}
            <button
              type="button"
              className="link-button small"
              onClick={clearFilters}
            >
              모두 지우기
            </button>
            <span className="muted small">{visibleCount}개</span>
          </div>
        )}

        <DndContext
          sensors={sensors}
          collisionDetection={pointerThenRect}
          accessibility={accessibility}
          onDragStart={onDragStart}
          onDragEnd={onDragEnd}
          onDragCancel={onDragCancel}
        >
          <div className={`tb-columns${dragging ? ' is-dragging' : ''}`} style={{ '--column-count': board.columns.length }}>
            {board.columns.map((column) => {
              const visible = sortTasks(column.tasks.filter(show), sort)
              return (
                <BoardColumn
                  key={column.id}
                  column={column}
                  count={visible.length}
                  rule={dragging ? dropRule(dragging, column.stage, board.me) : undefined}
                  canManage={board.me.canManage}
                  onAdd={() => setShowAdd(true)}
                  addMenu={boardMenus.add}
                  onRename={board.me.canManage ? () => renameColumn(column) : undefined}
                >
                  {visible.map((task) => (
                    <TaskCard
                      key={task.id}
                      task={task}
                      me={board.me}
                      selected={selectedId === task.id}
                      flash={flashId === task.id}
                      draggable={!picking && canDragTask(task, board.me)}
                      picked={picking ? picked.has(task.id) : undefined}
                      menuOpen={cardMenu?.task.id === task.id}
                      onOpen={(e) => clickCard(task, e)}
                      onMenu={(e) => openCardMenu(task, e)}
                    />
                  ))}
                  {visible.length === 0 && (
                    <p className="tb-col-empty">{filtering || filter !== 'all' ? '조건에 맞는 카드가 없어요' : '아직 카드가 없어요'}</p>
                  )}
                </BoardColumn>
              )
            })}
          </div>
          <DragOverlay dropAnimation={null}>
            {dragging && (
              <div className="tb-card is-overlay">
                <TaskCardBody task={dragging} me={board.me} />
              </div>
            )}
          </DragOverlay>
        </DndContext>
      </section>

      {selected && (
        <TaskDetailPanel
          key={selected.id}
          teamId={teamId}
          task={selected}
          me={board.me}
          columns={board.columns}
          members={board.members}
          teamLabels={board.labels}
          historyVersion={historyVersion}
          onUpdate={updateTask}
          onProperties={saveProperties}
          onAssign={assignTask}
          onStep={stepTask}
          onDelete={deleteTask}
          onClose={closeTask}
          onChanged={load}
          allTasks={allTasks}
          timeline={timeline}
          onTimeline={setTimeline}
          unsaved={unsaved}
        />
      )}
      {notices.dialog}
      {droppingTask && (
        <TaskDropDialog
          teamId={teamId}
          task={droppingTask}
          action={dropping.action}
          members={board.members}
          onAssign={assignTask}
          onStep={stepTask}
          onClose={() => setDropping(null)}
        />
      )}
      {cardMenu && (
        <ContextMenu x={cardMenu.x} y={cardMenu.y} label={`#${cardMenu.task.number} 카드 메뉴`}
          items={cardItems(cardMenu.task)} onClose={() => setCardMenu(null)} />
      )}
      {/* 페이지 안에 두면 페이지 등장 효과(orbit-rise)를 같이 받아서 body 에 그려요 */}
      {picking && createPortal(
        <div className="tb-bulk" role="toolbar" aria-label="선택한 카드 한꺼번에 다루기">
          <span className="tb-bulk-count"><b className="num">{pickedTasks.length}</b>개 선택</span>
          <button type="button" className="link-button small" onClick={pickAllVisible} disabled={bulkBusy}>
            {allVisiblePicked ? '선택 모두 풀기' : '보이는 카드 모두 선택'}
          </button>
          <label className="sr-only" htmlFor="tb-bulk-move">선택한 카드를 옮길 칸</label>
          <select id="tb-bulk-move" className="tb-bulk-move" value="" disabled={!pickedTasks.length || bulkBusy}
            onChange={(e) => e.target.value && bulkMove(e.target.value)}>
            <option value="">{bulkBusy ? '처리 중…' : '칸으로 옮기기…'}</option>
            {board.columns.map((c) => <option key={c.stage} value={c.stage}>{c.name}</option>)}
          </select>
          <button type="button" className="btn btn-danger btn-sm" disabled={!pickedTasks.length || bulkBusy} onClick={bulkDelete}>
            <Icon name="trash" size={14} /> 삭제
          </button>
          <button type="button" className="icon-btn" aria-label="선택 끝내기 (Esc)" title="선택 끝내기 (Esc)" onClick={stopPicking} disabled={bulkBusy}>
            <Icon name="close" size={16} />
          </button>
        </div>,
        document.body,
      )}
      {toast && createPortal(
        <p className={`tb-drop-toast${picking ? ' is-raised' : ''}`} role="status">
          <Icon name={typeof toast === 'string' ? 'lock' : toast.icon} size={14} /> {typeof toast === 'string' ? toast : toast.text}
        </p>,
        document.body,
      )}
      {dialog.node}
    </main>
  )
}

/** 새 할 일: 시작일·마감일은 오늘로 채워 둬요 (지우면 날짜 없이 만들어요) */
const emptyTask = () => {
  const today = kstDayKey()
  return { title: '', description: '', assigneeId: '', startDate: today, dueDate: today }
}

/**
 * 할 일 추가: 제목 · 목표와 해야 할 일 · 마감일. 담당자는 여기서 정하지 않아요.
 * 회의로 나눈 뒤 할 일 칸에서 팀장·관리자가 카드를 눌러 담당자를 정해요.
 */
function AddTaskForm({ canManage, onCreate, onClose }) {
  const [form, setForm] = useState(emptyTask)
  const [busy, setBusy] = useState(false)

  const change = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  const badDates = Boolean(form.startDate && form.dueDate && form.startDate > form.dueDate)

  const submit = async (e) => {
    e.preventDefault()
    if (!form.title.trim() || badDates) return
    setBusy(true)
    const created = await onCreate({ ...form, assigneeId: '' })
    setBusy(false)
    if (created) setForm(emptyTask())
  }

  return (
    <form className="tb-add-form" onSubmit={submit}>
      <div className="tb-add-row">
        <label className="sr-only" htmlFor="task-title">할 일 제목</label>
        <input
          id="task-title"
          className="tb-add-title"
          value={form.title}
          maxLength={200}
          autoFocus
          onChange={change('title')}
          placeholder="할 일 제목"
        />
        <label className="tb-add-date" htmlFor="task-start">
          <span>시작일</span>
          <input id="task-start" type="date" value={form.startDate} max={form.dueDate || undefined} onChange={change('startDate')} />
        </label>
        <label className="tb-add-date" htmlFor="task-due">
          <span>마감일</span>
          <input id="task-due" type="date" value={form.dueDate} min={form.startDate || undefined} onChange={change('dueDate')} />
        </label>
        <button type="submit" className="btn btn-primary" disabled={busy || !form.title.trim() || badDates}>
          {busy ? '추가 중…' : canManage ? '추가' : '제안'}
        </button>
        <button type="button" className="icon-btn" aria-label="입력 창 닫기" onClick={onClose}>
          <Icon name="close" size={16} />
        </button>
      </div>
      <label className="tb-add-goal" htmlFor="task-description">
        <span>목표 · 해야 할 일</span>
        <textarea
          id="task-description"
          rows={3}
          maxLength={5000}
          value={form.description}
          onChange={change('description')}
        />
      </label>
      {badDates && <p className="hint bad" role="alert">시작일은 마감일보다 늦을 수 없어요.</p>}
    </form>
  )
}

/** 진행률 한 줄: 이름 · 가는 막대 · % */
function Meter({ label, pct, accent }) {
  return (
    <div className="tb-meter">
      <span className="tb-meter-label">{label}</span>
      <span className="tb-meter-bar" role="img" aria-label={`${label} 진행률 ${pct}%`}>
        <span className={accent ? 'is-accent' : ''} style={{ width: `${pct}%` }} />
      </span>
      <b className="num">{pct}%</b>
    </div>
  )
}

/** 카드 위 작은 표시: 검토 대기 · 반려 n회 · 배정 대기 */
function cardFlag(task, me) {
  if (task.stage === 'REVIEW') return { tone: 'warn', text: '검토 대기' }
  if (task.rejectCount > 0 && task.stage !== 'DONE') return { tone: 'bad', text: `반려 ${task.rejectCount}회` }
  if (task.stage === 'TODO' && !task.assigneeId && me.canManage && !me.personal) return { tone: 'accent', text: '배정 대기' }
  return null
}

function Assignee({ task }) {
  return task.assigneeName
    ? <span className="tb-assignee" title={`담당 ${task.assigneeName}`}><Avatar user={{ id: task.assigneeId, name: task.assigneeName }} size="sm" /></span>
    : <span className="tb-assignee is-empty" title="담당자 없음"><Icon name="user" size={12} /></span>
}

/**
 * 보드 카드 (Kibo UI Kanban 카드 참고)
 * 제목과 담당자 → 번호 · 우선순위 · 마감 → 라벨 · 표시 → 체크리스트 · 댓글 · 파일
 */
/** picked: 여러 장 고르는 중이면 true/false (체크 상자를 보여요), 아니면 undefined */
function TaskCard({ task, me, selected, flash, draggable, picked, menuOpen, onOpen, onMenu }) {
  const { setNodeRef, listeners, attributes, isDragging } = useDraggable({ id: task.id, disabled: !draggable })
  const done = task.stage === 'DONE'
  const picking = picked !== undefined
  return (
    <button
      ref={setNodeRef}
      type="button"
      data-task-id={task.id}
      className={`tb-card${selected ? ' selected' : ''}${flash ? ' flash' : ''}${done ? ' is-done' : ''}`
        + `${draggable ? ' is-draggable' : ''}${isDragging ? ' is-dragging' : ''}${menuOpen ? ' is-menu' : ''}`
        + `${picking ? ' is-picking' : ''}${picked ? ' is-picked' : ''}`}
      {...(draggable ? listeners : null)}
      aria-roledescription={draggable ? '옮길 수 있는 카드' : undefined}
      aria-describedby={draggable ? attributes['aria-describedby'] : undefined}
      aria-haspopup={picking ? undefined : 'menu'}
      aria-pressed={picking ? picked : undefined}
      onClick={onOpen}
      onContextMenu={onMenu}
    >
      {picking && (
        <span className="tb-pick" aria-hidden="true">{picked && <Icon name="check" size={11} />}</span>
      )}
      <TaskCardBody task={task} me={me} />
    </button>
  )
}

/** 카드 안쪽 (보드 카드와 끄는 동안 손가락을 따라다니는 카드가 같이 써요) */
function TaskCardBody({ task, me }) {
  const pri = priorityOf(task.priority)
  const done = task.stage === 'DONE'
  const labels = task.labels ?? []
  const flag = cardFlag(task, me)
  const hasPri = task.priority && task.priority !== 'NONE'
  const overdue = task.overdue && !done
  const hasFoot = task.checklistTotal > 0 || task.commentCount > 0 || task.fileCount > 0
  return (
    <>
      <span className="tb-card-head">
        <strong className="tb-card-title">{task.title}</strong>
        {!me.personal && <Assignee task={task} />}
      </span>
      <span className="tb-card-meta">
        <span className="mono tb-card-num">#{task.number}</span>
        {hasPri && (
          <span className="tb-meta-item" title={`우선순위 ${pri.label}`}>
            <Icon name={pri.icon} size={13} className={`is-pri-${pri.tone}`} />{pri.label}
          </span>
        )}
        {task.dueDate && (
          <span className={`tb-meta-item num${overdue ? ' is-overdue' : ''}`} title={overdue ? '마감이 지났어요' : '마감일'}>
            <Icon name="calendar" size={12} />{formatDue(task.dueDate)}
          </span>
        )}
      </span>
      {(labels.length > 0 || flag) && (
        <span className="tb-card-tags">
          {labels.slice(0, 2).map((l) => (
            <span key={l} className="tb-tag"><i className={`tb-dot ${labelTone(l)}`} />{l}</span>
          ))}
          {labels.length > 2 && <span className="tb-tag">+{labels.length - 2}</span>}
          {flag && <span className={`tb-badge is-${flag.tone}`}>{flag.text}</span>}
        </span>
      )}
      {hasFoot && (
        <span className="tb-card-foot">
          {task.checklistTotal > 0 && (
            <span className={`tb-check${task.checklistDone === task.checklistTotal ? ' is-complete' : ''}`} title="체크리스트">
              <span className="tb-check-bar" aria-hidden="true">
                <span style={{ width: `${(task.checklistDone / task.checklistTotal) * 100}%` }} />
              </span>
              <span className="num">{task.checklistDone}/{task.checklistTotal}</span>
            </span>
          )}
          <span className="tb-card-counts">
            {task.commentCount > 0 && <span title="댓글"><Icon name="chat" size={13} /><span className="num">{task.commentCount}</span></span>}
            {task.fileCount > 0 && <span title="첨부 파일"><Icon name="clip" size={13} /><span className="num">{task.fileCount}</span></span>}
          </span>
        </span>
      )}
    </>
  )
}

/**
 * 보드 한 칸. 카드를 끄는 동안 놓을 수 있으면 강조, 못 놓으면 흐리게 하고 이유를 보여 줘요.
 * rule: undefined 끄는 중 아님 / null 지금 칸 / { ok, hint | reason }
 */
/** 칸 단계 이름 (칸 이름은 팀마다 바꿀 수 있어서, 이름 바꾸기 창에서 원래 단계를 알려 줘요) */
const STAGE_NAMES = { TODO: '할 일', IN_PROGRESS: '진행 중', REVIEW: '검토 중', DONE: '완료' }

function BoardColumn({ column, count, rule, canManage, onAdd, addMenu, onRename, children }) {
  const { setNodeRef, isOver } = useDroppable({ id: column.stage })
  const state = rule === undefined ? '' : rule === null ? ' is-drop-home' : rule.ok ? ' is-drop-ok' : ' is-drop-no'
  return (
    <div ref={setNodeRef} className={`tb-col is-${column.stage.toLowerCase()}${state}${isOver && rule ? ' is-over' : ''}`}>
      <div className="tb-col-head">
        <i className="tb-col-dot" aria-hidden="true" />
        <h2 className="tb-col-name" onDoubleClick={onRename}
          ref={onRename ? menuScope(() => ({ title: column.name, items: [{ key: 'rename', label: '칸 이름 바꾸기', icon: 'edit', onSelect: onRename }] })) : undefined}>
          {column.name}
        </h2>
        <span className="tb-col-count num">{count}</span>
        {onRename && (
          <button type="button" className="icon-btn tb-col-rename" title="칸 이름 바꾸기" aria-label={`${column.name} 칸 이름 바꾸기`} onClick={onRename}>
            <Icon name="edit" size={13} />
          </button>
        )}
        {column.stage === 'TODO' && (
          <button type="button" className="icon-btn tb-col-add tb-add-trigger" title={canManage ? '할 일 추가' : '할 일 제안'}
            aria-label={canManage ? '할 일 추가' : '할 일 제안'} onClick={onAdd} ref={addMenu ? menuScope(addMenu) : undefined}>
            <Icon name="plus" size={15} />
          </button>
        )}
      </div>
      <div className="tb-col-list">{children}</div>
      {rule && (
        <p className={`tb-drop-note ${rule.ok ? 'is-ok' : 'is-no'}`} aria-hidden="true">
          <Icon name={rule.ok ? 'check' : 'lock'} size={12} />
          {rule.ok ? rule.hint : rule.reason}
        </p>
      )}
    </div>
  )
}

/** 여러 장을 한꺼번에 옮길 때 바로 할 수 있는 단계 (승인·다시 열기는 메모 없이) */
const BULK_ACTIONS = new Set(['start', 'complete', 'take', 'untake', 'cancel-submit', 'unassign', 'approve', 'reopen'])
/** 카드마다 따로 받아야 해서 한꺼번에는 못 하는 단계 */
const BULK_ONE_BY_ONE = {
  assign: '담당자를 골라야 해서 한 장씩 옮겨 주세요',
  submit: '제출 양식을 써야 해서 한 장씩 옮겨 주세요',
  reject: '반려 이유를 써야 해서 한 장씩 옮겨 주세요',
}

const DRAG_HELP = '스페이스로 카드를 들고, 화살표로 옆 칸(좁은 화면은 위아래 칸)을 고른 뒤 스페이스로 놓아요. Esc 로 취소해요.'

/** 키보드로 끌 때: 스페이스로 들고 놓기 (Enter 는 지금처럼 상세 창 열기) */
const DRAG_KEYS = { start: ['Space'], cancel: ['Escape'], end: ['Space', 'Enter'] }

/**
 * 키보드 ←→: 옆 칸 가운데로 한 번에 옮겨요 (↑↓ 는 칸 안 순서가 없어서 무시).
 * 좁은 화면은 칸이 위아래로 쌓여서 ↑↓ 로 위·아래 칸 윗부분으로 옮겨요 (←→ 도 같게)
 */
function columnCoordinates(event, { context, currentCoordinates }) {
  const rects = [...context.droppableRects.values()]
  const stacked = rects.length > 1 && rects.every((r) => Math.abs(r.left - rects[0].left) < 2)
  const dir = { ArrowRight: 1, ArrowLeft: -1, ...(stacked && { ArrowDown: 1, ArrowUp: -1 }) }[event.code]
  if (stacked && dir) {
    event.preventDefault()
    const card = context.collisionRect
    if (!card) return currentCoordinates
    rects.sort((a, b) => a.top - b.top)
    const middle = card.top + card.height / 2
    const now = rects.findLastIndex((r) => r.top <= middle)
    const to = rects[Math.max(now, 0) + dir]
    if (!to) return currentCoordinates
    const y = to.top + Math.min(to.height / 2, card.height / 2 + 36) // 칸 이름 바로 아래
    return { x: currentCoordinates.x, y: currentCoordinates.y + (y - middle) }
  }
  if (!dir) {
    if (event.code === 'ArrowUp' || event.code === 'ArrowDown') {
      event.preventDefault()
      return currentCoordinates
    }
    return undefined
  }
  event.preventDefault()
  const { droppableRects, collisionRect } = context
  if (!collisionRect) return currentCoordinates
  const center = collisionRect.left + collisionRect.width / 2
  const mids = [...droppableRects.values()].map((r) => r.left + r.width / 2).sort((a, b) => a - b)
  const target = dir > 0 ? mids.find((m) => m > center + 1) : mids.reverse().find((m) => m < center - 1)
  if (target === undefined) return currentCoordinates
  return { x: currentCoordinates.x + (target - center), y: currentCoordinates.y }
}

/** 마우스·손가락은 그 아래 칸, 키보드는 카드와 가장 많이 겹치는 칸 */
function pointerThenRect(args) {
  const hits = pointerWithin(args)
  return hits.length ? hits : rectIntersection(args)
}

function Menu({ icon, label, count = 0, menu, children }) {
  const [open, setOpen] = useState(false)
  const ref = useRef(null)
  useEffect(() => {
    if (!open) return undefined
    const onDown = (e) => {
      if (!ref.current?.contains(e.target)) setOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        setOpen(false)
      }
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])
  return (
    <div className="tb-menu" ref={ref}>
      <button type="button" className={`tb-menu-btn${count ? ' is-active' : ''}`} aria-expanded={open} onClick={() => setOpen((v) => !v)}
        ref={menu ? menuScope(menu) : undefined}>
        <Icon name={icon} size={14} /> {label}{count > 0 && <span className="num"> {count}</span>}
        <Icon name="chevronDown" size={12} />
      </button>
      {open && <div className="tb-menu-pop" role="menu">{children}</div>}
    </div>
  )
}

function MenuGroup({ title, children }) {
  return (
    <div className="tb-menu-group">
      <p className="tb-menu-title">{title}</p>
      {children}
    </div>
  )
}

function MenuOption({ on, onClick, children }) {
  return (
    <button type="button" role="menuitemradio" aria-checked={on} className={`tb-menu-opt${on ? ' is-on' : ''}`} onClick={onClick}>
      <span className="tb-menu-opt-label">{children}</span>
      {on && <Icon name="check" size={13} />}
    </button>
  )
}
