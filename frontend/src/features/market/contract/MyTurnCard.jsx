import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { get } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { won } from './contractApi.js'

/**
 * "내 차례" 요약 (맡긴 일 맨 위, 12/17 의뢰인 기능 추천 1).
 * 의뢰인이 지금 해야 할 일을 한 줄씩 모아요: 결제 · 납품 확인 · 작업자 질문 답하기 · 새 소식.
 * 받은 견적 비교는 "내가 올린 일" 목록이 줄마다 알려 줘요.
 * 외주 목록은 화면이 이미 받은 것을 쓰고, 진행 중인 외주의 소식만 따로 받아요 (실패하면 그 줄만 빠져요).
 */
const FIRST = 3 // 처음에 보여 주는 개수. 나머지는 "더 보기" 로

export default function MyTurnCard({ contracts }) {
  const [all, setAll] = useState(false)
  const [logs, setLogs] = useState({}) // 외주 id → 올라온 상황 (useDevlogs 와 같은 응답)
  const working = contracts.filter((c) => c.status === 'IN_PROGRESS')
  const workingIds = working.map((c) => c.id).join(',')

  useEffect(() => {
    let alive = true
    workingIds.split(',').filter(Boolean).forEach((id) => {
      get(`/api/market/contracts/${id}/devlogs`).then((p) => alive && setLogs((x) => ({ ...x, [id]: p }))).catch(() => {})
    })
    return () => {
      alive = false
    }
  }, [workingIds])

  const todo = []
  contracts.filter((c) => c.status === 'PENDING_PAYMENT').forEach((c) => todo.push({
    key: `pay-${c.id}`, tone: 'warn', icon: 'lock', text: `"${c.title}" 결제를 기다려요`, sub: `${won(c.totalAmount)} · 결제하면 작업이 시작돼요`,
    to: `/contracts/${c.id}`, cta: '결제하기',
  }))
  working.filter((c) => c.waitingForMe && !c.awaitingAcceptance).forEach((c) => todo.push({
    key: `check-${c.id}`, tone: 'warn', icon: 'checkCircle', text: `"${c.title}" 작업물을 확인해 주세요`, sub: '확인하지 않으면 정해진 기간 뒤 자동 확정돼요',
    to: `/contracts/${c.id}?tab=steps`, cta: '확인하기',
  }))
  working.filter((c) => c.overdueDays > 0).forEach((c) => todo.push({
    key: `late-step-${c.id}`, tone: 'bad', icon: 'alert', text: `"${c.title}" ${c.overdueStep} 단계가 ${c.overdueDays}일 늦었어요`,
    sub: '마감일이 지났는데 아직 작업물이 없어요. 전문가에게도 알림이 갔어요', to: '/messages', cta: '물어보기',
  }))
  working.forEach((c) => {
    const p = logs[c.id]
    if (!p) return
    const asked = p.items.filter((d) => d.question && !d.answer).length
    if (asked > 0) todo.push({
      key: `ask-${c.id}`, tone: 'warn', icon: 'chat', text: `"${c.title}" 전문가가 ${asked}가지를 물어봤어요`, sub: '답하면 채팅에도 남아요',
      to: `/contracts/${c.id}?tab=log`, cta: '답하기',
    })
    else if (p.unread > 0) todo.push({
      key: `log-${c.id}`, tone: 'accent', icon: 'note', text: `"${c.title}" 지금 상황이 새로 올라왔어요`, sub: '어디까지 됐는지 확인해 보세요',
      to: `/contracts/${c.id}?tab=log`, cta: '보기',
    })
  })

  return (
    <section className="sheet ct-turn" aria-label="내 차례">
      <div className="ct-turn-head">
        <h2>내 차례 {todo.length > 0 && <span className="pill warn num">{todo.length}</span>}</h2>
      </div>
      {todo.length === 0 ? (
        <p className="muted small ct-turn-empty"><Icon name="check" size={14} /> 지금은 할 일이 없어요. 새 소식이 오면 여기서 알려 드릴게요.</p>
      ) : (
        <ul>
          {(all ? todo : todo.slice(0, FIRST)).map((t) => (
            <li key={t.key} className={t.tone ? `is-${t.tone}` : undefined}>
              <span className="ct-turn-ico" aria-hidden="true"><Icon name={t.icon} size={18} /></span>
              <span className="ct-turn-text"><b>{t.text}</b><span className="muted small">{t.sub}</span></span>
              <Link className={`btn btn-sm ${t.tone === 'warn' ? 'btn-primary' : 'btn-surface'}`} to={t.to}>{t.cta}</Link>
            </li>
          ))}
        </ul>
      )}
      {todo.length > FIRST && (
        <button type="button" className="ct-turn-more" aria-expanded={all} onClick={() => setAll((v) => !v)}>
          {all ? '접기' : `${todo.length - FIRST}개 더 보기`}<Icon name="chevronDown" size={15} />
        </button>
      )}
    </section>
  )
}
