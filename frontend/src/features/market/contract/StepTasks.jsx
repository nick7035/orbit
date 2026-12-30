import { useCallback, useEffect, useRef, useState } from 'react'
import { get, patch, post } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { fetchProgress, planWorkspace } from './contractApi.js'
import { checkPlan, stepCards } from './contractNow.js'

/**
 * 외주 화면의 단계 안에 보이는 할 일. Orbit [외주] 팀 공간의 보드를 그대로 써요 (따로 저장하지 않아요).
 *   전문가: 체크하면 보드의 카드도 완료돼요. 혼자 하는 일은 보드를 안 열어도 되게
 *   의뢰인: 팀 공간에 못 들어가서 끝낸 수만 봐요
 */
export function useStepBoard(c) {
  const teamId = c?.workspaceTeamId ?? null
  const id = c?.id
  const client = c?.role === 'CLIENT'
  const on = !!c && c.status !== 'PENDING_PAYMENT' && (client || !!teamId)
  const [board, setBoard] = useState(null) // 전문가: 보드 { columns, me }
  const [progress, setProgress] = useState(null) // 의뢰인: 작업 현황
  const [tried, setTried] = useState(false) // 한 번이라도 답이 왔는지 (실패도)
  const seq = useRef(0)
  const load = useCallback(async () => {
    const mine = ++seq.current // 늦게 온 옛 답이 방금 체크한 것을 되돌리지 않게
    const data = client ? await fetchProgress(id) : await get(`/api/teams/${teamId}/board`)
    if (mine === seq.current) (client ? setProgress : setBoard)(data)
  }, [client, id, teamId])
  useEffect(() => {
    if (!on) return undefined
    const refresh = () => document.visibilityState !== 'hidden' && load().catch(() => {}) // 못 받으면 할 일만 안 보여요
    load().catch(() => {}).finally(() => setTried(true))
    const timer = setInterval(refresh, 20000)
    window.addEventListener('focus', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
    }
  }, [on, load])
  return { id, teamId, board, progress, load, ready: !on || tried }
}

/** 의뢰인: 이 단계의 할 일을 몇 개 끝냈는지 */
export function StepCount({ tasks, n }) {
  const cards = (tasks.progress?.columns ?? []).flatMap((x) => x.cards).filter((x) => x.step === n && !x.handIn)
  if (!cards.length) return null
  const done = cards.filter((x) => x.stage === 'DONE').length
  return (
    <div className="st-count">
      <span>{cards.length}개 중 <b className="num">{done}개</b> 끝났어요</span>
      <i role="img" aria-label={`${Math.round((done / cards.length) * 100)}%`}><i style={{ width: `${(done / cards.length) * 100}%` }} /></i>
    </div>
  )
}

/** 전문가: n번째 단계의 할 일. active(지금 하는 단계)면 체크하고 더할 수 있고, 아니면 접어 둬요 */
export default function StepTasks({ tasks, n, dueDate, active }) {
  const { id, teamId, board, load } = tasks
  const [busy, setBusy] = useState(null) // 바꾸는 중인 카드 id ('add' 는 더하는 중)
  const [error, setError] = useState('')
  const [title, setTitle] = useState(null) // null 이면 더하기 칸이 접혀 있어요
  if (!board) return null
  const cards = stepCards(board.columns, n)
  const me = board.me
  const base = `/api/teams/${teamId}/tasks`

  const done = cards.filter((t) => t.stage === 'DONE').length
  const head = cards.length > 0 && <p className="nw-meta">{cards.length}개 중 {done}개 끝났어요</p>
  if (!active) {
    if (!cards.length) return null
    const list = (
      <ul className="st-list is-still">
        {cards.map((t) => <li key={t.id} className={t.stage === 'DONE' ? 'is-done' : undefined}><span className="st-box" aria-hidden="true">{t.stage === 'DONE' && <Icon name="check" size={13} />}</span><span>{t.title}</span></li>)}
      </ul>
    )
    return <>{head}{list}</>
  }

  const act = async (key, fn) => {
    if (busy) return false
    setBusy(key)
    setError('')
    let ok = true
    try {
      await fn()
    } catch (e) {
      setError(e.message)
      ok = false
    }
    await load().catch(() => {}) // 중간에 실패해도 지금 상태를 다시 보여 줘요
    setBusy(null)
    return ok
  }
  const check = (t, steps) => act(t.id, async () => {
    let now = t
    for (const step of steps) {
      if (step === 'assign') now = await patch(`${base}/${t.id}/assignee`, { assigneeId: me.userId })
      else if (step === 'submit') now = await post(`${base}/${t.id}/submit`, { note: '외주 화면에서 체크했어요' })
      else if (step === 'approve') now = await post(`${base}/${t.id}/approve`, { submissionId: now.submissionId })
      else now = await post(`${base}/${t.id}/${step}`, {})
    }
  })
  const add = async () => {
    const text = title.trim()
    if (!text) return
    // 혼자 하는 일이면 바로 내가 맡고, 팀이면 담당은 보드에서 정해요
    if (await act('add', async () => {
      const t = await post(base, { title: text, assigneeId: me.canSelfReview ? me.userId : null, dueDate: dueDate || null })
      await patch(`${base}/${t.id}/properties`, { priority: 'NONE', labels: ['외주', `${n}단계`], startDate: null, dueDate: dueDate || null })
    })) setTitle('')
  }

  return (
    <div className="st">
      {head}
      {cards.length > 0 && (
        <ul className="st-list" aria-label="이 단계의 할 일">
          {cards.map((t) => {
            const { steps, note } = checkPlan(t, me)
            const isDone = t.stage === 'DONE'
            return (
              <li key={t.id} className={`${isDone ? 'is-done' : ''}${busy === t.id ? ' is-busy' : ''}`}>
                <button type="button" role="checkbox" aria-checked={isDone ? 'true' : t.stage === 'REVIEW' ? 'mixed' : 'false'} disabled={!steps || !!busy} onClick={() => check(t, steps)}>
                  <span className="st-box" aria-hidden="true">{(isDone !== (busy === t.id)) && <Icon name="check" size={13} />}</span>
                  <span>{t.title}</span>
                  {note && <small>{note}</small>}
                </button>
              </li>
            )
          })}
        </ul>
      )}
      {error && <p className="nw-warn" role="alert">{error}</p>}
      {title === null ? (
        <div className="st-add">
          <button type="button" className="nw-chip" onClick={() => setTitle('')}><Icon name="plus" size={13} />할 일 추가</button>
          {cards.length === 0 && <button type="button" className="nw-chip" disabled={!!busy} onClick={() => act('plan', () => planWorkspace(id))}><Icon name="sparkles" size={13} />{busy === 'plan' ? 'AI가 나누는 중… (10초쯤)' : 'AI로 할 일 나누기'}</button>}
        </div>
      ) : (
        <form className="st-form" onSubmit={(e) => { e.preventDefault(); add() }}>
          <input autoFocus value={title} maxLength={200} placeholder="예: 예약 완료 화면" aria-label="추가할 할 일"
            onChange={(e) => setTitle(e.target.value)} onKeyDown={(e) => e.key === 'Escape' && setTitle(null)} />
          <button type="submit" className="btn btn-surface btn-sm" disabled={!title.trim() || !!busy}>{busy === 'add' ? '넣는 중…' : '넣기'}</button>
          <button type="button" className="btn btn-ghost btn-sm" onClick={() => setTitle(null)}>닫기</button>
        </form>
      )}
    </div>
  )
}
