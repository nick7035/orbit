import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, del, upload } from '../../api.js'
import { UnsavedContext, useUnsaved } from '../../unsaved.jsx'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import LinkText from '../../components/LinkText.jsx'
import { uniqueName } from '../../features/cloud/DupDialog.jsx'
import TaskChecklist from './TaskChecklist.jsx'
import { TimelineRows } from './TimelineParts.jsx'
import { CommentComposer, CommentItem, commentPoster } from './TaskComments.jsx'
import {
  PRIORITIES,
  STAGE_ICON,
  STAGE_LABEL,
  canReviewTask,
  formatDue,
  formatTime,
  initialOf,
  isMyProposal,
  labelTone,
  priorityOf,
  propertiesPayload,
  relativeTime,
  stayText,
} from './taskCommon.js'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { tidyUrl, withHttps } from '../../lib/webUrl.js'

/**
 * 할 일 상세 (Plane 의 peek 화면 참고). 보드를 가리지 않고 오른쪽에 붙어서 열려요. 다른 카드를 누르면 바로 바뀌어요.
 * 위에서부터: 제목 → 지금 할 수 있는 버튼(시작·제출·검토) → 속성(단계·담당자·우선순위·라벨·날짜) → 목표 → 체크리스트 → 활동
 */
export default function TaskDetailPanel({
  teamId, task, me, columns, members, teamLabels, historyVersion,
  onUpdate, onProperties, onAssign, onStep, onDelete, onClose, onChanged,
  allTasks = [], timeline = null, onTimeline, unsaved,
}) {
  const [editing, setEditing] = useState(false)
  const [editError, setEditError] = useState('') // 고치기 저장 실패 (보드 위 배너는 패널에 가려져요)
  const [events, setEvents] = useState(null)
  const [comments, setComments] = useState(null)
  const [failed, setFailed] = useState({}) // 못 받은 것 { events, comments }: 오류 문구
  const [again, setAgain] = useState(0) // 다시 시도
  const [tab, setTab] = useState('all') // all | comments | history
  const [commentError, setCommentError] = useState('')
  const [copied, setCopied] = useState(false)
  const panelRef = useRef(null)

  useEffect(() => {
    let cancelled = false
    api(`/api/teams/${teamId}/tasks/${task.id}/events`)
      .then((list) => {
        if (cancelled) return
        setEvents(list)
        setFailed((f) => ({ ...f, events: '' }))
      })
      .catch((e) => { if (!cancelled) setFailed((f) => ({ ...f, events: e.message })) })
    return () => { cancelled = true }
    // 다른 사람이 다시 제출하면(submissionId) 기록도 새로 받아요
  }, [teamId, task.id, task.submissionId, historyVersion, again])

  useEffect(() => {
    let cancelled = false
    api(`/api/teams/${teamId}/tasks/${task.id}/comments`)
      .then((list) => {
        if (cancelled) return
        setComments(list)
        setFailed((f) => ({ ...f, comments: '' }))
      })
      .catch((e) => { if (!cancelled) setFailed((f) => ({ ...f, comments: e.message })) })
    return () => { cancelled = true }
  }, [teamId, task.id, again])

  // 쓰던 글이 있으면 새로고침 · 탭 닫기 전에 브라우저가 한 번 물어봐요
  useEffect(() => {
    const stay = (e) => { if (unsaved?.size) e.preventDefault() }
    window.addEventListener('beforeunload', stay)
    return () => window.removeEventListener('beforeunload', stay)
  }, [unsaved])

  // Esc 로 닫기 (입력 중인 칸이나 위에 뜬 확인 창의 Esc 는 그쪽이 먼저 써요)
  useEffect(() => {
    panelRef.current?.focus()
    const onKey = (e) => {
      if (e.key === 'Escape' && !e.defaultPrevented && !e.isComposing && !document.querySelector('.modal-backdrop')) onClose()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  const updateComments = (list) => {
    setComments(list)
    setFailed((f) => ({ ...f, comments: '' }))
    onChanged?.()
  }
  const postComment = commentPoster(teamId, task.id, updateComments, setCommentError)

  const copyLink = () => {
    navigator.clipboard?.writeText(`${window.location.origin}/teams/${teamId}/board?task=${task.id}`)
    setCopied(true)
    setTimeout(() => setCopied(false), 1500)
  }

  const canEdit = me.canManage || isMyProposal(task, me)
  const canChecklist = me.canManage || String(task.assigneeId) === String(me.userId)

  // 반려·다시 열기 뒤 진행 중이면 마지막 피드백을 위에 보여 줘요
  const last = events?.length ? events[events.length - 1] : null
  const feedback = task.stage === 'IN_PROGRESS' && last && (last.kind === 'REJECTED' || last.kind === 'REOPENED') ? last : null
  // 검토하는 사람이 지금 보고 있는 제출. 그 사이 다시 냈으면 서버가 승인·반려를 막아요
  const seenSubmission = events?.findLast((e) => e.kind === 'SUBMITTED')?.id ?? task.submissionId ?? null
  const liveComments = comments?.filter((c) => !c.deleted).length ?? task.commentCount ?? 0
  const stageName = columns.find((c) => c.stage === task.stage)?.name ?? STAGE_LABEL[task.stage]

  return (
    <UnsavedContext value={unsaved}>
    <section
      ref={panelRef}
      tabIndex={-1}
      className="tdp"
      role="dialog"
      aria-label={`#${task.number} ${task.title}`}
    >
      <header className="tdp-top">
        <nav className="tdp-crumb" aria-label="위치">
          <span>할 일 보드</span>
          <Icon name="chevron" size={12} />
          <span className="mono">#{task.number}</span>
        </nav>
        <span className="grow" />
        <button type="button" className="icon-btn" title={copied ? '복사했어요' : '주소 복사'} aria-label="이 카드 주소 복사" onClick={copyLink}>
          <Icon key={copied ? 'check' : 'link'} name={copied ? 'check' : 'link'} size={15}
            className={copied ? 'icon-pop good' : undefined} filled={copied} />
        </button>
        {canEdit && (
          <button type="button" className="icon-btn" title="삭제" aria-label="이 카드 삭제" onClick={() => onDelete(task)}>
            <Icon name="trash" size={15} />
          </button>
        )}
        <button type="button" className="icon-btn" title="닫기 (Esc)" aria-label="상세 닫기" onClick={onClose}>
          <Icon name="close" size={16} />
        </button>
      </header>

      <div className="tdp-scroll" ref={menuScope((target) => (target.closest(canChecklist ? '.tdp-checklist li, .tdp-comment:not(.is-deleted)' : '.tdp-comment:not(.is-deleted)') ? null : {
        title: `#${task.number} ${task.title}`,
        items: [
          canEdit && !editing && { key: 'tdp-edit', label: '제목·목표 수정', icon: 'edit', onSelect: () => setEditing(true) },
          tab !== 'history' && { key: 'tdp-write', label: '댓글 쓰기', icon: 'send', onSelect: () => { const box = panelRef.current?.querySelector('#comment-body'); box?.scrollIntoView({ block: 'center' }); box?.focus() } },
          tab !== 'comments' && { key: 'tdp-comments', label: '댓글만 보기', icon: 'chat', onSelect: () => setTab('comments') },
          tab !== 'history' && { key: 'tdp-history', label: '기록만 보기', icon: 'history', onSelect: () => setTab('history') },
          tab !== 'all' && { key: 'tdp-all', label: '활동 전체 보기', icon: 'eye', onSelect: () => setTab('all') },
          { divider: true },
          { key: 'tdp-close', label: '상세 닫기', icon: 'close', onSelect: onClose },
          canEdit && { key: 'tdp-del', label: '카드 삭제', icon: 'trash', danger: true, onSelect: () => onDelete(task) },
        ],
      }))}>
        {editing ? (
          <>
            {editError && <p className="error-banner" role="alert">{editError}</p>}
            <EditTaskForm
              task={task}
              onSave={async (fields) => {
                setEditError('')
                const ok = await onUpdate(task.id, fields, setEditError)
                if (ok) setEditing(false)
                return ok
              }}
              onCancel={() => { setEditing(false); setEditError('') }}
            />
          </>
        ) : (
          <div className="tdp-head">
            <h2 className="tdp-title">{task.title}</h2>
            {canEdit && (
              <button type="button" className="icon-btn" title="제목·목표 수정" aria-label="제목·목표 수정" onClick={() => setEditing(true)}>
                <Icon name="edit" size={15} />
              </button>
            )}
          </div>
        )}

        {feedback && (
          <div className="tdp-feedback" role="status">
            <div className="tdp-feedback-head">
              <Icon name="alert" size={14} />
              <strong>{feedback.kind === 'REJECTED' ? '반려 피드백' : '다시 연 이유'}</strong>
              <span className="muted small">{feedback.actorName} · {relativeTime(feedback.createdAt)}</span>
            </div>
            <p>{feedback.message || '남긴 말이 없어요'}</p>
          </div>
        )}

        <StageActions key={`${task.id}-${task.stage}`} teamId={teamId} task={task} me={me} submissionId={seenSubmission} onStep={onStep} onAssign={onAssign} />

        <dl className="tdp-props">
          <PropRow icon={STAGE_ICON[task.stage]} iconClass={`tb-stage-ic is-${task.stage.toLowerCase()}`} label="단계">
            <span className="tdp-value">{stageName}<span className="muted small">{stayText(task.stageChangedAt)}</span></span>
          </PropRow>
          {/* 개인 공간은 나 혼자라 담당자를 고르지 않아요 */}
          {!me.personal && <AssignRow key={`${task.id}-${task.assigneeId ?? 'none'}`} task={task} me={me} members={members} onAssign={onAssign} />}
          <PropertiesRows
            key={`${task.id}-${task.priority}-${(task.labels ?? []).join('|')}-${task.startDate}-${task.dueDate}`}
            task={task}
            canEdit={canEdit}
            teamLabels={teamLabels}
            onProperties={onProperties}
          />
          <TimelineRows PropRow={PropRow} teamId={teamId} task={task} allTasks={allTasks} timeline={timeline} onTimeline={onTimeline} />
          {task.submittedAt && (
            <PropRow icon="send" label="제출"><span className="tdp-value num">{formatTime(task.submittedAt)}</span></PropRow>
          )}
          {task.approvedAt && (
            <PropRow icon="checkCircle" label={me.personal ? '완료' : '승인'}><span className="tdp-value num">{formatTime(task.approvedAt)}</span></PropRow>
          )}
          {task.rejectCount > 0 && (
            <PropRow icon="restore" label="반려"><span className="tdp-value num">{task.rejectCount}회</span></PropRow>
          )}
        </dl>

        {!editing && (
          <section className="tdp-section">
            <h3 className="tdp-h3">목표 · 해야 할 일</h3>
            {task.description
              ? <p className="tdp-desc"><LinkText text={task.description} /></p>
              : <p className="muted small">적힌 목표·할 일이 없어요.</p>}
          </section>
        )}

        <TaskChecklist teamId={teamId} taskId={task.id} canEdit={canChecklist} onChanged={onChanged} />

        <section className="tdp-section tdp-activity">
          <div className="tdp-activity-head">
            <h3 className="tdp-h3">활동</h3>
            <div className="tdp-tabs" role="tablist" aria-label="활동 보기">
              {[
                ['all', '전체'],
                ['comments', `댓글 ${liveComments}`],
                ['history', '기록'],
              ].map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  role="tab"
                  aria-selected={tab === key}
                  className={`tdp-tab${tab === key ? ' is-on' : ''}`}
                  onClick={() => setTab(key)}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          {((tab !== 'comments' && failed.events) || (tab !== 'history' && failed.comments)) && (
            <p className="hint bad" role="alert">
              활동을 불러오지 못했어요. {(tab !== 'comments' && failed.events) || failed.comments}{' '}
              <button type="button" className="link-button" onClick={() => setAgain((n) => n + 1)}>다시 시도</button>
            </p>
          )}
          <ActivityFeed
            teamId={teamId}
            taskId={task.id}
            me={me}
            members={members}
            events={tab === 'comments' ? [] : events ?? (failed.events ? [] : null)}
            comments={tab === 'history' ? [] : comments ?? (failed.comments ? [] : null)}
            failed={!!(failed.events || failed.comments)}
            onComments={updateComments}
          />
          {tab !== 'history' && (
            <>
              <CommentComposer members={members} meId={me.userId} onSubmit={postComment} />
              {commentError && <p className="hint bad">{commentError}</p>}
            </>
          )}
        </section>

        <p className="tdp-foot muted small">
          {formatTime(task.createdAt)}에 만들었어요
        </p>
      </div>
    </section>
    </UnsavedContext>
  )
}

/** 속성 한 줄: 아이콘 + 이름 | 값 */
function PropRow({ icon, iconClass, label, htmlFor, children }) {
  return (
    <div className="tdp-prop">
      <dt>
        <Icon name={icon} size={15} className={iconClass} />
        {htmlFor ? <label htmlFor={htmlFor}>{label}</label> : label}
      </dt>
      <dd>{children}</dd>
    </div>
  )
}

/** 담당자: 팀장·관리자는 골라서 [배정] (배정하면 바로 진행 중). 다른 사람은 보기만 */
function AssignRow({ task, me, members, onAssign }) {
  const current = task.assigneeId ? String(task.assigneeId) : ''
  const [value, setValue] = useState(current)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const changed = value !== current
  useUnsaved(changed)
  const editable = me.canManage && task.stage !== 'DONE'

  const save = async () => {
    setBusy(true)
    setError('')
    const failed = await onAssign(task.id, value)
    setBusy(false)
    if (failed) setError(failed)
  }

  return (
    <PropRow icon="user" label="담당자" htmlFor={editable ? 'prop-assignee' : undefined}>
      {editable ? (
        <div className="tdp-assign">
          <div className="tdp-assign-row">
            {current && <span className="tb-assignee"><Avatar user={{ id: task.assigneeId, name: task.assigneeName }} size="sm" /></span>}
            <select
              id="prop-assignee"
              className="tdp-ghost"
              value={value}
              onChange={(e) => {
                setValue(e.target.value)
                setError('')
              }}
            >
              <option value="">{current ? '담당자 빼기' : '배정할 팀원 고르기'}</option>
              {members.map((m) => <option key={m.userId} value={m.userId}>{m.name}</option>)}
            </select>
            {changed && (
              <button type="button" className="btn btn-primary btn-sm" disabled={busy} onClick={save}>
                {busy ? '배정 중…' : value ? '배정' : '빼기'}
              </button>
            )}
          </div>
          {error && <p className="hint bad" role="alert">{error}</p>}
          {!error && changed && value && (
            <p className="hint">
              배정하면 바로 진행 중으로 넘어가요{task.stage === 'REVIEW' ? '. 검토 중인 제출은 지워지고 새 담당자가 다시 해요' : ''}
            </p>
          )}
          {!error && changed && !value && <p className="hint">담당자를 빼면 할 일 칸으로 돌아가요</p>}
        </div>
      ) : (
        <span className="tdp-value">
          {task.assigneeName
            ? <><span className="tb-assignee"><Avatar user={{ id: task.assigneeId, name: task.assigneeName }} size="sm" /></span>{task.assigneeName}</>
            : <span className="muted">없음</span>}
        </span>
      )}
    </PropRow>
  )
}

/** 우선순위·라벨·시작일·마감일. 팀장·관리자(내 제안이면 나도)는 바로 바꿔요 */
function PropertiesRows({ task, canEdit, teamLabels, onProperties }) {
  const [labelInput, setLabelInput] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const labels = task.labels ?? []
  const pri = priorityOf(task.priority)

  // 저장 중에 또 바꾸면 아직 옛 라벨 목록으로 보내서 앞에 넣은 라벨이 사라져요. 하나씩 저장해요
  const saving = useRef(false)
  const save = async (patch) => {
    if (saving.current) return
    saving.current = true
    setBusy(true)
    setError('')
    const failed = await onProperties(task.id, propertiesPayload(task, patch))
    saving.current = false
    setBusy(false)
    if (failed) setError(failed)
  }

  const addLabel = (e) => {
    e.preventDefault()
    const name = labelInput.trim().slice(0, 30)
    if (!name || labels.includes(name) || saving.current) return
    if (labels.length >= 5) {
      setError('라벨은 5개까지 붙일 수 있어요')
      return
    }
    setLabelInput('')
    save({ labels: [...labels, name] })
  }

  return (
    <>
      <PropRow icon={pri.icon} iconClass={`is-pri-${pri.tone}`} label="우선순위" htmlFor={canEdit ? 'prop-priority' : undefined}>
        {canEdit ? (
          <select id="prop-priority" className="tdp-ghost" value={task.priority ?? 'NONE'} disabled={busy} onChange={(e) => save({ priority: e.target.value })}>
            {PRIORITIES.map((p) => <option key={p.key} value={p.key}>{p.label}</option>)}
          </select>
        ) : (
          <span className="tdp-value">{pri.label}</span>
        )}
      </PropRow>

      <PropRow icon="tag" label="라벨">
        <div className="tdp-labels">
          {labels.map((l) => (
            <span key={l} className="tb-chip">
              <i className={`tb-dot ${labelTone(l)}`} /><span className="tb-chip-text" title={l}>{l}</span>
              {canEdit && (
                <button type="button" className="tb-chip-x" aria-label={`${l} 라벨 빼기`} disabled={busy} onClick={() => save({ labels: labels.filter((x) => x !== l) })}>
                  <Icon name="close" size={10} />
                </button>
              )}
            </span>
          ))}
          {!labels.length && !canEdit && <span className="muted">없음</span>}
          {canEdit && labels.length < 5 && (
            <form onSubmit={addLabel} className="tdp-label-add">
              <label className="sr-only" htmlFor="prop-label">라벨 추가</label>
              <input
                id="prop-label"
                className="tdp-ghost"
                list="team-labels"
                value={labelInput}
                maxLength={30}
                onChange={(e) => setLabelInput(e.target.value)}
                placeholder={labels.length ? '+ 라벨' : '라벨 추가 (Enter)'}
              />
              <datalist id="team-labels">
                {teamLabels.filter((l) => !labels.includes(l)).map((l) => <option key={l} value={l} />)}
              </datalist>
            </form>
          )}
        </div>
      </PropRow>

      <PropRow icon="calendar" label="시작일" htmlFor={canEdit ? 'prop-start' : undefined}>
        {canEdit
          ? <input id="prop-start" className="tdp-ghost" type="date" value={task.startDate ?? ''} disabled={busy} onChange={(e) => save({ startDate: e.target.value || null })} />
          : <span className="tdp-value num">{task.startDate ? formatDue(task.startDate) : <span className="muted">없음</span>}</span>}
      </PropRow>

      <PropRow icon="clock" label="마감일" htmlFor={canEdit ? 'prop-due' : undefined}>
        {canEdit
          ? <input id="prop-due" className={`tdp-ghost${task.overdue ? ' bad' : ''}`} type="date" value={task.dueDate ?? ''} disabled={busy} onChange={(e) => save({ dueDate: e.target.value || null })} />
          : <span className={`tdp-value num${task.overdue ? ' bad' : ''}`}>{task.dueDate ? `${formatDue(task.dueDate)}${task.overdue ? ' · 지남' : ''}` : <span className="muted">없음</span>}</span>}
      </PropRow>
      {error && <p className="hint bad tdp-prop-error" role="alert">{error}</p>}
    </>
  )
}

const EVENT_ICON = {
  CREATED: 'plus',
  ASSIGNED: 'user',
  UNASSIGNED: 'user',
  STARTED: 'stage-progress',
  SUBMITTED: 'send',
  CANCELED: 'restore',
  APPROVED: 'checkCircle',
  REJECTED: 'restore',
  REOPENED: 'restore',
  RELEASED: 'leave',
}

/** 활동: 기록과 댓글을 시간 순서로 (탭에 따라 한쪽만) */
function ActivityFeed({ teamId, taskId, me, members, events, comments, failed, onComments }) {
  if (!comments || !events) return <p className="muted small">불러오는 중…</p>
  const items = [
    ...events.map((e) => ({ type: 'event', at: e.createdAt, key: `e${e.id}`, e })),
    ...comments.map((c) => ({ type: 'comment', at: c.createdAt, key: `c${c.id}`, c })),
  ].sort((a, b) => Date.parse(a.at) - Date.parse(b.at))
  if (!items.length) return failed ? null : <p className="muted small">아직 아무것도 없어요.</p>
  return (
    <ol className="tdp-feed">
      {items.map((it) => (
        <li key={it.key} className={`tl-item${it.type === 'comment' ? ' is-comment' : ''}`}>
          {it.type === 'comment' ? (
            <>
              <span className="tl-icon is-avatar">{initialOf(it.c.authorName)}</span>
              <CommentItem teamId={teamId} taskId={taskId} comment={it.c} me={me} members={members} onComments={onComments} />
            </>
          ) : (
            <>
              <span className={`tl-icon is-${it.e.kind.toLowerCase()}`}><Icon name={EVENT_ICON[it.e.kind] ?? 'more'} size={12} /></span>
              <HistoryLine teamId={teamId} e={it.e} personal={me.personal} />
            </>
          )}
        </li>
      ))}
    </ol>
  )
}

/** 지금 단계에서 내가 할 수 있는 버튼 (담당자: 시작·제출·취소, 팀장·관리자: 승인·반려·다시 열기) */
function StageActions({ teamId, task, me, submissionId, onStep, onAssign }) {
  const [mode, setMode] = useState(null) // submit | approve | reject | reopen
  const [seen, setSeen] = useState(null) // 승인·반려 창을 열 때 보고 있던 제출
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('') // 실패 문구는 이 버튼·폼 바로 위에 (보드 위 배너는 패널에 가려져요)
  const isAssignee = String(task.assigneeId) === String(me.userId)
  const canReview = canReviewTask(task, me)

  const step = async (action, body) => {
    setBusy(true)
    setError('')
    const ok = await onStep(task.id, action, body, setError)
    setBusy(false)
    if (ok) setMode(null)
    else setSeen(null) // 다시 낸 제출이면 활동에 새로 뜬 것을 보고 누르게 해요
    return ok
  }
  const review = (next) => {
    setSeen(submissionId)
    setMode(next)
  }
  /** 개인 공간: 담당자를 묻지 않고 나로 정해서 바로 시작해요 */
  const take = async () => {
    setBusy(true)
    setError('')
    const failed = await onAssign(task.id, me.userId)
    setBusy(false)
    if (failed) setError(failed)
  }
  const errorNode = error && <p className="error-banner" role="alert">{error}</p>

  if (mode === 'submit') {
    return (
      <>
        {errorNode}
        <SubmitForm teamId={teamId} busy={busy} onSubmit={(body) => step('submit', body)} onCancel={() => { setMode(null); setError('') }} />
      </>
    )
  }
  if (mode) {
    return (
      <>
      {errorNode}
      <MessageForm
        {...STAGE_MESSAGE[mode]}
        busy={busy}
        onSubmit={(message) => step(mode, mode === 'reopen' ? { message } : { message, submissionId: seen ?? submissionId })}
        onCancel={() => { setMode(null); setError('') }}
      />
      </>
    )
  }

  const buttons = []
  const canComplete = me.personal && me.canManage
  const complete = <button key="complete" type="button" className={task.stage === 'TODO' ? 'btn btn-secondary' : 'btn btn-primary grow'} disabled={busy} onClick={() => step('complete')}><Icon name="check" size={14} /> 완료</button>
  let hint = null
  if (task.stage === 'TODO') {
    if (isAssignee) {
      buttons.push(<button key="start" type="button" className="btn btn-primary grow" disabled={busy} onClick={() => step('start')}>시작하기</button>)
      buttons.push(<button key="submit" type="button" className="btn btn-secondary" disabled={busy} onClick={() => setMode('submit')}>바로 제출</button>)
    } else if (me.personal) {
      buttons.push(<button key="take" type="button" className="btn btn-primary grow" disabled={busy} onClick={take}>시작하기</button>)
    } else if (!task.assigneeId) {
      hint = me.canManage ? '아래에서 담당자를 배정하면 바로 진행 중으로 넘어가요.' : '팀장·관리자가 담당자를 배정할 때까지 기다리는 중이에요.'
    } else {
      hint = `${task.assigneeName}님이 시작하기를 기다리는 중이에요.`
    }
    if (canComplete) buttons.push(complete)
  } else if (task.stage === 'IN_PROGRESS') {
    if (canComplete) buttons.push(complete)
    if (isAssignee) {
      buttons.push(<button key="submit" type="button" className={canComplete ? 'btn btn-secondary' : 'btn btn-primary grow'} disabled={busy} onClick={() => setMode('submit')}><Icon name="send" size={14} /> 제출하기</button>)
    } else if (!canComplete) {
      hint = `${task.assigneeName}님이 진행 중이에요.`
    }
  } else if (task.stage === 'REVIEW') {
    if (canComplete) {
      buttons.push(complete)
    } else if (canReview) {
      buttons.push(<button key="approve" type="button" className="btn btn-primary grow" disabled={busy} onClick={() => review('approve')}><Icon name="check" size={14} /> 승인</button>)
      buttons.push(<button key="reject" type="button" className="btn btn-danger grow" disabled={busy} onClick={() => review('reject')}>반려</button>)
    } else if (me.canManage && isAssignee) {
      hint = '내가 맡은 일은 다른 팀장·관리자가 검토해요.'
    } else {
      hint = '팀장·관리자가 검토하는 중이에요.'
    }
    if (isAssignee) {
      buttons.push(<button key="cancel" type="button" className="btn btn-secondary" disabled={busy} onClick={() => step('cancel-submit')}>제출 취소</button>)
    }
  } else if (task.stage === 'DONE') {
    if (me.canManage) {
      buttons.push(<button key="reopen" type="button" className="btn btn-secondary grow" disabled={busy} onClick={() => setMode('reopen')}>다시 열기</button>)
    }
    hint = me.personal ? '완료한 일이에요.' : '승인돼서 완료된 일이에요.'
  }

  if (!buttons.length && !hint) return null
  return (
    <div className="tb-stage-actions">
      {errorNode}
      {hint && <p className="muted small">{hint}</p>}
      {buttons.length > 0 && <div className="row">{buttons}</div>}
    </div>
  )
}

/** 첨부 파일이 올라갈 팀 클라우드 폴더. 없으면 만들어요 */
const SUBMIT_FOLDER = '할 일 제출'

async function findSubmitFolder(teamId) {
  const folders = await api(`/api/teams/${teamId}/folders`)
  return folders.find((f) => f.parentId == null && f.name === SUBMIT_FOLDER)?.id ?? null
}

// 같은 팀에서 동시에 찾기·만들기를 하면 둘 다 만들려다 한쪽이 409 로 실패해요. 진행 중인 것을 같이 기다려요
const folderJobs = new Map()
function submitFolderId(teamId) {
  if (!folderJobs.has(teamId)) {
    const job = (async () => {
      const found = await findSubmitFolder(teamId)
      if (found) return found
      try {
        const created = await api(`/api/teams/${teamId}/folders`, {
          method: 'POST',
          body: JSON.stringify({ name: SUBMIT_FOLDER, parentId: null }),
        })
        return created.id
      } catch (e) {
        // 다른 팀원이 그사이 만들었으면 그 폴더를 써요
        const again = await findSubmitFolder(teamId).catch(() => null)
        if (again) return again
        throw e
      }
    })().finally(() => folderJobs.delete(teamId))
    folderJobs.set(teamId, job)
  }
  return folderJobs.get(teamId)
}

const NOTE_PLACEHOLDER = '한 일 (꼭 써야 해요)'

/**
 * 제출: 한 일 설명(필수) + 첨부 파일(팀 클라우드 "할 일 제출" 폴더) + GitHub 브랜치·링크 + 다른 링크.
 * 파일은 고르는 즉시 올라가고, 다 올라가야 제출할 수 있어요.
 */
/** 승인·반려·다시 열기 창 문구 (상세 창 버튼과 보드에서 끌어 놓을 때 같이 써요) */
export const STAGE_MESSAGE = {
  approve: { title: '승인', label: '승인하고 완료', placeholder: '한마디 (선택)', required: false, cls: 'btn-primary' },
  reject: { title: '반려', label: '반려하기', placeholder: '무엇을 고쳐야 하는지 써 주세요 (꼭 써야 해요)', required: true, cls: 'btn-danger' },
  reopen: { title: '다시 열기', label: '다시 열기', placeholder: '다시 여는 이유 (선택)', required: false, cls: 'btn-secondary' },
}

export function SubmitForm({ teamId, busy, onSubmit, onCancel, bare }) {
  const [note, setNote] = useState('')
  const [files, setFiles] = useState([]) // { key, name, progress, id?, fresh?, error? }
  const [branch, setBranch] = useState('')
  const [gitLink, setGitLink] = useState('')
  const [links, setLinks] = useState([''])
  const [error, setError] = useState('')
  const fileInput = useRef(null)
  // 올리는 중인 파일의 abort. 폼을 닫거나 파일을 빼면 멈춰서 클라우드에 주인 없는 파일이 남지 않게 해요
  const aborts = useRef(new Map())
  const gone = useRef(false)
  // 이 폼에서 새로 올린 파일 번호. 제출하지 않고 닫거나 빼면 휴지통으로 보내요 (있던 파일의 새 버전은 그대로 둬요)
  const fresh = useRef(new Set())
  const sending = useRef(false)
  const discard = (id) => {
    if (!fresh.current.delete(id)) return
    del(`/api/files/${id}`).catch(() => {}) // 못 지워도 클라우드에 남을 뿐이라 알리지 않아요
  }
  useEffect(() => {
    gone.current = false
    const map = aborts.current
    return () => {
      gone.current = true
      map.forEach((abort) => abort())
      map.clear()
      if (!sending.current) [...fresh.current].forEach(discard)
    }
  }, [])
  useUnsaved(!!(note.trim() || files.length || branch.trim() || gitLink.trim() || links.some((l) => l.trim())))

  const uploading = files.some((f) => !f.id && !f.error)
  const setFile = (key, patch) => setFiles((list) => list.map((f) => (f.key === key ? { ...f, ...patch } : f)))

  const pickFiles = async (e) => {
    const picked = Array.from(e.target.files || [])
    e.target.value = ''
    if (!picked.length) return
    if (files.length + picked.length > 10) {
      setError('파일은 10개까지 붙일 수 있어요')
      return
    }
    setError('')
    // 이름이 같은 파일을 또 붙이면 앞 파일의 새 버전이 되어 하나만 남아요. 이름을 바꿔 따로 올려요
    const taken = new Set(files.filter((f) => !f.error).map((f) => f.name))
    const items = picked.map((original) => {
      const name = taken.has(original.name) ? uniqueName(original.name, taken) : original.name
      taken.add(name)
      const file = name === original.name ? original : new File([original], name, { type: original.type, lastModified: original.lastModified })
      return { key: `${Date.now()}-${Math.random()}`, name, progress: 0, file }
    })
    setFiles((list) => [...list, ...items.map(({ file, ...rest }) => rest)]) // eslint-disable-line no-unused-vars
    let folderId
    try {
      folderId = await submitFolderId(teamId)
    } catch (err) {
      items.forEach((it) => setFile(it.key, { error: err.message || '폴더를 만들지 못했어요' }))
      return
    }
    if (gone.current) return
    await Promise.all(items.map(async (it) => {
      try {
        const job = upload(`/api/teams/${teamId}/files`, it.file, { folderId, fromTask: true },
          (p) => setFile(it.key, { progress: p }))
        aborts.current.set(it.key, job.abort)
        const res = await job.promise
        aborts.current.delete(it.key)
        if (!res.newVersion) fresh.current.add(res.file.id)
        if (gone.current) {
          discard(res.file.id)
          return
        }
        setFile(it.key, { id: res.file.id, name: res.file.name, progress: 1 })
      } catch (err) {
        aborts.current.delete(it.key)
        if (!gone.current) setFile(it.key, { error: err.message || '올리지 못했어요' })
      }
    }))
  }

  const setLink = (i, value) => setLinks(links.map((l, j) => (j === i ? value : l)))
  const ready = note.trim() && !uploading

  const submit = async (e) => {
    e.preventDefault()
    if (!note.trim()) {
      setError('무엇을 했는지 입력해 주세요')
      return
    }
    if (uploading || sending.current) return
    // 제출이 되면 이 폼이 먼저 닫혀요. 보내는 동안에는 붙인 파일을 치우지 않아요
    sending.current = true
    const ok = await onSubmit({
      note: note.trim(),
      fileIds: files.filter((f) => f.id).map((f) => f.id),
      branch: branch.trim() || null,
      links: [gitLink, ...links].map(withHttps).filter(Boolean),
    })
    if (!ok) sending.current = false
  }

  return (
    <form className="tb-stage-form" onSubmit={submit}>
      {!bare && <strong>제출하기</strong>}

      <label className="field" htmlFor="submit-note">
        <span>한 일 <em className="bad">필수</em></span>
        <textarea
          id="submit-note"
          rows={4}
          maxLength={2000}
          value={note}
          autoFocus
          onChange={(e) => {
            setNote(e.target.value)
            setError('')
          }}
          placeholder={NOTE_PLACEHOLDER}
        />
      </label>

      <div className="field">
        <span>첨부 파일 (선택 · 10개까지)</span>
        <p className="muted small tb-submit-help">팀 클라우드 "{SUBMIT_FOLDER}" 폴더에 저장돼요.</p>
        {files.length > 0 && (
          <ul className="tb-submit-files">
            {files.map((f) => (
              <li key={f.key} className={f.error ? 'is-error' : ''}>
                <Icon name="file" size={13} />
                <span className="grow">{f.name}</span>
                {f.error
                  ? <span className="bad small">{f.error}</span>
                  : !f.id && <span className="muted small num">{Math.round(f.progress * 100)}%</span>}
                <button
                  type="button"
                  className="icon-btn"
                  aria-label={`${f.name} 빼기`}
                  onClick={() => {
                    aborts.current.get(f.key)?.() // 올리는 중이면 멈춰요
                    aborts.current.delete(f.key)
                    if (f.id) discard(f.id)
                    setFiles((list) => list.filter((x) => x.key !== f.key))
                  }}
                >
                  <Icon name="close" size={12} />
                </button>
              </li>
            ))}
          </ul>
        )}
        <input ref={fileInput} type="file" multiple hidden onChange={pickFiles} />
        <button type="button" className="btn btn-secondary btn-sm" onClick={() => fileInput.current?.click()}>
          <Icon name="upload" size={13} /> 파일 첨부
        </button>
      </div>

      <div className="field">
        <span>GitHub (선택)</span>
        <input
          aria-label="푸시한 브랜치"
          value={branch}
          maxLength={200}
          onChange={(e) => setBranch(e.target.value)}
          placeholder="푸시한 브랜치"
        />
        <input
          aria-label="커밋 또는 PR 주소"
          value={gitLink}
          maxLength={500}
          onChange={(e) => setGitLink(e.target.value)}
          {...tidyUrl(gitLink, setGitLink)}
          placeholder="커밋·PR 주소"
        />
      </div>

      <div className="field">
        <span>다른 링크 (선택)</span>
        {links.map((link, i) => (
          <input
            key={i}
            aria-label={`링크 ${i + 1}`}
            value={link}
            maxLength={500}
            onChange={(e) => setLink(i, e.target.value)}
            {...tidyUrl(link, (v) => setLink(i, v))}
            placeholder="https://"
          />
        ))}
        {links.length < 4 && (
          <button type="button" className="link-button" onClick={() => setLinks([...links, ''])}>
            <Icon name="plus" size={12} /> 링크 더 붙이기
          </button>
        )}
      </div>

      {error && <p className="hint bad" role="alert">{error}</p>}
      <div className="row">
        <button type="button" className="btn btn-secondary grow" onClick={onCancel} disabled={busy}>취소</button>
        <button type="submit" className="btn btn-primary grow" disabled={busy || !ready}>
          {busy ? '제출 중…' : uploading ? '파일 올리는 중…' : '검토 요청'}
        </button>
      </div>
    </form>
  )
}

/** 승인·반려·다시 열기 한마디 */
export function MessageForm({ title, label, placeholder, required, cls, busy, onSubmit, onCancel, bare }) {
  const [message, setMessage] = useState('')
  const empty = !message.trim()
  useUnsaved(!empty)
  return (
    <form
      className="tb-stage-form"
      onSubmit={(e) => {
        e.preventDefault()
        if (required && empty) return
        onSubmit(message.trim() || null)
      }}
    >
      {!bare && <strong>{title}</strong>}
      <label className="sr-only" htmlFor="stage-message">{title} 메모</label>
      <textarea
        id="stage-message"
        rows={3}
        maxLength={2000}
        value={message}
        autoFocus
        onChange={(e) => setMessage(e.target.value)}
        placeholder={placeholder}
      />
      <div className="row">
        <button type="button" className="btn btn-secondary grow" onClick={onCancel} disabled={busy}>취소</button>
        <button type="submit" className={`btn ${cls} grow`} disabled={busy || (required && empty)}>
          {busy ? '처리 중…' : label}
        </button>
      </div>
    </form>
  )
}

const EVENT_TEXT = {
  CREATED: (e) => e.message === '템플릿' ? '팀을 만들 때 템플릿에 들어 있던 할 일이에요' : `${e.actorName ?? '누군가'}님이 ${e.message === '제안' ? '제안했어요' : '만들었어요'}`,
  ASSIGNED: (e) => (e.actorName && e.actorName !== e.targetName
    ? `${e.actorName}님이 ${e.targetName ?? '팀원'}님에게 맡겼어요`
    : `${e.targetName ?? '팀원'}님이 맡았어요`),
  UNASSIGNED: (e) => `${e.actorName ?? '누군가'}님이 ${e.targetName ?? '팀원'}님을 담당에서 뺐어요`,
  STARTED: (e) => `${e.actorName ?? '담당자'}님이 시작했어요`,
  SUBMITTED: (e) => `${e.actorName ?? '담당자'}님이 제출했어요`,
  CANCELED: (e) => `${e.actorName ?? '담당자'}님이 제출을 취소했어요`,
  APPROVED: (e, personal) => `${e.actorName ?? '누군가'}님이 ${personal ? '완료' : '승인'}했어요`,
  REJECTED: (e) => `${e.actorName ?? '누군가'}님이 반려했어요`,
  REOPENED: (e) => `${e.actorName ?? '누군가'}님이 다시 열었어요`,
  RELEASED: (e) => `${e.targetName ?? '담당자'}님이 팀을 나가 담당자가 비었어요`,
}

/** 기록 한 줄: "OO님이 제출했어요 · 3시간 전" + 한 일·브랜치·파일·링크 */
function HistoryLine({ teamId, e, personal }) {
  return (
    <div className="tl-body">
      <p className="tl-line">
        {(EVENT_TEXT[e.kind] ?? (() => e.kind))(e, personal)}
        <time className="muted" dateTime={e.createdAt} title={formatTime(e.createdAt)}> · {relativeTime(e.createdAt)}</time>
      </p>
      {e.kind !== 'CREATED' && e.message && <p className="tl-msg">{e.message}</p>}
      {(e.branch || e.files?.length > 0 || e.links?.length > 0) && (
        <div className="tl-attach">
          {e.branch && <span className="tb-chip"><Icon name="commit" size={12} /> <code>{e.branch}</code></span>}
          {e.files?.map((f) => (f.deleted
            ? <span key={`f${f.id}`} className="tb-chip is-dim"><Icon name="file" size={12} /> <s>{f.name}</s></span>
            : <Link key={`f${f.id}`} className="tb-chip is-link" to={`/teams/${teamId}/cloud?file=${f.id}${f.versionId ? `&version=${f.versionId}` : ''}`}><Icon name="file" size={12} /> {f.name}</Link>))}
          {e.links?.map((l, i) => {
            // 앱 안 주소는 "/..." 만 (/\evil.com · //evil.com 처럼 밖으로 나가는 모양은 빼요), 밖 주소는 http(s) 만 링크로 그려요
            const key = `${i}-${l}`
            if (/^\/(?![/\\])/.test(l)) return <Link key={key} className="tb-chip is-link" to={l}><Icon name="link" size={12} /> {l}</Link>
            if (/^https?:\/\//i.test(l)) {
              return <a key={key} className="tb-chip is-link" href={l} target="_blank" rel="noopener noreferrer"><Icon name="link" size={12} /> {l.replace(/^https?:\/\//i, '')}</a>
            }
            return <span key={key} className="tb-chip" title="열 수 없는 주소예요"><Icon name="link" size={12} /> {l}</span>
          })}
        </div>
      )}
    </div>
  )
}

function EditTaskForm({ task, onSave, onCancel }) {
  // 지금 카드 값 (창이 열려 있는 동안 아래 마감일 칸이나 다른 팀원이 바꾸면 따라 바뀌어요)
  const latest = {
    title: task.title,
    description: task.description || '',
    dueDate: task.dueDate || '',
  }
  // 창을 열 때의 값. 서버가 이 값과 견줘서, 내가 고친 칸만 저장하고 그 사이 남이 고친 칸은 그대로 둬요
  const [opened] = useState(latest)
  const [form, setForm] = useState(latest)
  const [busy, setBusy] = useState(false)
  // 같은 칸을 남도 고쳐서 저장이 막힌 뒤. 지금 저장된 값을 보여 주고, 다시 저장하면 내 글로 바꿔요
  const [conflict, setConflict] = useState(false)

  const change = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  const touched = (key) => form[key].trim() !== opened[key].trim()
  const unchanged = !touched('title') && !touched('description') && !touched('dueDate')
  useUnsaved(!unchanged)
  const clash = (key) => conflict && touched(key) && latest[key].trim() !== opened[key].trim() && latest[key].trim() !== form[key].trim()
  const clashNote = (key, name) => clash(key) && (
    <p className="hint tb-edit-clash">지금 저장된 {name}: {latest[key] || '없음'}. 다시 저장하면 내가 쓴 내용으로 바뀌어요</p>
  )

  const submit = async (e) => {
    e.preventDefault()
    if (!form.title.trim()) return
    setBusy(true)
    const base = conflict ? latest : opened
    const mine = (key) => (touched(key) ? form[key] : base[key])
    const ok = await onSave({ title: mine('title'), description: mine('description'), dueDate: mine('dueDate'), base })
    if (!ok) setConflict(true)
    setBusy(false)
  }

  return (
    <form className="tb-edit" onSubmit={submit}>
      <label className="field" htmlFor="edit-title">
        <span>제목</span>
        <input id="edit-title" value={form.title} maxLength={200} autoFocus onChange={change('title')} />
      </label>
      {!form.title.trim() && <p className="hint bad">제목을 입력해 주세요</p>}
      {clashNote('title', '제목')}

      <label className="field" htmlFor="edit-due">
        <span>마감일</span>
        <span className="row">
          <input id="edit-due" type="date" className="grow" value={form.dueDate} onChange={change('dueDate')} />
          {form.dueDate && (
            <button type="button" className="link-button" onClick={() => setForm({ ...form, dueDate: '' })}>
              지우기
            </button>
          )}
        </span>
      </label>
      {clashNote('dueDate', '마감일')}

      <label className="field" htmlFor="edit-description">
        <span>목표 · 해야 할 일</span>
        <textarea
          id="edit-description"
          rows={5}
          value={form.description}
          maxLength={5000}
          onChange={change('description')}
          placeholder="목표와 해야 할 일"
        />
      </label>
      {clashNote('description', '내용')}

      <div className="tb-detail-actions">
        <button type="button" className="btn btn-secondary grow" onClick={onCancel} disabled={busy}>
          취소
        </button>
        <button type="submit" className="btn btn-primary grow" disabled={busy || unchanged || !form.title.trim()}>
          {busy ? '저장 중…' : '저장'}
        </button>
      </div>
    </form>
  )
}
