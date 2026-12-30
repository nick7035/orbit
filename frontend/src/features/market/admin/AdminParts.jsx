import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'
import Modal from '../../../components/Modal.jsx'
import { useLoginUser } from '../../../auth.js'
import { keep, recall } from '../common/kept.js'
import MarketShell, { SearchBar, SideList } from '../common/layout.jsx'
import Pagination, { pageOf } from '../common/Pagination.jsx'
import { ErrorBanner } from '../common/parts.jsx'
import { doAdminAction, fetchAdminList } from './adminApi.js'
import useMarketAdmin from './useMarketAdmin.js'
import '../report/report.css'
import './admin.css'

/**
 * 관리자 목록 화면 하나: 검색 → 거르기 → 표 → 쪽 번호. 고른 조건은 주소에 남아요 (?q= ?status= ?page=).
 *   name       서버 목록 이름 ('services')
 *   filterKey  거르기를 보낼 이름 ('status' · 'role' · 'filter')
 *   columns    [{ label, cell: (row, act) => …, end?: 오른쪽 맞춤, wide?: 넓은 칸 }]
 *   act({ url, title, text, button, danger }) 를 부르면 이유를 묻는 창이 뜨고, 끝나면 목록을 새로 받아요
 *   처리 방법이 여럿이면 url 대신 choices([{ value, label, hint }])와 send(이유, 고른 값)를 줘요
 *   detail(이유 칸 위에 보일 내용) · max(글자 수) · rows · readOnly(보기만) 도 줄 수 있어요
 *   tabs       여러 목록을 한 메뉴로 묶을 때의 칸 [{ to, label }]
 */
export function AdminList({ title, description, name, search, filters, filterKey = 'status', columns, empty, tabs }) {
  const [params, setParams] = useSearchParams()
  const [data, setData] = useState(() => recall(`admin-${name}`))
  const [error, setError] = useState('')
  const [asking, setAsking] = useState(null)
  const seq = useRef(0)
  const userId = useLoginUser()?.id
  const q = params.get('q') ?? ''
  const raw = params.get('status') ?? ''
  const filter = filters?.some((f) => f.value === raw) ? raw : ''
  const page = pageOf(params)

  const plain = useRef(true)
  plain.current = !q && !filter && page === 1

  const load = useCallback(() => {
    const mine = ++seq.current
    setError('')
    fetchAdminList(name, { q, [filterKey]: filter, page })
      .then((r) => {
        if (mine !== seq.current) return
        setData(r)
        if (!q && !filter && page === 1) keep(`admin-${name}`, r) // 조건 없는 첫 쪽만 기억해요
      })
      .catch((e) => { if (mine === seq.current) { setData(null); setError(e.message) } })
  }, [name, q, filterKey, filter, page])
  // 계정이나 화면이 바뀌면 앞의 목록을 지우고 새로 받아요
  useEffect(() => setData(plain.current ? recall(`admin-${name}`) : null), [name, userId])
  useEffect(load, [load, userId])

  const go = (next) => {
    const merged = { q, status: filter, ...next }
    setParams(Object.fromEntries(Object.entries(merged).filter(([, v]) => v)))
  }

  return (
    <MarketShell title={title} description={description}>
      <ReadOnlyNote />
      {tabs && <AdminTabs tabs={tabs} />}
      {search && <SearchBar value={q} placeholder={search} cta={false} recent={false} onSearch={(v) => go({ q: v })} />}
      {filters && (
        <div className="mk-filterbox ad-filters">
          <SideList title="상태" items={filters} value={filter} onChange={(v) => go({ status: v })} />
        </div>
      )}
      <ErrorBanner error={error} />
      {!data && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {data && (
        <>
          <p className="muted small ad-total">모두 <strong className="num">{data.total.toLocaleString()}</strong>건</p>
          {data.items.length === 0 ? <div className="mk-empty">{q || filter ? '조건에 맞는 것이 없어요.' : empty}</div>
            : <AdminTable rows={data.items} columns={columns} act={setAsking} label={title} />}
          <Pagination page={data.page} total={data.total} size={data.size} onChange={(p) => go({ page: p > 1 ? String(p) : '' })} />
        </>
      )}
      {asking && <ReasonModal ask={asking} onClose={() => setAsking(null)} onDone={() => {
        setAsking(null)
        load()
        window.dispatchEvent(new Event('market:counts')) // 메뉴의 문의·신고 숫자도 다시 세요
      }} />}
    </MarketShell>
  )
}

function AdminTabs({ tabs }) {
  const { pathname } = useLocation()
  return (
    <nav className="ad-tabs" aria-label="목록 고르기">
      {tabs.map((t) => <Link key={t.to} to={t.to} aria-current={t.to === pathname ? 'page' : undefined}>{t.label}</Link>)}
    </nav>
  )
}

export function AdminTable({ rows, columns, act, label }) {
  return (
    <div className="sheet ad-table-wrap" tabIndex={0} role="region" aria-label={label}>
      <table className="ad-table">
        <thead>
          <tr>{columns.map((c) => <th key={c.label} scope="col" className={cls(c)}>{c.label}</th>)}</tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>{columns.map((c) => <td key={c.label} className={cls(c)}>{c.cell(row, act)}</td>)}</tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
const cls = (c) => [c.end && 'is-end', c.wide && 'is-wide'].filter(Boolean).join(' ') || undefined

/** 두 줄 칸: 위는 이름, 아래는 옅은 설명 */
export function Two({ top, sub }) {
  return <div className="ad-two"><strong>{top}</strong>{sub && <span className="muted small">{sub}</span>}</div>
}

/** 처리 버튼. 처리 기록을 남길 수 없는 DB 에서는 누를 수 없어요 */
export function ActButton({ children, danger, ...props }) {
  const { canAct } = useMarketAdmin()
  return <button type="button" className={`btn btn-sm ${danger ? 'btn-danger' : 'btn-secondary'}`} disabled={!canAct} {...props}>{children}</button>
}

export function ReadOnlyNote() {
  const { admin, canAct } = useMarketAdmin()
  if (!admin || canAct) return null
  return <p className="ad-note" role="status">지금은 보기만 할 수 있어요. 처리 기록을 남길 표(V104)가 DB 에 만들어지면 멈추기·숨기기·해결하기 버튼이 켜져요.</p>
}

/** 처리하기 전에 이유를 받아요. 이유는 처리 기록에 남고 당사자에게도 가요 */
function ReasonModal({ ask, onClose, onDone }) {
  const [reason, setReason] = useState('')
  const [choice, setChoice] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const submit = async () => {
    setBusy(true)
    setError('')
    try {
      await (ask.send ? ask.send(reason.trim(), choice) : doAdminAction(ask.url, reason.trim()))
      onDone()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }
  return (
    <Modal title={ask.title} width={480} onClose={() => !busy && onClose()}
      footer={ask.readOnly ? <button type="button" className="btn btn-primary" onClick={onClose}>닫기</button> : (
        <>
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={onClose}>취소</button>
          <button type="button" className={`btn ${ask.danger ? 'btn-danger-solid' : 'btn-primary'}`} disabled={busy || !reason.trim() || (ask.choices && !choice)} onClick={submit}>
            {busy ? '처리하는 중…' : ask.button}
          </button>
        </>
      )}>
      {ask.text && <p className="muted small ad-ask">{ask.text}</p>}
      {ask.detail}
      {ask.choices && (
        <fieldset className="rp-reasons">
          <legend>처리 방법</legend>
          {ask.choices.map((c) => (
            <label key={c.value} className={`rp-reason${choice === c.value ? ' is-on' : ''}`}>
              <input type="radio" name="admin-choice" checked={choice === c.value} onChange={() => setChoice(c.value)} />
              <span><b>{c.label}</b><small>{c.hint}</small></span>
            </label>
          ))}
        </fieldset>
      )}
      {!ask.readOnly && <label className="field"><span>{ask.field ?? '이유'}</span>
        <textarea value={reason} maxLength={ask.max ?? 500} rows={ask.rows ?? 4} onChange={(e) => setReason(e.target.value)} placeholder={ask.placeholder ?? '왜 처리하는지 적어 주세요'} />
      </label>}
      <ErrorBanner error={error} />
    </Modal>
  )
}
