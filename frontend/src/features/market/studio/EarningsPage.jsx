import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { formatFull } from '../../../format.js'
import { fetchEarnings, saveWithdrawAccount, withdraw, won } from '../contract/contractApi.js'
import { useKept } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import './earnings.css'
import EarningsChart from './EarningsChart.jsx'
import MoneyInput from '../common/MoneyInput.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'

const BANKS = ['국민은행', '신한은행', '우리은행', '하나은행', '농협은행', '기업은행', '카카오뱅크', '토스뱅크', '케이뱅크', '새마을금고', '우체국', 'SC제일은행']

/** 불러오는 동안에도 같은 머리를 보여요 (설명이 늦게 붙으면 아래가 밀려요) */
const HEAD = { title: '번 돈', description: '의뢰인이 단계를 확정하면 수수료를 뺀 내 몫이 쌓여요. 원할 때 내 계좌로 출금하세요.' }

/**
 * 번 돈 (/studio/earnings). 안전결제 외주에서 단계를 승인받으면 수수료를 뺀 내 몫이 쌓이고,
 * 출금 계좌를 등록해 쌓인 돈을 출금 신청해요. (지금은 연습용 — 신청하면 바로 지급 완료로 기록돼요)
 */
export default function EarningsPage() {
  const [data, setData] = useKept('earnings')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const withdrawing = useRef(false) // 확인창이 떠 있거나 신청 중이면 또 누르지 못하게
  const [editing, setEditing] = useState(false)
  const [form, setForm] = useState({ bank: BANKS[0], accountNo: '', holder: '' })
  const [amount, setAmount] = useState('')

  useEffect(() => {
    fetchEarnings().then(setData).catch((e) => setError(e.message))
  }, [setData])

  const run = async (fn, done) => {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const next = await fn()
      setData(next)
      setNotice(done)
      return true
    } catch (e) {
      setError(e.message)
      return false
    } finally {
      setBusy(false)
    }
  }

  if (!data) {
    return (
      <MarketShell {...HEAD}>
        <ErrorBanner error={error} />
        {!error && <p className="muted mk-wait">불러오는 중…</p>}
      </MarketShell>
    )
  }

  const available = data.availableAmount
  const want = amount === '' ? available : Number(amount)
  const amountOk = Number.isInteger(want) && want >= data.minAmount && want <= available
  const showForm = editing || !data.account

  const saveAccount = async (e) => {
    e.preventDefault()
    const ok = await run(() => saveWithdrawAccount(form), '출금 계좌를 저장했어요.')
    if (ok) {
      setEditing(false)
      setForm({ bank: BANKS[0], accountNo: '', holder: '' })
    }
  }
  const submit = async () => {
    if (withdrawing.current) return
    withdrawing.current = true
    try {
      if (!(await askConfirm({ title: '출금 신청', description: `${won(want)}을 ${data.account.bank} ${data.account.accountNo} 계좌로 출금할까요?`, confirmText: '출금 신청' }))) return
      const ok = await run(() => withdraw(amount === '' ? null : want), `${won(want)} 출금을 신청했어요.`)
      if (ok) setAmount('')
    } finally {
      withdrawing.current = false
    }
  }

  return (
    <MarketShell {...HEAD}>
      <ErrorBanner error={error} />
      {notice && <p className="ok-banner" role="status">{notice}</p>}

      <section className="sheet er-summary">
        <div>
          <span className="muted small">출금 가능액</span>
          <strong className="er-big num">{won(available)}</strong>
        </div>
        <dl className="er-stats">
          <div><dt>지금까지 받은 돈</dt><dd className="num">{won(data.totalEarned)}</dd></div>
          <div><dt>출금한 돈</dt><dd className="num">{won(data.totalWithdrawn)}</dd></div>
        </dl>
        <p className="muted small">
          받은 돈은 확정된 단계 금액에서 수수료를 뺀 금액이에요. 팀 외주는 팀장이 받아요.
          직접 송금으로 받은 예전 외주는 Orbit 을 거치지 않아서 여기에 안 들어와요.
        </p>
      </section>

      {data.monthly && <EarningsChart months={data.monthly} />}

      <section className="sheet er-account">
        <h2>출금 계좌</h2>
        {showForm ? (
          <form className="er-form" onSubmit={saveAccount}>
            <label className="field"><span>은행</span>
              <select value={form.bank} onChange={(e) => setForm({ ...form, bank: e.target.value })}>
                {BANKS.map((b) => <option key={b} value={b}>{b}</option>)}
              </select>
            </label>
            <label className="field"><span>계좌번호 (숫자만)</span>
              <input inputMode="numeric" autoComplete="off" value={form.accountNo} placeholder="계좌번호 (숫자만)"
                onChange={(e) => setForm({ ...form, accountNo: e.target.value })} />
            </label>
            <label className="field"><span>예금주</span>
              <input value={form.holder} maxLength={50} onChange={(e) => setForm({ ...form, holder: e.target.value })} />
            </label>
            <div className="row">
              {data.account && <button type="button" className="btn btn-ghost" onClick={() => setEditing(false)}>닫기</button>}
              <button type="submit" className="btn btn-primary" disabled={busy || !form.accountNo.trim() || !form.holder.trim()}>계좌 저장</button>
            </div>
          </form>
        ) : (
          <div className="er-account-row">
            <p>
              <strong>{data.account.bank}</strong> <span className="num">{data.account.accountNo}</span> · 예금주 {data.account.holder}
            </p>
            <button type="button" className="btn btn-surface" onClick={() => setEditing(true)}>계좌 바꾸기</button>
          </div>
        )}
      </section>

      <section className="sheet er-withdraw">
        <h2>출금 신청</h2>
        {!data.account ? (
          <p className="muted small">출금 계좌를 먼저 등록해 주세요.</p>
        ) : available < data.minAmount ? (
          <p className="muted small">
            {won(data.minAmount)} 부터 출금할 수 있어요. 지금 출금 가능액은 {won(available)}이에요.
            {data.totalEarned === 0 && <> <Link to="/contracts?tab=WORKER">진행 중인 일들</Link>에서 단계 작업물을 보내면 여기에 쌓여요.</>}
          </p>
        ) : (
          <>
            <label className="field"><span>출금할 금액 (원) — 비우면 전부 {won(available)}</span>
              <MoneyInput max={available} value={amount} placeholder={available.toLocaleString('ko-KR')}
                onChange={(e) => setAmount(e.target.value)} />
            </label>
            <div className="row">
              <button type="button" className="btn btn-primary" onClick={submit} disabled={busy || !amountOk}>
                {won(amountOk ? want : 0)} 출금하기
              </button>
            </div>
            <p className="muted small">최소 {won(data.minAmount)} · 지금은 연습용이라 실제 돈은 이체되지 않아요.</p>
          </>
        )}
      </section>

      <section className="sheet er-history">
        <h2>출금 내역</h2>
        {data.withdrawals.length === 0 ? (
          <p className="muted small">아직 출금한 내역이 없어요.</p>
        ) : (
          <ul className="er-list">
            {data.withdrawals.map((w) => (
              <li key={w.id}>
                <div>
                  <strong className="num">{won(w.amount)}</strong>
                  <span className="muted small"> · {w.bank} {w.accountNo}</span>
                </div>
                <div className="muted small">
                  {w.status === 'PAID' ? '지급 완료' : w.status === 'REJECTED' ? '반려' : '처리 중'} · {formatFull(w.paidAt || w.requestedAt)}
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>
    </MarketShell>
  )
}
