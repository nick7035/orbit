import { useRef, useState } from 'react'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { DISCARD, UnsavedContext } from '../../unsaved.jsx'
import { MessageForm, STAGE_MESSAGE, SubmitForm } from './TaskDetailPanel.jsx'

const TITLE = {
  assign: '담당자 배정',
  submit: '제출하기',
  approve: '승인',
  reject: '반려',
  reopen: '다시 열기',
}

/**
 * 보드에서 카드를 끌어 놓았을 때 더 받아야 할 게 있으면 여는 창.
 * 배정(담당자), 제출(한 일·파일·링크), 승인·반려·다시 열기(메모). 취소하면 카드는 원래 칸에 그대로 있어요.
 *   onAssign(taskId, assigneeId) → 실패하면 오류 문구, 되면 null
 *   onStep(taskId, action, body) → 되면 true
 */
export default function TaskDropDialog({ teamId, task, action, members, onAssign, onStep, onClose }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [seen, setSeen] = useState(task.submissionId ?? null) // 놓을 때 보고 있던 제출
  const unsaved = useRef(new Set()).current
  const dialog = useAsk()
  const close = async () => {
    if (!busy && (!unsaved.size || await dialog.confirm(DISCARD))) onClose()
  }

  const step = async (body) => {
    setBusy(true)
    setError('')
    const done = await onStep(task.id, action, body, setError) // 실패하면 이 창 안에 보여요
    setBusy(false)
    if (done) onClose()
    else setSeen(null)
    return done
  }

  return (
    <UnsavedContext value={unsaved}>
    <Modal title={`#${task.number} ${TITLE[action]}`} onClose={close} width={action === 'submit' ? 560 : 440}>
      <p className="muted small tb-drop-task">{task.title}</p>
      {error && <p className="error-banner" role="alert">{error}</p>}
      {action === 'assign' && (
        <AssignForm task={task} members={members} onAssign={onAssign} onClose={onClose} />
      )}
      {action === 'submit' && (
        <SubmitForm bare teamId={teamId} busy={busy} onSubmit={step} onCancel={onClose} />
      )}
      {STAGE_MESSAGE[action] && (
        <MessageForm bare {...STAGE_MESSAGE[action]} busy={busy} onSubmit={(message) => step(action === 'reopen' ? { message } : { message, submissionId: seen ?? task.submissionId })} onCancel={onClose} />
      )}
    </Modal>
    {dialog.node}
    </UnsavedContext>
  )
}

function AssignForm({ task, members, onAssign, onClose }) {
  const [value, setValue] = useState('')
  const same = !!value && String(task.assigneeId) === value
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const save = async (e) => {
    e.preventDefault()
    if (!value || same) return
    setBusy(true)
    setError('')
    const failed = await onAssign(task.id, value)
    setBusy(false)
    if (failed) setError(failed)
    else onClose()
  }

  return (
    <form className="tb-stage-form" onSubmit={save}>
      <label className="field" htmlFor="drop-assignee">
        <span>누구에게 맡길까요?</span>
        <select id="drop-assignee" value={value} onChange={(e) => { setValue(e.target.value); setError('') }}>
          <option value="">팀원 고르기</option>
          {members.map((m) => <option key={m.userId} value={m.userId}>{m.name}</option>)}
        </select>
      </label>
      <p className="hint">
        {same ? `이미 ${task.assigneeName}님이 맡았어요. 담당자가 시작하면 진행 중으로 가요` : '배정하면 바로 진행 중으로 넘어가요'}
      </p>
      {error && <p className="hint bad" role="alert">{error}</p>}
      <div className="row">
        <button type="button" className="btn btn-secondary grow" onClick={onClose} disabled={busy}>취소</button>
        <button type="submit" className="btn btn-primary grow" disabled={busy || !value || same}>
          {busy ? '배정 중…' : '배정'}
        </button>
      </div>
    </form>
  )
}
