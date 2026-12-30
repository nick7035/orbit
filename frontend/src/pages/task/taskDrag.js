// 할 일 보드 끌어서 옮기기 규칙. 끌기는 단계 버튼(시작·제출·승인·반려·다시 열기·배정)을 대신 누르는 것뿐이라
// 서버처럼 팀은 승인하면 완료되고, 개인 공간은 바로 완료할 수 있어요 (설계: docs/할일검토.md)

import { STAGE_ORDER, canReviewTask } from './taskCommon.js'

/**
 * 놓았을 때 할 일:
 * - start, complete, cancel-submit, unassign: 바로 (cancel-submit·unassign 은 한 번 물어봐요)
 * - take, untake: 개인 공간(me.personal)에서 쓰는 배정·담당자 빼기. 나 혼자라 담당자를 묻지 않고 바로 옮겨요
 * - assign, submit, approve, reject, reopen: 창을 열어 담당자·한 일·메모를 받아요
 */
export const DROP_HINT = {
  start: '놓으면 바로 시작해요',
  complete: '놓으면 바로 완료해요',
  take: '놓으면 바로 시작해요',
  untake: '놓으면 할 일로 돌아가요',
  assign: '놓으면 담당자를 골라요',
  unassign: '놓으면 담당자를 빼요',
  submit: '놓으면 제출 양식이 열려요',
  'cancel-submit': '놓으면 제출을 취소해요',
  approve: '놓으면 승인해요',
  reject: '놓으면 반려해요',
  reopen: '놓으면 다시 열어요',
}

/** 우클릭 메뉴 "단계 옮기기"에 쓰는 이름 */
export const ACTION_LABEL = {
  start: '시작',
  complete: '바로 완료',
  take: '시작',
  untake: '되돌리기',
  assign: '담당자 정하기',
  unassign: '담당자 빼기',
  submit: '제출',
  'cancel-submit': '제출 취소',
  approve: '승인',
  reject: '반려',
  reopen: '다시 열기',
}

const ok = (action) => ({ ok: true, action, hint: DROP_HINT[action] })
const no = (reason) => ({ ok: false, reason })

/**
 * task 를 toStage 칸에 놓을 수 있는지.
 * 같은 칸이면 null (아무것도 안 해요), 되면 { ok: true, action, hint }, 안 되면 { ok: false, reason }
 */
export function dropRule(task, toStage, me) {
  const from = task.stage
  if (!toStage || from === toStage) return null
  const isAssignee = task.assigneeId != null && String(task.assigneeId) === String(me.userId)
  const manager = !!me.canManage

  if (from === 'DONE') {
    if (!manager) return no('다시 열기는 팀장·관리자만 해요')
    const back = task.assigneeId ? 'IN_PROGRESS' : 'TODO'
    if (toStage === back) return ok('reopen')
    return no(task.assigneeId ? '다시 열면 진행 중 칸으로 가요' : '담당자가 없어서 다시 열면 할 일 칸으로 가요')
  }

  if (toStage === 'DONE') {
    if (me.personal) return manager ? ok('complete') : no('팀장·관리자만 완료할 수 있어요')
    if (from !== 'REVIEW') return no(isAssignee ? '먼저 검토 중 칸으로 제출해 주세요' : '검토 중인 카드만 완료로 옮길 수 있어요')
    if (canReviewTask(task, me)) return ok('approve')
    if (manager && isAssignee) return no('내가 맡은 일은 다른 팀장·관리자가 검토해요')
    return no('검토는 팀장·관리자만 해요')
  }

  if (toStage === 'REVIEW') {
    if (isAssignee) return ok('submit')
    if (me.personal) return no('먼저 진행 중 칸으로 옮겨 주세요')
    return no(task.assigneeId ? `제출은 담당자(${task.assigneeName ?? '팀원'})만 해요` : '담당자를 정해야 제출할 수 있어요')
  }

  if (toStage === 'IN_PROGRESS') {
    if (from === 'TODO') {
      if (isAssignee) return ok('start')
      if (me.personal) return ok('take')
      if (manager) return ok('assign')
      return no(task.assigneeId ? '담당자가 시작해요' : '담당자 배정은 팀장·관리자만 해요')
    }
    // 검토 중 → 진행 중: 담당자는 제출 취소, 팀장·관리자는 반려
    if (isAssignee) return ok('cancel-submit')
    if (canReviewTask(task, me)) return ok('reject')
    return no('제출 취소는 담당자, 반려는 팀장·관리자만 해요')
  }

  if (toStage === 'TODO') {
    if (me.personal) return ok('untake')
    if (manager) return ok('unassign')
    return no('담당자 빼기는 팀장·관리자만 해요')
  }
  return null
}

/** 이 카드를 어딘가로 옮길 수 있는지 (못 옮기면 끌리지 않고, 누르면 상세 창만 열려요) */
export function canDragTask(task, me) {
  return STAGE_ORDER.some((stage) => dropRule(task, stage, me)?.ok)
}
