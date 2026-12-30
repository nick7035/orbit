import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { get, post } from '../../../api.js'
import Modal from '../../../components/Modal.jsx'
import { APPLICATION_STATUS, REQUEST_STATUS_VIEW, requestStatusKey } from '../common/codes.js'
import MarketShell from '../common/layout.jsx'
import FlowSteps, { requestFlow } from '../common/FlowSteps.jsx'
import useLiveContract from '../common/useLiveContract.js'
import { budgetText, ErrorBanner, Money, StatusBadge } from '../common/parts.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'
import { bestOf, trustOf } from '../contract/clientHelpers.js'

/**
 * 지원 팀 비교 (/market/requests/:requestId/applications) — 의뢰인만.
 * 인증 이력 많은 순으로 보여 주고, 문의 / 모집 마감 / 이 팀으로 결정을 할 수 있어요.
 */
export default function ApplicationsPage() {
  const { requestId } = useParams()
  return <Applications key={requestId} requestId={requestId} />
}

/** 의뢰마다 새로 만들어요 (앞 의뢰의 지원 목록이 잠깐이라도 남지 않게) */
function Applications({ requestId }) {
  const navigate = useNavigate()
  const [request, setRequest] = useState(null)
  const [apps, setApps] = useState(null)
  const [error, setError] = useState('')
  const [deciding, setDeciding] = useState(null) // 결정 확인 창에 띄울 지원
  const [busy, setBusy] = useState(false)
  const [agreed, setAgreed] = useState({}) // 계약 전 확인 사항 (결정 창)

  const load = useCallback(() => {
    get(`/api/market/requests/${requestId}`).then(setRequest).catch((e) => setError(e.message))
    get(`/api/market/requests/${requestId}/applications`).then(setApps).catch((e) => setError(e.message))
  }, [requestId])
  useEffect(load, [load])
  const contract = useLiveContract(request?.contractId)

  const acting = useRef(false) // 문의·마감 같은 버튼을 연달아 눌러도 한 번만
  const act = async (fn) => {
    if (acting.current) return
    acting.current = true
    setError('')
    try {
      await fn()
      load()
    } catch (e) {
      setError(e.message)
    } finally {
      acting.current = false
    }
  }

  const ask = (profileId) =>
    act(async () => {
      const t = await post('/api/market/threads', { profileId, requestId: Number(requestId) })
      navigate(`/messages?thread=${t.id}`)
    })

  const decide = async () => {
    setBusy(true)
    setError('')
    try {
      const started = await post(`/api/market/applications/${deciding.id}/accept`)
      navigate(`/market/pay/${encodeURIComponent(started.orderId)}`) // C 의 결제하기 화면
    } catch (e) {
      setError(e.message)
      setDeciding(null)
    } finally {
      setBusy(false)
    }
  }

  const s = request?.summary
  const best = bestOf((apps ?? []).filter((a) => ['PENDING', 'ON_HOLD'].includes(a.status)))
  const decided = s?.status === 'AWARDED'
  return (
    <MarketShell
      title="받은 견적 비교"
      description={s && (
        <>
          <StatusBadge map={REQUEST_STATUS_VIEW} value={requestStatusKey(s.status, contract?.status ?? s.contractStatus)} />{' '}
          <Link to={`/market/requests/${s.id}`} state={{ mine: true }}>{s.title}</Link> · 예산 {budgetText(s.budgetType, s.budgetMin, s.budgetMax)} · Orbit 작업 기록이 많은 순
        </>
      )}
      actions={(
        <>
          {s?.status === 'OPEN' && (
            <button type="button" className="btn btn-secondary" onClick={async () => { if (await askConfirm({ title: '견적 그만 받기', description: '견적을 그만 받을까요?\n이미 받은 견적은 그 뒤에도 고를 수 있어요.', confirmText: '그만 받기' })) act(() => post(`/api/market/requests/${s.id}/close`)) }}>견적 마감</button>
          )}
          {s?.status === 'CLOSED' && <button type="button" className="btn btn-secondary" onClick={() => act(() => post(`/api/market/requests/${s.id}/reopen`))}>다시 견적 받기</button>}
          {request?.contractId && <Link className="btn btn-dark" to={`/contracts/${request.contractId}`} state={{ fromRequest: s?.id }}>외주 진행 보기</Link>}
        </>
      )}
    >
      <ErrorBanner error={error} />
      {s && <FlowSteps {...requestFlow({ ...s, applicationCount: apps?.length ?? s.applicationCount }, request?.contractId, null, contract)} />}

      {apps?.length === 0 && <div className="mk-empty">아직 도착한 견적이 없어요.</div>}

      {apps?.length > 0 && (
        <div className="sheet mk-table-wrap">
          <table className="mk-table mk-compare">
            <colgroup>
              <col style={{ width: '15%' }} /><col style={{ width: '20%' }} /><col style={{ width: '15%' }} />
              <col style={{ width: '17%' }} /><col style={{ width: '21%' }} /><col style={{ width: '12%' }} />
            </colgroup>
            <thead>
              <tr>
                <th>전문가</th>
                <th>지금까지 해 온 일</th>
                <th>금액·기간</th>
                <th>단계</th>
                <th>메시지</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {apps.map((a) => (
                <tr key={a.id} ref={menuScope(() => {
                  const open = !decided && ['PENDING', 'ON_HOLD'].includes(a.status)
                  return {
                    title: '받은 견적',
                    items: [
                      open && { key: 'ap-pick', label: '이 전문가에게 맡기기', icon: 'check', onSelect: () => { setAgreed({}); setDeciding(a) } },
                      open && { key: 'ap-hold', label: a.status === 'ON_HOLD' ? '보류 풀기' : '보류', icon: 'pause', onSelect: () => act(() => post(`/api/market/applications/${a.id}/hold`, { hold: a.status !== 'ON_HOLD' })) },
                      { key: 'ap-ask', label: '문의하기', icon: 'chat', onSelect: () => ask(a.profile.id) },
                      { key: 'ap-profile', label: '프로필 보기', icon: 'user', onSelect: () => navigate(`/market/teams/${a.profile.id}`) },
                    ],
                  }
                })}>
                  <td>
                    {/* 개인·크루 구분 → 그 밑에 이름. 아직 고르지 않은(대기) 지원은 상태 글자를 따로 달지 않아요 */}
                    <span className={`pill ${a.profile.ownerType === 'TEAM' ? 'accent' : ''}`}>{a.profile.ownerType === 'TEAM' ? '팀' : '개인'}</span>
                    <div className="mk-compare-name">{a.profile.name}</div>
                    {!['PENDING', 'ON_HOLD'].includes(a.status) && (
                      <div style={{ marginTop: 4 }}><StatusBadge map={APPLICATION_STATUS} value={a.status} /></div>
                    )}
                  </td>
                  <td className="small"><TrustCell stats={a.stats} /></td>
                  <td className="small">
                    <Money value={a.price} /><br />{a.days}일 · 무료 수정 {a.revisions}회
                    {best[a.id] && <div className="ap-best">{best[a.id].map((b) => <span key={b} className="pill accent">{b}</span>)}</div>}
                  </td>
                  <td className="small">
                    {a.milestones.map((m, i) => (
                      <div key={i}>{m.title} {m.ratioPct}%{m.days != null && ` · ${m.days}일`}</div>
                    ))}
                  </td>
                  <td className="small"><p className="mk-pre">{a.message || <span className="muted">—</span>}</p></td>
                  <td>
                    <div className="mk-steps">
                      {!decided && ['PENDING', 'ON_HOLD'].includes(a.status) && (
                        <button type="button" className="btn btn-primary btn-sm" onClick={() => { setAgreed({}); setDeciding(a) }}>이 전문가에게 맡기기</button>
                      )}
                      <button type="button" className="btn btn-secondary btn-sm" onClick={() => ask(a.profile.id)}>문의하기</button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {deciding && (
        <Modal title="이 전문가에게 맡길까요?" onClose={() => !busy && setDeciding(null)}
          footer={(
            <>
              <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setDeciding(null)}>취소</button>
              <button type="button" className="btn btn-primary" disabled={busy || PRE_CONTRACT.some((x) => !agreed[x.key])} onClick={decide}>{busy ? '결정하는 중…' : '결정하고 결제하기'}</button>
            </>
          )}>
          <p><strong>{deciding.profile.ownerType === 'TEAM' ? '팀' : '개인'} · {deciding.profile.name}</strong> 에게 맡겨요.</p>
          <p className="muted small">
            <Money value={deciding.price} /> · {deciding.days}일 · 무료 수정 {deciding.revisions}회<br />
            맡기면 다른 견적은 모두 선택 안 됨으로 바뀌고, 의뢰는 공개 목록에서 사라져요. 결제하면 Orbit 이 돈을 보관하고 외주가 시작돼요. 단계를 확정할 때마다 전문가에게 지급돼요.
          </p>
          <div className="ap-pre">
            <b>맡기기 전에 정해 둘 것</b>
            <p className="muted small">나중에 다툼이 생기기 쉬운 것들이에요. 정하지 않았다면 결정하기 전에 "문의하기" 로 물어보세요. 모두 체크해야 결정할 수 있어요.</p>
            <ul>
              {PRE_CONTRACT.map((x) => (
                <li key={x.key}>
                  <label>
                    <input type="checkbox" checked={!!agreed[x.key]} onChange={() => setAgreed((g) => ({ ...g, [x.key]: !g[x.key] }))} />
                    <span><b>{x.title}</b> · {x.key === 'revisions' ? `무료 수정 ${deciding.revisions}회. 넘으면 추가 비용을 어떻게 할지 정했어요` : x.text}</span>
                  </label>
                </li>
              ))}
            </ul>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => { const id = deciding.profile.id; setDeciding(null); ask(id) }}>문의로 물어보기</button>
          </div>
        </Modal>
      )}
    </MarketShell>
  )
}

/** 계약 전에 의뢰인이 정해 둘 것 (결정 창의 확인 사항) */
const PRE_CONTRACT = [
  { key: 'source', title: '소스 코드·원본', text: '끝나면 소스 코드(GitHub 저장소)나 디자인 원본을 어떻게 받을지 정했어요' },
  { key: 'revisions', title: '수정 횟수', text: '' },
  { key: 'warranty', title: '하자보수', text: '끝난 뒤 버그가 나오면 언제까지 무료로 고쳐 줄지 정했어요' },
  { key: 'rights', title: '작업물 권리', text: '작업물의 저작권·사용 권리가 나에게 넘어오는지 확인했어요' },
  { key: 'schedule', title: '진행 상황', text: '언제(매주 무슨 요일) 진행 상황을 공유받을지 이야기했어요' },
]

/** 지원한 곳의 신뢰 지표: 납기 준수율 게이지 · 별점 · Orbit 작업 · 한눈에 보는 꼬리표 */
function TrustCell({ stats }) {
  const t = trustOf(stats)
  return (
    <div className="ap-trust">
      <div className="ap-trust-row">
        <span>납기 준수</span>
        {t.onTimePct == null ? <span className="muted">기록 없음</span> : (
          <>
            <span className="ap-trust-bar" aria-hidden="true"><i style={{ width: `${t.onTimePct}%` }} className={t.onTimePct < 70 ? 'is-low' : ''} /></span>
            <b className="num">{t.onTimePct}%</b>
          </>
        )}
      </div>
      <div className="muted">
        {t.rating != null ? `★ ${t.rating.toFixed(1)} · 리뷰 ${stats.reviewCount}` : '리뷰 아직 없음'} · Orbit 작업 {stats.verifiedProjects}건
      </div>
      {t.tags.length > 0 && (
        <div className="ap-best">{t.tags.map((x) => <span key={x.text} className={`pill ${x.tone}`}>{x.text}</span>)}</div>
      )}
    </div>
  )
}
