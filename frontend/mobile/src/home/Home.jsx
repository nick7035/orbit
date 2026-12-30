import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import Push from '../me/Push.jsx'
import Bell from '../alerts/Bell.jsx'
import Avatar from '../../../src/components/Avatar.jsx'
import Icon from '../../../src/components/Icon.jsx'
import Modal from '../../../src/components/Modal.jsx'
import { usePhonePasses } from '../../../src/components/PhonePasses.jsx'
import { dayLabel, endsSoon } from '../../../src/phonePass.js'
import { todayKst, useNow } from '../../../src/pages/overview/useNow.js'
import { STAGE_ICON, STAGE_LABEL } from '../../../src/pages/task/taskCommon.js'
import { Chats } from '../chat/ChatList.jsx'
import { dueState, finalLabel, homeSummary, tasksFor } from '../lib/rules.js'
import { canShowQr, Failure, Header, Loading, useMobile } from '../shell/navigation.jsx'
import useAct from '../shell/useAct.js'
import useData from '../shell/useData.js'
import useRefresh from '../shell/useRefresh.js'
import useBoard from '../task/useBoard.js'

const TeamJoinQr = lazy(() => import('../../../src/components/TeamJoinQr.jsx'))

export default function Home() {
  const { team, chat, reloadTeams, sheet, open, close } = useMobile()
  const base = `/api/teams/${team.id}`
  const manage = !team.personal && ['LEADER', 'MANAGER'].includes(team.myRole)
  useEffect(() => {
    if (sheet?.name === 'qr' && !canShowQr(team)) close()
  }, [team, sheet, close])
  const { board, checkRole } = useBoard()
  const joins = useData(manage && base + '/join-requests', checkRole)
  const { data: phonePass } = usePhonePasses()
  const { mine, review } = board.data ? tasksFor(board.data) : { mine: [], review: [] }
  const today = todayKst(useNow())
  const summary = homeSummary(mine, today, team.personal)
  const final = finalLabel(team.finalDeadline, today, team.template === 'TRAVEL')
  const reviews = !team.personal && board.data?.me.canManage ? review : []
  const requests = manage && joins.data ? joins.data : []
  const [revision, setRevision] = useState(0)
  const refresh = useRefresh(useCallback(() => {
    board.reload()
    joins.reload()
    chat.reload()
    setRevision(n => n + 1)
  }, [board.reload, joins.reload, chat.reload]),
  n => Number(n.teamId) === team.id && ['TASK', 'TEAM'].includes(n.type))
  const { act, busy, error, setError } = useAct(refresh, checkRole)

  return <>
    <Header refresh={() => { refresh(); reloadTeams() }}>
      {canShowQr(team) && <button className="m-plain" aria-label="팀 가입 QR" onClick={() => open('qr')}>QR</button>}
      <Bell />
    </Header>
    {sheet?.name === 'qr' && canShowQr(team) && <Suspense fallback={null}>
      <TeamJoinQr teamId={team.id} onClose={close} />
    </Suspense>}
    <main className="m-scroll">
      <Push card />
      {endsSoon(phonePass, Date.now()) &&
        <p className="m-card">{dayLabel(phonePass.current.expiresAt)}까지 허용된 와이파이에서 한 번 열어 주세요.</p>}
      <section className="m-section">
        {board.data ? <h1 className="m-headline">{summary.title}</h1>
          : board.error ? <h1 className="m-headline">내 할 일</h1> : <Loading label="할 일을 불러오고 있어요" />}
        {board.data && (summary.late > 0 || final) && <p className="m-subline">
          {summary.late > 0 && <b className="bad">{summary.late}개는 마감이 지났어요</b>}
          {summary.late > 0 && final && ' · '}{final}
        </p>}
        <Failure error={board.error} retry={board.reload} />
        {mine.map(t => <TaskRow key={t.id} task={t} today={today} team={team} />)}
      </section>
      {(requests.length > 0 || reviews.length > 0 || (manage && joins.error)) && <section className="m-section">
        <h2>확인할 일</h2>
        <Failure error={manage && joins.error} retry={joins.reload} />
        {requests.map(r => <div className="m-row" key={r.id}>
          <Avatar user={{ id: r.userId, name: r.userName }} />
          <span className="m-grow"><b>{r.userName}님의 가입 신청</b><small>{r.userEmail}</small></span>
          <span className="m-pair">
            <button className="secondary" disabled={busy} onClick={() => { setError(''); open('deny', r) }}>거절</button>
            <button disabled={busy} onClick={() => act(`/join-requests/${r.id}/approve`)}>수락</button>
          </span>
        </div>)}
        {reviews.map(task => <Link className="m-row" key={task.id} to={`/m/t/${team.id}/tasks/${task.id}`}>
          <Avatar user={{ id: task.assigneeId, name: task.assigneeName }} />
          <span className="m-grow"><b>{task.assigneeName ?? '담당자 없음'}</b><small>{task.title} 제출</small></span>
          <span className="m-look">보기</span>
        </Link>)}
      </section>}
      {!sheet && error && <p role="alert" className="m-error">{error}</p>}
      {!team.personal && <Chats onlyUnread revision={revision} />}
    </main>
    {sheet?.name === 'deny' && <Modal title={sheet.data.userName + '님의 신청을 거절할까요?'} onClose={close}>
      {error && <p className="m-error">{error}</p>}
      <button disabled={busy} onClick={() => act(`/join-requests/${sheet.data.id}/reject`)}>거절하기</button>
    </Modal>}
  </>
}

function TaskRow({ task, today, team }) {
  const sent = !team.personal && task.stage === 'REVIEW'
  const due = dueState(task.dueDate, today)
  return <Link className={sent ? 'm-row m-task is-sent' : 'm-row m-task'} to={`/m/t/${team.id}/tasks/${task.id}`}>
    <Icon name={STAGE_ICON[task.stage]} size={24} title={STAGE_LABEL[task.stage]} />
    <span className="m-grow">{task.title}<small>{['#' + task.number, ...task.labels?.slice(0, 2) ?? []].join(' · ')}</small></span>
    <span className={'m-due ' + (sent ? '' : due.tone)}>{sent ? '검토 중' : due.text}</span>
  </Link>
}
