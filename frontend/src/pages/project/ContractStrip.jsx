import { useEffect, useState } from 'react'
import { api, get } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { formatDay } from '../../format.js'
import { openMarket } from '../../paths.js'
import { fetchContract } from '../../features/market/contract/contractApi.js'
import { contractNow, dueText } from '../../features/market/contract/contractNow.js'
import './contract-strip.css'

/**
 * [외주] 팀 공간 맨 위 띠 (대시보드 · 할 일 보드): 누구의 일이고, 지금 몇 단계이고, 언제까지인지.
 * Orbit 은 전문가가 일하는 곳, 의뢰인이 보는 곳은 마켓이라 여기서는 마켓으로 가는 버튼만 둬요.
 * 지금 단계의 할 일을 다 끝내면 의뢰인에게 상황을 올리자고 권하고, 누르면 끝낸 할 일로 글이 채워진 채 열려요.
 *   columns: 보드가 이미 받은 칸들 (카드를 옮기면 바로 따라가요). 없으면 직접 받아요
 */
export default function ContractStrip({ teamId, contractId, columns }) {
  const [c, setC] = useState(null)
  const [sharedAt, setSharedAt] = useState(undefined) // 마지막으로 올린 때. undefined 면 아직 몰라요
  const [own, setOwn] = useState(null)
  const needBoard = !columns
  useEffect(() => {
    let alive = true
    // 못 받으면 띠만 안 보여요 (할 일은 그대로 쓸 수 있게)
    const load = () => {
      fetchContract(contractId).then((v) => alive && setC(v)).catch(() => {})
      get(`/api/market/contracts/${contractId}/devlogs`).then((p) => alive && setSharedAt(p.lastSharedAt)).catch(() => {})
      if (needBoard) api(`/api/teams/${teamId}/board`).then((b) => alive && setOwn(b.columns)).catch(() => {})
    }
    load()
    window.addEventListener('focus', load) // 마켓 창에서 올리거나 보내고 돌아왔을 때
    return () => {
      alive = false
      window.removeEventListener('focus', load)
    }
  }, [teamId, contractId, needBoard])

  if (!c || c.role !== 'WORKER') return null
  const now = contractNow(c, columns ?? own, sharedAt)
  const next = sharedAt === undefined ? null : now.next // 올렸는지 모를 때는 권하지 않아요
  const m = c.milestones[now.index]
  const due = m && m.status !== 'SUBMITTED' ? dueText(m.dueDate) : null
  const late = due?.endsWith('지났어요')
  const page = `/contracts/${c.id}`
  const canShare = c.status === 'IN_PROGRESS' && !c.awaitingAcceptance

  return (
    <section className={`sheet cs${next ? ' is-ready' : ''}`} aria-label="외주 한눈에 보기">
      <div className="cs-main">
        <p className="cs-name"><b>{c.title}</b><span>의뢰인 {c.client.name}</span></p>
        <ol className="cs-steps">
          {c.milestones.map((x, i) => {
            const state = x.status === 'APPROVED' ? 'done' : i === now.index ? 'now' : 'next'
            return (
              <li key={x.id} className={`is-${state}`} aria-current={state === 'now' ? 'step' : undefined}>
                <i aria-hidden="true">{state === 'done' ? <Icon name="check" size={12} /> : i + 1}</i>{x.title}
              </li>
            )
          })}
        </ol>
        <p className="cs-now">
          {(next || !now.next) && now.text && <b>{now.text}</b>}
          {!next && now.tasks?.total > 0 && <span>할 일 {now.tasks.total}개 중 <b className="num">{now.tasks.done}개</b> 끝났어요</span>}
          {due && <span className={late ? 'bad' : undefined}>{formatDay(m.dueDate)}까지 · {due}</span>}
        </p>
      </div>
      <div className="cs-actions">
        <button type="button" className="btn btn-ghost btn-sm" onClick={() => openMarket(page)}>마켓에서 보기 <Icon name="arrowUpRight" size={14} /></button>
        {next === 'submit'
          ? <button type="button" className="btn btn-primary btn-sm" onClick={() => openMarket(`${page}?tab=log`)}>작업물 보내러 가기</button>
          : canShare && (
            <button type="button" className={`btn btn-sm ${next ? 'btn-primary' : 'btn-secondary'}`} onClick={() => openMarket(`${page}?tab=log&write=1&fill=1`)}>
              <Icon name="image" size={14} /> 지금 상황 올리기
            </button>
          )}
      </div>
    </section>
  )
}
