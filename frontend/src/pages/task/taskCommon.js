// 할 일 보드 여러 화면이 같이 쓰는 값과 도우미 (설계: docs/할일검토.md)
import { daysBetween, kstDayKey, kstParts } from '../../format.js'

export const STAGE_ORDER = ['TODO', 'IN_PROGRESS', 'REVIEW', 'DONE']

export const STAGE_LABEL = { TODO: '할 일', IN_PROGRESS: '진행 중', REVIEW: '검토 중', DONE: '완료' }

/** 단계 아이콘 (Icon.jsx 의 stage-*) */
export const STAGE_ICON = {
  TODO: 'stage-todo',
  IN_PROGRESS: 'stage-progress',
  REVIEW: 'stage-review',
  DONE: 'stage-done',
}

/** 우선순위: 위에서부터 높은 순. tone 은 아이콘 색 (task-board.css 의 .is-pri-*), icon 은 Icon.jsx 의 priority-* */
export const PRIORITIES = [
  { key: 'URGENT', label: '긴급', tone: 'urgent', icon: 'priority-urgent' },
  { key: 'HIGH', label: '높음', tone: 'high', icon: 'priority-high' },
  { key: 'MEDIUM', label: '보통', tone: 'medium', icon: 'priority-medium' },
  { key: 'LOW', label: '낮음', tone: 'low', icon: 'priority-low' },
  { key: 'NONE', label: '없음', tone: 'none', icon: 'priority-none' },
]

/** "방금", "5분 전", "3시간 전", "2일 전", 그보다 오래되면 날짜 */
export function relativeTime(value) {
  const diff = (Date.now() - Date.parse(value)) / 1000
  if (diff < 60) return '방금'
  if (diff < 3600) return `${Math.floor(diff / 60)}분 전`
  if (diff < 86400) return `${Math.floor(diff / 3600)}시간 전`
  if (diff < 86400 * 7) return `${Math.floor(diff / 86400)}일 전`
  return formatTime(value)
}

export const PRIORITY_RANK = Object.fromEntries(PRIORITIES.map((p, i) => [p.key, i]))

export function priorityOf(key) {
  return PRIORITIES.find((p) => p.key === key) ?? PRIORITIES[PRIORITIES.length - 1]
}

/** 라벨 이름마다 늘 같은 색 (5가지 중 하나) */
export function labelTone(name) {
  let h = 0
  for (const ch of name) h = (h * 31 + ch.codePointAt(0)) >>> 0
  return `c${h % 5}`
}

export function formatDue(date) {
  const [y, m, d] = date.split('-').map(Number)
  return y === kstParts().y ? `${m}월 ${d}일` : `${y}년 ${m}월 ${d}일`
}

export function formatTime(value) {
  return new Date(value).toLocaleString('ko-KR', {
    timeZone: 'Asia/Seoul',
    month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
  })
}

/** "3일째", "오늘부터" 처럼 지금 단계에 머문 시간 */
export function stayText(since) {
  if (!since) return ''
  const days = Math.floor((Date.now() - Date.parse(since)) / 86400000)
  if (days <= 0) {
    const hours = Math.floor((Date.now() - Date.parse(since)) / 3600000)
    return hours <= 0 ? '방금' : `${hours}시간째`
  }
  return `${days}일째`
}

export function isDueSoon(task) {
  if (!task.dueDate) return false
  if (task.overdue) return true
  // 서버와 같이 한국 날짜로 세요 (PC 시간대가 달라도 같은 카드가 나오게)
  return daysBetween(kstDayKey(), task.dueDate) <= 7
}

/** 이 카드를 내가 검토(승인·반려)할 수 있는지: 팀장·관리자이고, 내 일이면 검토할 사람이 나뿐일 때 */
export function canReviewTask(task, me) {
  if (!me?.canManage) return false
  return String(task.assigneeId) !== String(me.userId) || me.canSelfReview
}

/** 내가 제안했고 한 번도 배정한 적 없는 카드 (팀원도 고치고 지울 수 있어요). proposal 은 서버가 기록을 보고 알려 줘요 */
export function isMyProposal(task, me) {
  return !!task.proposal && String(task.createdBy) === String(me.userId) && !task.assigneeId && task.stage === 'TODO'
}

/** 이름 첫 글자 (아바타) */
export function initialOf(name) {
  return name ? Array.from(name.trim())[0] ?? '?' : '?'
}

/** 속성 저장 요청 본문: 바꿀 값만 patch 로 받아 나머지는 카드 값 그대로 */
export function propertiesPayload(task, patch) {
  return {
    priority: task.priority ?? 'NONE',
    labels: task.labels ?? [],
    startDate: task.startDate ?? null,
    dueDate: task.dueDate ?? null,
    ...patch,
  }
}
