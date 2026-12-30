import { useCallback, useRef } from 'react'
import { Link } from 'react-router-dom'
import Avatar from '../../../src/components/Avatar.jsx'
import FileTypeIcon from '../../../src/components/FileTypeIcon.jsx'
import Icon from '../../../src/components/Icon.jsx'
import { todayKst, useNow } from '../../../src/pages/overview/useNow.js'
import { STAGE_LABEL } from '../../../src/pages/task/taskCommon.js'
import { dueText, feedbackOf, safeLink, submissionOf, taskActions, whenLabel } from '../lib/rules.js'
import MobileText, { MobileLink } from '../shell/MobileText.jsx'
import { Failure, Header, Loading, useGone, useMobile } from '../shell/navigation.jsx'
import useAct from '../shell/useAct.js'
import useData from '../shell/useData.js'
import useRefresh from '../shell/useRefresh.js'
import TaskSheet from './TaskSheet.jsx'
import useBoard from './useBoard.js'

const ACTION = { submit: '제출하기', 'cancel-submit': '제출 취소', review: '검토하기', complete: '완료하기' }

// 할 일은 보기만 해요. 고치기 · 체크하기 · 댓글 쓰기는 웹 화면에서 해요.
export default function TaskPage({ id }) {
  const { team, sheet, open } = useMobile()
  const today = todayKst(useNow())
  const { board, checkRole } = useBoard()
  // 다시 받기에 실패해도 보던 할 일과 시트에 쓰던 글은 그대로 둬요.
  const shown = useRef()
  if (board.data) shown.current = board.data
  const column = shown.current?.columns.find(c => c.tasks.some(t => t.id === id))
  const task = column?.tasks.find(t => t.id === id)
  const path = `/api/teams/${team.id}/tasks/${id}`
  const events = useData(path + '/events')
  const checklist = useData(task?.checklistTotal > 0 && path + '/checklist')
  const comments = useData(task?.commentCount > 0 && path + '/comments')
  const refresh = useRefresh(useCallback(() => {
    board.reload()
    events.reload()
    checklist.reload()
    comments.reload()
  }, [board.reload, events.reload, checklist.reload, comments.reload]),
  n => Number(n.teamId) === team.id && ['TASK', 'DEADLINE', 'MENTION'].includes(n.type))
  const { act, busy, error, setError } = useAct(refresh, checkRole)
  useGone(!!board.data && !task, '지워진 할 일이에요')

  // 반려 이유가 늦게 끼어들어 글이 밀리지 않게 기록까지 받고 그려요.
  if (!task || !(events.data || events.error)) return <>
    <Header title="할 일" back="/m" />
    <main className="m-scroll">
      <Failure error={board.error} retry={refresh} />
      {!board.error && <Loading label="할 일을 불러오고 있어요" />}
    </main>
  </>

  const due = dueText(task, today)
  const who = !team.personal && (task.assigneeName ?? '담당자 없음')
  const feedback = feedbackOf(task, events.data)
  const sent = submissionOf(task, events.data)
  const actions = taskActions(task, shown.current.me)
  const empty = !task.description && !sent && !feedback && !task.checklistTotal && !task.commentCount
  return <>
    <Header title={`#${task.number} · ${column.name ?? STAGE_LABEL[task.stage]}`} back="/m" />
    <main className="m-scroll">
      <section className="m-section">
        <h2 className="m-title">{task.title}</h2>
        <p className="m-subline">
          {[who, due.text && <b key="due" className={due.tone}>{due.text}</b>, ...task.labels ?? []].filter(Boolean)
            .flatMap((part, i) => i ? [' · ', part] : [part])}
        </p>
        <Failure error={board.error || events.error} retry={refresh} />
        {feedback && <div className="m-card m-feedback">
          <b>{feedback.kind === 'REJECTED' ? '고쳐야 하는 이유' : '다시 연 이유'}</b>
          <div className="m-select"><MobileText text={feedback.message || '남긴 말이 없어요'} /></div>
          <small>{[feedback.actorName, whenLabel(feedback.createdAt)].filter(Boolean).join(' · ')}</small>
        </div>}
        {empty && <p>적힌 내용이 없어요</p>}
      </section>
      {sent && <section className="m-section">
        <h2>제출한 내용</h2>
        <div className="m-select"><MobileText text={sent.message} /></div>
        {sent.branch && <code className="m-select">{sent.branch}</code>}
        {sent.links?.map((l, i) => <div key={i} className="m-links">{safeLink(l) ? <MobileLink href={l} /> : l}</div>)}
        {sent.files?.map(f => f.deleted ? <div key={f.id} className="m-row"><s>{f.name}</s></div> :
          <Link key={f.id} className="m-row" to={`/m/t/${team.id}/files/${f.id}${f.versionId ? `?version=${f.versionId}` : ''}`}>
            <FileTypeIcon name={f.name} size={40} />
            <span className="m-grow">{f.name}</span>
          </Link>)}
        <small>{[sent.actorName, whenLabel(sent.createdAt)].filter(Boolean).join(' · ')}</small>
      </section>}
      {task.description && <section className="m-section">
        <h2>설명</h2>
        <div className="m-select"><MobileText text={task.description} /></div>
      </section>}
      {task.checklistTotal > 0 && <section className="m-section">
        <h2>체크리스트 {task.checklistDone}/{task.checklistTotal}</h2>
        <Failure error={checklist.error} retry={checklist.reload} />
        <ul className="m-checks">
          {checklist.data?.map(c => <li key={c.id} className={c.done ? 'is-done' : ''}>
            <Icon name={c.done ? 'stage-done' : 'stage-todo'} size={20} title={c.done ? '끝냄' : '남음'} />{c.title}
          </li>)}
        </ul>
      </section>}
      {task.commentCount > 0 && <section className="m-section">
        <h2>댓글 {task.commentCount}</h2>
        <Failure error={comments.error} retry={comments.reload} />
        {comments.data?.filter(c => !c.deleted).map(c => <div key={c.id} className="m-comment">
          <Avatar user={{ id: c.authorId, name: c.authorName ?? '알 수 없음' }} />
          <div className="m-grow">
            <div className="m-line"><b className="m-cut">{c.authorName ?? '알 수 없음'}</b><time>{whenLabel(c.createdAt)}</time></div>
            <div className="m-select"><MobileText text={c.body} mentions={c.mentions} /></div>
          </div>
        </div>)}
      </section>}
    </main>
    {actions.length > 0 && <div className="m-input m-actions">
      {actions.map(mode => <button key={mode} className={mode === 'cancel-submit' ? 'secondary' : undefined}
        disabled={busy || (mode === 'review' && !events.data)}
        onClick={() => { setError(''); open('task', mode) }}>{ACTION[mode]}</button>)}
    </div>}
    {sheet?.name === 'task' && <TaskSheet key={sheet.id} mode={sheet.data} submissionId={sent?.id ?? task.submissionId} {...{ task, act, busy, error }} />}
  </>
}
