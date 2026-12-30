import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, upload } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { TripError } from './TripPage.jsx'
import { useTripData } from './useTripData.js'
import MoneyInput from './MoneyInput.jsx'
import { EXPENSE_CATEGORIES, formatDateLabel, formatShort, formatWon, labelOf, todayKey, tripDays } from './tripCodes.js'
import { menuScope, usePageMenu } from '../../components/AppContextMenu.jsx'
import { josa } from '../../josa.js'

/**
 * 여행 경비: 예산(여행 정보에서), 지출 등록·수정·삭제, 남은 예산,
 * 예산 대비 막대 · 항목별 비율 · 날짜별 지출 그래프.
 * 위의 [실제 지출 | 예상 경비] 로 바꿔 봐요. 예상 경비는 떠나기 전에 항목별로 얼마 쓸지 적어 두고 예산과 비교해요.
 */
const MODE_KEY = 'orbit.trip.expenseMode'

function savedMode() {
  try {
    return localStorage.getItem(MODE_KEY) === 'plan' ? 'plan' : 'spent'
  } catch {
    return 'spent'
  }
}

export default function ExpensesPage({ teamId, info, members }) {
  const [mode, setModeState] = useState(savedMode)
  const setMode = (m) => {
    setModeState(m)
    try {
      localStorage.setItem(MODE_KEY, m)
    } catch {
      // 기억하지 못해도 이번에는 바뀌어요
    }
  }
  const toggle = (
    <div className="seg trip-money-mode" role="tablist" aria-label="경비 보기">
      <button type="button" role="tab" className={`seg-btn${mode === 'spent' ? ' is-on' : ''}`} aria-selected={mode === 'spent'}
        onClick={() => setMode('spent')}>
        <Icon name="chart" size={14} /> 실제 지출
      </button>
      <button type="button" role="tab" className={`seg-btn${mode === 'plan' ? ' is-on' : ''}`} aria-selected={mode === 'plan'}
        onClick={() => setMode('plan')}>
        <Icon name="calendar" size={14} /> 예상 경비
      </button>
    </div>
  )
  return mode === 'plan'
    ? <EstimatesView teamId={teamId} toggle={toggle} />
    : <SpentView teamId={teamId} info={info} members={members} toggle={toggle} />
}

function SpentView({ teamId, info, members, toggle }) {
  const navigate = useNavigate()
  const { data, error, load, accept, save } = useTripData(`/api/teams/${teamId}/trip/expenses`)
  const [actionError, setActionError] = useState('')
  const [editing, setEditing] = useState(null)
  const [filter, setFilter] = useState('ALL')
  const dialog = useAsk()

  const remove = async (item) => {
    const ok = await dialog.confirm({ title: '지출을 지울까요?', description: `${item.title} · ${formatWon(item.amount)}`, danger: true, confirmText: '지우기' })
    if (!ok) return
    setActionError('')
    save(api(`/api/teams/${teamId}/trip/expenses/${item.id}`, { method: 'DELETE' })).catch((e) => setActionError(e.message))
  }

  usePageMenu(() => (data ? {
    title: '여행 경비',
    items: [
      { key: 'ex-add', label: '지출 추가', icon: 'plus', onSelect: () => setEditing({}) },
      filter !== 'ALL' && { key: 'ex-all', label: '모든 항목 보기', icon: 'filter', onSelect: () => setFilter('ALL') },
      info.canEdit && { key: 'ex-budget', label: '예산 설정', icon: 'settings', onSelect: () => navigate(`/teams/${teamId}/settings?tab=trip`) },
    ],
  } : null))

  if (error) return <TripError message={error} onRetry={load} />
  if (!data) return <p className="muted">경비를 불러오는 중…</p>

  const { summary } = data
  const items = filter === 'ALL' ? data.items : data.items.filter((i) => i.category === filter)
  const payers = filter === 'ALL' ? summary.byPayer : payersOf(items)

  return (
    <>
      <header className="trip-head">
        <div>
          <h1 className="title">여행 경비</h1>
          <p className="muted small">함께 쓴 돈을 기록하고 예산을 확인해요</p>
        </div>
        <div className="trip-head-actions">
          {toggle}
          <button type="button" className="btn btn-primary" onClick={() => setEditing({})}>
            <Icon name="plus" size={15} /> 지출 추가
          </button>
        </div>
      </header>

      {actionError && <p className="error-banner" role="alert">{actionError}</p>}

      <BudgetSheet summary={summary} canEdit={info.canEdit} teamId={teamId} />

      <div className="trip-grid-2 trip-chart-pair">
        <section className="sheet trip-chart-card">
          <h2>항목별 지출</h2>
          <div className="trip-chart-box"><CategoryBars summary={summary} /></div>
        </section>
        <section className="sheet trip-chart-card">
          <h2>날짜별 지출</h2>
          <div className="trip-chart-box"><DailyBars summary={summary} info={info} /></div>
        </section>
      </div>

      <section className="sheet">
        <div className="trip-sheet-head">
          <h2>지출 내역</h2>
          <select className="small-select" value={filter} onChange={(e) => setFilter(e.target.value)} aria-label="항목 거르기">
            <option value="ALL">모든 항목</option>
            {EXPENSE_CATEGORIES.map((c) => <option key={c.key} value={c.key}>{c.label}</option>)}
          </select>
        </div>
        {items.length === 0 ? (
          <div className="trip-empty">
            <p>{data.items.length ? '이 항목의 지출이 없어요' : '아직 기록한 지출이 없어요'}</p>
          </div>
        ) : (
          <ul className="trip-rows">
            {items.map((item) => (
              <li key={item.id} className="trip-row"
                ref={menuScope(() => ({
                  title: item.title,
                  items: [
                    { key: 'row-edit', label: '지출 수정', icon: 'edit', onSelect: () => setEditing(item) },
                    filter === item.category
                      ? { key: 'row-all', label: '모든 항목 보기', icon: 'filter', onSelect: () => setFilter('ALL') }
                      : { key: 'row-same', label: `${labelOf(EXPENSE_CATEGORIES, item.category)} 항목만 보기`, icon: 'filter', onSelect: () => setFilter(item.category) },
                    { key: 'row-add', label: '지출 추가', icon: 'plus', onSelect: () => setEditing({}) },
                    { divider: true },
                    { key: 'row-del', label: '지출 지우기', icon: 'trash', danger: true, onSelect: () => remove(item) },
                  ],
                }))}>
                <span className="trip-row-date num">{formatShort(item.spentOn)}</span>
                <span className="pill">{labelOf(EXPENSE_CATEGORIES, item.category)}</span>
                <span className="trip-row-main">
                  <strong>{item.title}</strong>
                  <small className="muted"><span className="trip-row-cat">{labelOf(EXPENSE_CATEGORIES, item.category)} · </span>{item.paidByName ? `${item.paidByName} 냄` : '낸 사람 미정'}{item.memo ? ` · ${item.memo}` : ''}</small>
                </span>
                <strong className="trip-row-amount num">{formatWon(item.amount)}</strong>
                <span className="trip-row-actions">
                  <button type="button" className="icon-btn" aria-label="수정" onClick={() => setEditing(item)}><Icon name="edit" size={15} /></button>
                  <button type="button" className="icon-btn" aria-label="삭제" onClick={() => remove(item)}><Icon name="trash" size={15} /></button>
                </span>
              </li>
            ))}
          </ul>
        )}
        {payers.length > 0 && (
          <div className="trip-payers">
            <span className="tp-label muted small">낸 사람별{filter !== 'ALL' && ` (${labelOf(EXPENSE_CATEGORIES, filter)}만)`}</span>
            {payers.map((p) => (
              <span key={p.key} className="trip-payer"><b>{p.label}</b> <span className="num">{formatWon(p.amount)}</span></span>
            ))}
          </div>
        )}
      </section>

      {editing && (
        <ExpenseDialog teamId={teamId} item={editing} info={info} members={members} spentItems={data?.items}
          onClose={() => setEditing(null)}
          onSaved={(next) => {
            setEditing(null)
            accept(next)
          }}
          onAdded={accept} onStale={load} />
      )}
      {dialog.node}
    </>
  )
}

/** 한 항목만 볼 때의 낸 사람별 합계 (많이 낸 순) */
function payersOf(items) {
  const sums = new Map()
  items.forEach((i) => {
    const key = i.paidBy ?? 'none'
    const row = sums.get(key) ?? { key, label: i.paidByName || '정하지 않음', amount: 0 }
    row.amount += i.amount
    sums.set(key, row)
  })
  return [...sums.values()].sort((a, b) => b.amount - a.amount)
}

/** 예산 대비 지출 (한 줄 막대 + 숫자) */
export function BudgetSheet({ summary, canEdit, teamId, compact }) {
  const { budget, total, remaining } = summary
  const ratio = budget > 0 ? total / budget : null
  const over = budget > 0 && remaining < 0 // 예산을 안 정했으면(0) 쓴 돈이 있어도 초과가 아니에요
  return (
    <section className={`sheet trip-budget${compact ? ' is-compact' : ''}`}>
      <div className="trip-budget-nums">
        <div>
          <span className="muted small">쓴 돈</span>
          <strong className="trip-big num">{formatWon(total)}</strong>
        </div>
        <div>
          <span className="muted small">예산</span>
          <strong className="num">{budget > 0 ? formatWon(budget) : '정하지 않음'}</strong>
        </div>
        <div>
          <span className="muted small">{over ? '예산 초과' : '남은 예산'}</span>
          <strong className={`num${over ? ' bad' : ''}`}>{budget > 0 ? formatWon(Math.abs(remaining)) : '—'}</strong>
        </div>
      </div>
      {ratio != null ? (
        <div className="trip-meter" role="meter" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(ratio * 100)}
          aria-label="예산 대비 지출" title={`예산의 ${Math.round(ratio * 100)}%`}>
          <span className={over ? 'is-over' : ''} style={{ width: `${Math.min(100, ratio * 100)}%` }} />
        </div>
      ) : (
        !compact && (
          <p className="muted small">
            예산을 정하면 남은 돈을 보여 줘요.{' '}
            {canEdit && <Link to={`/teams/${teamId}/settings?tab=trip`}>예산 설정</Link>}
          </p>
        )
      )}
      {ratio != null && <p className="muted small num">예산의 {Math.round(ratio * 100)}% 썼어요</p>}
    </section>
  )
}

/** 항목별 지출: 가로 막대 (한 색), 비율·금액은 글자로 */
function CategoryBars({ summary }) {
  if (summary.total === 0) return <p className="muted small">지출을 기록하면 항목별 비율을 보여 줘요</p>
  const max = Math.max(...summary.byCategory.map((c) => c.amount))
  return (
    <ul className="trip-hbars">
      {summary.byCategory.map((c) => {
        const pct = Math.round((c.amount / summary.total) * 100)
        return (
          <li key={c.key} title={`${c.label} ${formatWon(c.amount)} (${pct}%)`}>
            <span className="trip-hbar-label">{c.label}</span>
            <span className="trip-hbar-track"><span style={{ width: max ? `${(c.amount / max) * 100}%` : 0 }} /></span>
            <span className="trip-hbar-value num">{c.amount ? `${pct}%` : '—'}</span>
          </li>
        )
      })}
    </ul>
  )
}

/** 막대 위 금액: 넓으면 "45,000", 좁으면 "4.5만" */
export function shortWon(n) {
  if (n >= 10000) {
    const man = n / 10000
    return `${man >= 100 ? Math.round(man).toLocaleString('ko-KR') : String(Math.round(man * 10) / 10)}만`
  }
  if (n >= 1000) return `${Math.round(n / 100) / 10}천`
  return String(n)
}

/** 날짜별 지출: 세로 막대 (여행 날짜 전부 + 기간 밖 지출 날짜). 막대 위에 금액 (0원인 날은 생략) */
function DailyBars({ summary, info }) {
  const ref = useRef(null)
  const [narrow, setNarrow] = useState(false)
  const days = [...new Set([...tripDays(info), ...summary.byDay.map((d) => d.key)])].sort()
  const empty = !days.length || summary.total === 0

  // 막대 한 칸이 좁으면(64px 미만) 짧은 금액으로 바꿔요
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return undefined
    const check = () => {
      const bar = el.querySelector('.trip-vbar')
      setNarrow(bar ? bar.getBoundingClientRect().width < 64 : false)
    }
    check()
    const ro = new ResizeObserver(check)
    ro.observe(el)
    return () => ro.disconnect()
  }, [days.length, empty])

  if (empty) return <p className="muted small">지출을 기록하면 날짜별로 보여 줘요</p>
  const byKey = Object.fromEntries(summary.byDay.map((d) => [d.key, d.amount]))
  const max = Math.max(...days.map((d) => byKey[d] ?? 0))
  return (
    <div className="trip-vbars" role="list" ref={ref}>
      {days.map((d) => {
        const amount = byKey[d] ?? 0
        const pct = max ? (amount / max) * 100 : 0
        return (
          <div key={d} className="trip-vbar" role="listitem" title={`${formatDateLabel(d)} ${formatWon(amount)}`}
            aria-label={`${formatDateLabel(d)} ${formatWon(amount)}`}>
            <span className="trip-vbar-plot">
              {amount > 0 && <span className="trip-vbar-fill" style={{ height: `${pct}%` }} />}
              {amount > 0 && (
                <span className="trip-vbar-value num" style={{ bottom: `${pct}%` }} aria-hidden="true">
                  {narrow ? shortWon(amount) : amount.toLocaleString('ko-KR')}
                </span>
              )}
            </span>
            <span className="trip-vbar-label num">{formatShort(d)}</span>
          </div>
        )
      })}
    </div>
  )
}

/** '저장하고 하나 더' 로 넣은 뒤 창 위에 보여 주는 말 */
const addedText = (form) => `"${form.title.trim()}" ${formatWon(Number(form.amount))}을 넣었어요. 이어서 넣어 주세요.`

/**
 * spentItems: 이미 적은 지출. 예상 경비를 고를 때 같은 것이 있는지 알려 줘요
 * onStale: 그 사이 다른 사람이 고치거나 지워서 저장하지 못했을 때 (목록을 새로 불러와요)
 */
export function ExpenseDialog({ teamId, item, info, members, spentItems, onClose, onSaved, onAdded, onStale }) {
  const isNew = !item.id
  const days = tripDays(info)
  const [first, setFirst] = useState({
    spentOn: item.spentOn ?? (days.includes(todayKey()) ? todayKey() : days[0] ?? todayKey()),
    category: item.category ?? 'FOOD',
    title: item.title ?? '',
    amount: item.amount ?? '',
    paidBy: item.paidBy ?? '',
    memo: item.memo ?? '', // 메모 칸은 없어요. 예전 메모가 지워지지 않게 그대로 보내요
  })
  const [form, setForm] = useState(first)
  const dirty = Object.keys(form).some((k) => String(form[k] ?? '') !== String(first[k] ?? ''))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  // 영수증을 읽는 동안 직접 고친 칸은 영수증 값으로 덮지 않아요. receiptFilled 는 영수증이 채운 칸
  const typed = useRef(new Set())
  const receiptFilled = useRef(new Set())
  const change = (patch) => {
    Object.keys(patch).forEach((k) => {
      typed.current.add(k)
      receiptFilled.current.delete(k)
    })
    setForm((f) => ({ ...f, ...patch }))
  }
  const set = (key) => (e) => change({ [key]: e.target.value })
  const lock = useRef(false) // Enter 연타로 두 번 저장되지 않게
  const titleRef = useRef(null)
  // 이 창에서 '저장하고 하나 더'로 넣은 개수. 영수증 읽기도 하나 넣을 때마다 처음부터 (앞 영수증이 다음 칸을 채우지 않게)
  const [added, setAdded] = useState(0)
  const addedRef = useRef(0)
  const [notice, setNotice] = useState('')
  // 낸 사람이 팀을 나갔으면 목록에 없어요. 그 사람으로 따로 한 줄 보여 줘요 (그대로 두면 서버도 받아요)
  const leftPayer = form.paidBy !== '' && String(form.paidBy) === String(item.paidBy ?? '')
    && !members.some((m) => String(m.id) === String(form.paidBy))

  // 예상 경비에서 고른 것으로 항목·내용·금액을 채워요. 실제 금액은 다를 수 있어 금액 칸으로 보내요
  const amountRef = useRef(null)
  const fillFromEstimate = (e) => {
    change({ category: e.category, title: e.title, amount: e.amount ? String(e.amount) : '' })
    amountRef.current?.focus()
  }

  // 영수증 사진을 AI 가 읽은 초안으로 칸을 채워요. 못 읽은 칸은 그대로 두되, 앞 영수증이 채운 내용·금액은 비워요
  // (다른 영수증의 금액으로 저장되지 않게)
  const fillFromReceipt = (d) => {
    const read = { spentOn: d.date, title: d.title, amount: d.amount ? String(d.amount) : null, category: d.category }
    const patch = {}
    Object.entries(read).forEach(([k, v]) => {
      if (typed.current.has(k)) return
      if (v != null) patch[k] = v
      else if (receiptFilled.current.has(k) && (k === 'title' || k === 'amount')) patch[k] = ''
    })
    receiptFilled.current = new Set(Object.keys(patch).filter((k) => patch[k] !== ''))
    setForm((f) => ({ ...f, ...patch }))
  }

  const canSave = !saving && !!form.title.trim() && form.amount !== '' && !!form.spentOn
  const save = (keepOpen) => {
    if (lock.current || !canSave) return
    lock.current = true
    setSaving(true)
    setError('')
    setNotice('')
    api(isNew ? `/api/teams/${teamId}/trip/expenses` : `/api/teams/${teamId}/trip/expenses/${item.id}`, {
      method: isNew ? 'POST' : 'PUT',
      body: JSON.stringify({
        ...form, amount: Number(form.amount), paidBy: form.paidBy ? Number(form.paidBy) : null,
        // 창을 열 때 본 값. 그 사이 다른 사람이 고쳤으면 서버가 덮지 않고 알려 줘요
        ...(isNew ? {} : { before: { spentOn: item.spentOn, category: item.category, title: item.title, amount: item.amount, paidBy: item.paidBy ?? null, memo: item.memo ?? null } }),
      }),
    })
      .then((next) => {
        if (!keepOpen) {
          onSaved(next)
          return
        }
        // 날짜·항목·낸 사람은 그대로 두고 내용과 금액만 비워요
        addedRef.current += 1
        setAdded(addedRef.current)
        setNotice(addedText(form))
        const blank = { ...form, title: '', amount: '', memo: '' }
        typed.current = new Set()
        receiptFilled.current = new Set()
        setFirst(blank)
        setForm(blank)
        onAdded?.(next)
        titleRef.current?.focus()
      })
      .catch((err) => {
        setError(err.message)
        if (err.status === 409 || err.status === 404) onStale?.()
      })
      .finally(() => {
        lock.current = false
        setSaving(false)
      })
  }
  const submit = (e) => {
    e.preventDefault()
    save(false)
  }

  return (
    <Modal title={isNew ? '지출 추가' : '지출 수정'} onClose={onClose} width={500} dirty={dirty}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" onClick={onClose}>{added ? '닫기' : '취소'}</button>
          {isNew && (
            <button type="button" className="btn btn-secondary" disabled={!canSave} onClick={() => save(true)}>저장하고 하나 더</button>
          )}
          <button type="submit" form="trip-expense-form" className="btn btn-primary" disabled={!canSave}>
            {saving ? '저장하는 중…' : '저장'}
          </button>
        </>
      )}>
      <form id="trip-expense-form" className="trip-form" onSubmit={submit}>
        {notice && <p className="good small trip-wide" role="status">{notice}</p>}
        {isNew && <ReceiptReader key={added} teamId={teamId} onStart={() => { typed.current = new Set() }} onRead={(d) => { if (addedRef.current === added) fillFromReceipt(d) }} />}
        {isNew && <EstimatePicker key={`est-${added}`} teamId={teamId} spentItems={spentItems} onPick={fillFromEstimate} />}
        <label className="field trip-wide">
          <span>내용</span>
          <input ref={titleRef} value={form.title} onChange={set('title')} maxLength={100} placeholder="지출 내용" required />
        </label>
        <label className="field">
          <span>금액</span>
          <MoneyInput ref={amountRef} value={String(form.amount)} onChange={(amount) => change({ amount })} required aria-label="금액 (원)" />
        </label>
        <label className="field">
          <span>날짜</span>
          <input type="date" value={form.spentOn} onChange={set('spentOn')} required />
        </label>
        <div className="field trip-wide">
          <span id="trip-exp-cat">항목</span>
          <ChoiceChips labelledBy="trip-exp-cat" value={form.category} onChange={(category) => change({ category })}
            options={EXPENSE_CATEGORIES.map((c) => ({ value: c.key, label: c.label }))} />
        </div>
        <div className="field trip-wide">
          <span id="trip-exp-payer">낸 사람</span>
          <ChoiceChips labelledBy="trip-exp-payer" value={String(form.paidBy ?? '')} onChange={(paidBy) => change({ paidBy })}
            options={[{ value: '', label: '정하지 않음' },
              ...(leftPayer ? [{ value: String(form.paidBy), label: `${item.paidByName || '나간 팀원'} (나간 팀원)` }] : []),
              ...members.map((m) => ({ value: String(m.id), label: m.name }))]} />
        </div>
        {error && <p className="bad small trip-wide" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

/**
 * 눌러서 하나 고르기 (펼치는 목록 대신). 방향키로도 옮겨요.
 * options: [{ value, label }]
 */
export function ChoiceChips({ options, value, onChange, labelledBy, disabled }) {
  const move = (e, i) => {
    const step = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0
    if (!step) return
    e.preventDefault()
    const next = options[(i + step + options.length) % options.length]
    onChange(next.value)
    e.currentTarget.parentElement?.children[(i + step + options.length) % options.length]?.focus()
  }
  return (
    <div className="trip-chips" role="radiogroup" aria-labelledby={labelledBy}>
      {options.map((o, i) => {
        const on = o.value === value
        return (
          <button key={o.value || 'none'} type="button" role="radio" aria-checked={on} tabIndex={on || (!options.some((x) => x.value === value) && i === 0) ? 0 : -1}
            className={`trip-chip${on ? ' is-on' : ''}`} disabled={disabled} onClick={() => onChange(o.value)} onKeyDown={(e) => move(e, i)}>
            {on && <Icon name="check" size={13} />}{o.label}
          </button>
        )
      })}
    </div>
  )
}

/** 예상 경비: 떠나기 전에 항목별로 얼마 쓸지 적어 두고 예산과 비교해요 (실제 지출과 따로 저장) */
function EstimatesView({ teamId, toggle }) {
  const { data, error, load, accept, save } = useTripData(`/api/teams/${teamId}/trip/estimates`)
  const [actionError, setActionError] = useState('')
  const [editing, setEditing] = useState(null)
  const dialog = useAsk()

  const remove = async (item) => {
    const ok = await dialog.confirm({ title: '예상 경비를 지울까요?', description: `${item.title} · ${formatWon(item.amount)}`, danger: true, confirmText: '지우기' })
    if (!ok) return
    setActionError('')
    save(api(`/api/teams/${teamId}/trip/estimates/${item.id}`, { method: 'DELETE' })).catch((e) => setActionError(e.message))
  }

  usePageMenu(() => (data?.ready ? {
    title: '예상 경비',
    items: [{ key: 'es-add', label: '예상 경비 추가', icon: 'plus', onSelect: () => setEditing({}) }],
  } : null))

  const head = (
    <header className="trip-head">
      <div>
        <h1 className="title">여행 경비</h1>
        <p className="muted small">떠나기 전에 항목별로 얼마 쓸지 적어 두고 예산과 비교해요</p>
      </div>
      <div className="trip-head-actions">
        {toggle}
        {data?.ready && (
          <button type="button" className="btn btn-primary" onClick={() => setEditing({})}>
            <Icon name="plus" size={15} /> 예상 경비 추가
          </button>
        )}
      </div>
    </header>
  )

  if (error) return <>{head}<TripError message={error} onRetry={load} /></>
  if (!data) return <>{head}<p className="muted">예상 경비를 불러오는 중…</p></>
  if (!data.ready) {
    return (
      <>
        {head}
        <section className="sheet trip-empty">
          <p>예상 경비는 DB 업데이트(V67 마이그레이션) 뒤에 쓸 수 있어요. 리더에게 알려 주세요.</p>
        </section>
      </>
    )
  }

  const over = data.budget > 0 && data.remaining < 0 // 예산을 안 정했으면 초과가 아니에요
  const ratio = data.budget > 0 ? data.total / data.budget : null
  const max = Math.max(1, ...data.byCategory.map((c) => c.amount))
  return (
    <>
      {head}
      {actionError && <p className="error-banner" role="alert">{actionError}</p>}

      <section className="sheet trip-budget">
        <div className="trip-budget-nums">
          <div>
            <span className="muted small">예상 합계</span>
            <strong className="trip-big num">{formatWon(data.total)}</strong>
          </div>
          <div>
            <span className="muted small">예산</span>
            <strong className="num">{data.budget > 0 ? formatWon(data.budget) : '정하지 않음'}</strong>
          </div>
          <div>
            <span className="muted small">{over ? '예산보다 많아요' : '예산에서 남는 돈'}</span>
            <strong className={`num${over ? ' bad' : ''}`}>{data.budget > 0 ? formatWon(Math.abs(data.remaining)) : '—'}</strong>
          </div>
          <div>
            <span className="muted small">지금까지 쓴 돈</span>
            <strong className="num">{formatWon(data.spent)}</strong>
          </div>
        </div>
        {ratio != null && (
          <>
            <div className="trip-meter" role="meter" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(ratio * 100)}
              aria-label="예산 대비 예상 경비">
              <span className={over ? 'is-over' : ''} style={{ width: `${Math.min(100, ratio * 100)}%` }} />
            </div>
            <p className="muted small num">예산의 {Math.round(ratio * 100)}% 쓸 예정이에요</p>
          </>
        )}
      </section>

      <div className="trip-grid-2 trip-chart-pair">
        <section className="sheet trip-chart-card">
          <h2>항목별 예상</h2>
          <div className="trip-chart-box">
            {data.total === 0 ? <p className="muted small">예상 경비를 적으면 항목별로 보여 줘요</p> : (
              <ul className="trip-hbars">
                {data.byCategory.map((c) => (
                  <li key={c.key} title={`${c.label} ${formatWon(c.amount)}`}>
                    <span className="trip-hbar-label">{c.label}</span>
                    <span className="trip-hbar-track"><span style={{ width: `${(c.amount / max) * 100}%` }} /></span>
                    <span className="trip-hbar-value num">{c.amount ? shortWon(c.amount) : '—'}</span>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </section>
        <section className="sheet">
          <div className="trip-sheet-head">
            <h2>예상 경비 목록</h2>
            <span className="pill num">{data.items.length}개</span>
          </div>
          {data.items.length === 0 ? (
            <div className="trip-empty">
              <p>아직 적은 예상 경비가 없어요</p>
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => setEditing({})}>
                <Icon name="plus" size={14} /> 첫 예상 경비 적기
              </button>
            </div>
          ) : (
            <ul className="trip-rows">
              {data.items.map((item) => (
                <li key={item.id} className="trip-row trip-row-plan"
                  ref={menuScope(() => ({
                    title: item.title,
                    items: [
                      { key: 'es-edit', label: '예상 경비 수정', icon: 'edit', onSelect: () => setEditing(item) },
                      { divider: true },
                      { key: 'es-del', label: '예상 경비 지우기', icon: 'trash', danger: true, onSelect: () => remove(item) },
                    ],
                  }))}>
                  <span className="pill">{labelOf(EXPENSE_CATEGORIES, item.category)}</span>
                  <span className="trip-row-main">
                    <strong>{item.title}</strong>
                    <small className="muted"><span className="trip-row-cat">{labelOf(EXPENSE_CATEGORIES, item.category)}{item.memo && ' · '}</span>{item.memo}</small>
                  </span>
                  <strong className="trip-row-amount num">{formatWon(item.amount)}</strong>
                  <span className="trip-row-actions">
                    <button type="button" className="icon-btn" aria-label="수정" onClick={() => setEditing(item)}><Icon name="edit" size={15} /></button>
                    <button type="button" className="icon-btn" aria-label="삭제" onClick={() => remove(item)}><Icon name="trash" size={15} /></button>
                  </span>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>

      {editing && (
        <EstimateDialog teamId={teamId} item={editing} onClose={() => setEditing(null)}
          onSaved={(next) => {
            setEditing(null)
            accept(next)
          }}
          onAdded={accept} onStale={load} />
      )}
      {dialog.node}
    </>
  )
}

function EstimateDialog({ teamId, item, onClose, onSaved, onAdded, onStale }) {
  const isNew = !item.id
  const [first, setFirst] = useState({
    category: item.category ?? 'TRANSPORT',
    title: item.title ?? '',
    amount: item.amount ?? '',
    memo: item.memo ?? '',
  })
  const [form, setForm] = useState(first)
  const dirty = Object.keys(form).some((k) => String(form[k] ?? '') !== String(first[k] ?? ''))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const lock = useRef(false) // 연달아 눌러도 두 번 저장되지 않게
  const titleRef = useRef(null)
  const [added, setAdded] = useState(0) // '저장하고 하나 더'로 넣은 개수
  const [notice, setNotice] = useState('')

  const canSave = !saving && !!form.title.trim() && form.amount !== ''
  const save = (keepOpen) => {
    if (lock.current || !canSave) return
    lock.current = true
    setSaving(true)
    setError('')
    setNotice('')
    api(isNew ? `/api/teams/${teamId}/trip/estimates` : `/api/teams/${teamId}/trip/estimates/${item.id}`, {
      method: isNew ? 'POST' : 'PUT',
      body: JSON.stringify({
        ...form, amount: Number(form.amount),
        ...(isNew ? {} : { before: { category: item.category, title: item.title, amount: item.amount, memo: item.memo ?? null } }),
      }),
    })
      .then((next) => {
        if (!keepOpen) {
          onSaved(next)
          return
        }
        // 항목은 그대로 두고 나머지만 비워요
        setAdded((n) => n + 1)
        setNotice(addedText(form))
        const blank = { ...form, title: '', amount: '', memo: '' }
        setFirst(blank)
        setForm(blank)
        onAdded?.(next)
        titleRef.current?.focus()
      })
      .catch((err) => {
        setError(err.message)
        if (err.status === 409 || err.status === 404) onStale?.()
      })
      .finally(() => {
        lock.current = false
        setSaving(false)
      })
  }
  const submit = (e) => {
    e.preventDefault()
    save(false)
  }

  return (
    <Modal title={isNew ? '예상 경비 추가' : '예상 경비 수정'} onClose={onClose} width={500} dirty={dirty}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" onClick={onClose}>{added ? '닫기' : '취소'}</button>
          {isNew && (
            <button type="button" className="btn btn-secondary" disabled={!canSave} onClick={() => save(true)}>저장하고 하나 더</button>
          )}
          <button type="submit" form="trip-estimate-form" className="btn btn-primary" disabled={!canSave}>
            {saving ? '저장하는 중…' : '저장'}
          </button>
        </>
      )}>
      <form id="trip-estimate-form" className="trip-form" onSubmit={submit}>
        {notice && <p className="good small trip-wide" role="status">{notice}</p>}
        <div className="field trip-wide">
          <span id="trip-est-cat">항목</span>
          <ChoiceChips labelledBy="trip-est-cat" value={form.category} onChange={(category) => setForm({ ...form, category })}
            options={EXPENSE_CATEGORIES.map((c) => ({ value: c.key, label: c.label }))} />
        </div>
        <label className="field">
          <span>내용</span>
          <input ref={titleRef} value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} maxLength={100} placeholder="지출 내용" required autoFocus />
        </label>
        <label className="field">
          <span>예상 금액</span>
          <MoneyInput value={String(form.amount)} onChange={(amount) => setForm({ ...form, amount })} required aria-label="예상 금액 (원)" />
        </label>
        <label className="field trip-wide">
          <span>메모</span>
          <input value={form.memo} onChange={(e) => setForm({ ...form, memo: e.target.value })} maxLength={300} placeholder="메모" />
        </label>
        {error && <p className="bad small trip-wide" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

/**
 * 예상 경비에서 가져오기: 떠나기 전에 적어 둔 예상 경비를 눌러 지출 칸을 채워요. 예상 경비는 그대로 남아요.
 * 누를 때 불러와요 (그 사이 팀원이 바꾼 것도 보이게).
 */
function EstimatePicker({ teamId, spentItems = [], onPick }) {
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState(null)
  const [error, setError] = useState('')
  const [picked, setPicked] = useState(null)

  const toggle = () => {
    if (open) {
      setOpen(false)
      return
    }
    setOpen(true)
    setError('')
    api(`/api/teams/${teamId}/trip/estimates`).then((d) => setItems(d.items)).catch((e) => setError(e.message))
  }
  const pick = (e) => {
    setPicked(e)
    setOpen(false)
    onPick(e)
  }
  // 항목과 내용이 같은 지출이 이미 있으면 두 번 넣지 않게 알려 줘요
  const already = (e) => spentItems.some((s) => s.category === e.category && s.title.trim() === e.title.trim())

  return (
    <div className="trip-wide trip-receipt">
      <button type="button" className="btn btn-secondary btn-sm" aria-expanded={open} onClick={toggle}>
        <Icon name="calendar" size={14} /> 예상 경비에서 가져오기
      </button>
      {!open && picked && (
        <span className="small good" role="status">예상 경비로 채웠어요. 실제 쓴 금액으로 고쳐서 저장해 주세요</span>
      )}
      {open && error && <span className="small bad" role="alert">{error}</span>}
      {open && !error && !items && <span className="small muted" role="status">예상 경비를 불러오는 중…</span>}
      {open && !error && items?.length === 0 && <span className="small muted" role="status">적어 둔 예상 경비가 없어요</span>}
      {open && !error && items?.length > 0 && (
        <ul className="trip-est-pick" aria-label="예상 경비">
          {items.map((e) => (
            <li key={e.id}>
              <button type="button" onClick={() => pick(e)}>
                <span className="pill">{labelOf(EXPENSE_CATEGORIES, e.category)}</span>
                <span className="trip-est-pick-main">
                  <strong>{e.title}</strong>
                  {already(e) && <small className="muted">이미 넣은 지출이 있어요</small>}
                </span>
                <b className="num">{formatWon(e.amount)}</b>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}

/**
 * 영수증 사진으로 채우기: 사진을 고르면 AI 가 날짜·내용·금액·항목을 읽어 빈칸을 채워요.
 * 사진은 저장하지 않아요. 큰 사진은 보내기 전에 줄여요 (긴 쪽 1600px JPEG).
 */
function ReceiptReader({ teamId, onStart, onRead }) {
  const fileRef = useRef(null)
  const alive = useRef(true)
  const sending = useRef(null)
  // 창을 닫거나 다음 지출로 넘어가면 읽던 것을 멈춰요
  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
      sending.current?.abort()
    }
  }, [])
  const [state, setState] = useState({ busy: false, msg: '', tone: '' })

  const pick = async (e) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    if (!file.type.startsWith('image/')) {
      setState({ busy: false, msg: '사진 파일만 읽을 수 있어요', tone: 'bad' })
      return
    }
    setState({ busy: true, msg: 'AI 가 영수증을 읽는 중… (몇 초 걸려요)', tone: '' })
    onStart()
    try {
      const small = await shrinkImage(file)
      if (!alive.current) return
      sending.current = upload(`/api/teams/${teamId}/trip/expenses/receipt`, small)
      const draft = await sending.current.promise
      if (!alive.current) return
      onRead(draft)
      const missing = [!draft.amount && '금액', !draft.title && '내용', !draft.date && '날짜'].filter(Boolean)
      setState({
        busy: false,
        tone: 'good',
        msg: draft.fake
          ? '연습 모드라 예시 값으로 채웠어요 (AI 키를 넣으면 진짜로 읽어요). 맞게 고쳐서 저장해 주세요'
          : missing.length ? `읽은 만큼 채웠어요. ${josa(missing.join('·'), '은', '는')} 직접 적어 주세요` : '영수증 내용으로 채웠어요. 확인하고 저장해 주세요',
      })
    } catch (err) {
      if (alive.current) setState({ busy: false, msg: `${err.message} 직접 적어 주세요.`, tone: 'bad' })
    }
  }

  return (
    <div className="trip-wide trip-receipt">
      <input ref={fileRef} type="file" accept="image/png,image/jpeg,image/webp" capture="environment" hidden onChange={pick} />
      <button type="button" className="btn btn-secondary btn-sm" disabled={state.busy} onClick={() => fileRef.current?.click()}>
        <Icon name="image" size={14} /> {state.busy ? '읽는 중…' : '영수증 사진으로 채우기'}
      </button>
      {state.msg && <span className={`small ${state.tone}`} role="status">{state.msg}</span>}
    </div>
  )
}

/** 긴 쪽을 1600px 로 줄인 JPEG (이미 작으면 그대로) */
async function shrinkImage(file, maxSide = 1600) {
  if (typeof createImageBitmap !== 'function') return file
  try {
    const bmp = await createImageBitmap(file)
    const scale = Math.min(1, maxSide / Math.max(bmp.width, bmp.height))
    if (scale === 1 && file.size <= 3 * 1024 * 1024) return file
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(bmp.width * scale)
    canvas.height = Math.round(bmp.height * scale)
    canvas.getContext('2d').drawImage(bmp, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise((res) => canvas.toBlob(res, 'image/jpeg', 0.85))
    return blob ? new File([blob], 'receipt.jpg', { type: 'image/jpeg' }) : file
  } catch {
    return file
  }
}
