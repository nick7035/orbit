import { daysBetween, kstDayKey } from '../../../format.js'

const FINAL = '작업물' // 단계마다 하나씩 있는 "작업물 보내기" 카드의 라벨 (ContractWorkspace.java)

/** 마감까지 남은 날을 말로 (마감이 없으면 null) */
export function dueText(dueDate, today = kstDayKey()) {
  if (!dueDate) return null
  const left = daysBetween(today, dueDate)
  return left < 0 ? `${-left}일 지났어요` : left === 0 ? '오늘까지' : `${left}일 남았어요`
}

/** 보드에서 n번째 단계의 할 일 카드들. 카드의 "n단계" 라벨로 찾고, 작업물 보내기 카드는 빼요 */
export const stepCards = (columns, n) => (columns ?? []).flatMap((c) => c.tasks)
  .filter((t) => t.labels?.includes(`${n}단계`) && !t.labels.includes(FINAL)).sort((a, b) => a.number - b.number)

/** n번째 단계의 할 일 수: { total, done, lastDoneAt } */
export function stepTasks(columns, n) {
  const all = stepCards(columns, n)
  const done = all.filter((t) => t.stage === 'DONE')
  const lastDoneAt = done.map((t) => t.completedAt).filter(Boolean).sort((a, b) => new Date(a) - new Date(b)).at(-1) ?? null
  return { total: all.length, done: done.length, lastDoneAt }
}

/**
 * 외주 화면의 할 일 체크: 이 카드를 누르면 무엇을 할지 (보드 규칙은 서버 TaskService 와 같아요).
 *   steps: 차례로 부를 것 ('assign' 은 나에게 배정) · null 이면 내가 못 바꿔요 · note: 카드 옆에 보여 줄 말
 * 검토할 다른 팀장·관리자가 있으면 체크해도 바로 끝나지 않고 확인을 기다려요.
 */
export function checkPlan(task, me) {
  const mine = task.assigneeId != null && String(task.assigneeId) === String(me.userId)
  const canReview = me.canManage && (!mine || me.canSelfReview)
  if (task.stage === 'DONE') return { steps: me.canManage ? ['reopen'] : null, note: '' }
  if (task.stage === 'REVIEW') {
    return { steps: canReview ? ['approve'] : mine ? ['cancel-submit'] : null, note: canReview ? '확인해 주세요' : '확인 기다리는 중' }
  }
  const finish = me.canManage && me.canSelfReview ? ['submit', 'approve'] : ['submit']
  if (mine) return { steps: finish, note: '' }
  if (task.assigneeId == null && me.canManage) return { steps: ['assign', ...finish], note: '' }
  return { steps: null, note: task.assigneeId == null ? '담당 정하기 전' : `${task.assigneeName ?? '팀원'} 담당` }
}

/**
 * [외주] 팀 공간의 전문가에게 지금 무엇을 권할지.
 *   { index: 지금 단계 번호(다 끝났으면 -1), text, next: 'share'(상황 올리기) | 'submit'(작업물 보내기) | null, tasks }
 */
export function contractNow(c, columns, lastSharedAt) {
  const index = c.milestones.findIndex((m) => m.status !== 'APPROVED')
  if (c.status === 'COMPLETED' || index < 0) return { index: -1, text: '모든 단계가 끝났어요', next: null, tasks: null }
  const m = c.milestones[index]
  const tasks = stepTasks(columns, index + 1)
  if (c.status !== 'IN_PROGRESS') return { index, text: '지금은 멈춰 있어요. 마켓에서 확인해 주세요', next: null, tasks }
  if (m.status === 'SUBMITTED') return { index, text: '의뢰인이 작업물을 확인하고 있어요', next: null, tasks }
  if (tasks.total > 0 && tasks.done === tasks.total) {
    const told = lastSharedAt && (!tasks.lastDoneAt || new Date(lastSharedAt) >= new Date(tasks.lastDoneAt))
    return told
      ? { index, text: `'${m.title}' 할 일을 다 끝냈어요. 이제 작업물을 보내 볼까요?`, next: 'submit', tasks }
      : { index, text: `'${m.title}' 할 일을 다 끝냈어요! 의뢰인에게 지금 상황을 올릴까요?`, next: 'share', tasks }
  }
  return { index, text: m.status === 'REVISION' ? `의뢰인이 '${m.title}' 수정을 부탁했어요` : null, next: null, tasks }
}

/** 단계 이름 아래 한 줄: 지금 어떤 상태이고 누가 할 차례인지. late 는 마감이 지난 날 수, paused 는 취소 요청·문의가 풀리기 전, canRevise 는 무료 수정이 남았는지 */
export function stepSay(m, { client, isNext, late = 0, status = 'IN_PROGRESS', paused = false, canRevise = true }) {
  if (m.status === 'APPROVED') return '확정된 단계예요.'
  if (status === 'CANCELLED') return '취소돼서 진행하지 않아요.'
  if (status === 'PENDING_PAYMENT') return '결제하면 시작해요.'
  if (!isNext) return '앞 단계가 확정되면 시작해요.'
  if (m.status === 'SUBMITTED' && client) return paused ? (canRevise ? '작업물이 왔어요. 지금은 수정 요청만 할 수 있어요.' : '작업물이 왔어요. 아직은 확정할 수 없어요.') : '작업물이 왔어요. 확인하고 확정해 주세요.'
  if (m.status === 'SUBMITTED') return '의뢰인이 작업물을 확인하고 있어요. 확정하면 등록돼요.'
  const over = late > 0 ? `마감이 ${late}일 지났어요. ` : ''
  if (m.status === 'REVISION') return over + (client ? '전문가가 고치고 있어요. 다시 보내면 알려 드려요.' : '수정 요청이 왔어요. 고쳐서 다시 보내 주세요.')
  return over + (client ? '전문가가 작업하고 있어요. 작업물이 오면 알려 드려요.' : '다 되면 작업물을 보내 주세요.')
}
