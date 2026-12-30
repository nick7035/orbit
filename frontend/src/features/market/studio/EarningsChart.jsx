import { useMemo, useState } from 'react'
import { won } from '../contract/contractApi.js'

const ym = (y, m) => `${y}-${String(m).padStart(2, '0')}`
const monthName = (key) => `${key.slice(0, 4)}년 ${Number(key.slice(5))}월`

/** 지금이 몇 년 몇 월인지 (서버가 한국 시각으로 달을 나눠서 화면도 한국 시각으로 봐요) */
function seoulNow() {
  const [y, m] = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit' }).format(new Date()).split('-')
  return { y: Number(y), m: Number(m) }
}

/** 끝 달까지 n 달 (오래된 달부터) */
function lastMonths(now, n) {
  return Array.from({ length: n }, (_, i) => {
    const t = now.y * 12 + (now.m - 1) - (n - 1 - i)
    return ym(Math.floor(t / 12), (t % 12) + 1)
  })
}

/** 세로 눈금: 0 부터 가장 큰 달을 덮는 깔끔한 숫자 3~5칸 정도 */
function scale(max) {
  if (max <= 0) return { top: 40_000, ticks: [0, 10_000, 20_000, 30_000, 40_000] }
  const raw = max / 5
  const pow = 10 ** Math.floor(Math.log10(raw))
  const step = Math.max(1, [1, 2, 2.5, 5, 10].map((k) => k * pow).find((s) => s >= raw))
  const count = Math.ceil(max / step)
  return { top: step * count, ticks: Array.from({ length: count + 1 }, (_, i) => i * step) }
}

/** 눈금·막대 위에 쓰는 짧은 금액: 1,250,000 → 125만 */
function short(v) {
  const cut = (n) => (Math.floor(n * 10) / 10).toLocaleString('ko-KR')
  if (v >= 100_000_000) return `${cut(v / 100_000_000)}억`
  if (v >= 10_000) return `${cut(v / 10_000)}만`
  return v.toLocaleString('ko-KR')
}

/**
 * 달별 수익 막대그래프. 이번 달은 진하게, 지난 달은 연하게 칠하고, 막대에 올리거나 Tab 으로 가면 그 달 금액이 떠요.
 * 숫자는 "표로 보기" 로도 다 볼 수 있어요.
 *   months: [{ month: '2026-12', amount, count }] — 받은 돈이 있는 달만 (서버의 monthly)
 */
export default function EarningsChart({ months }) {
  const [range, setRange] = useState('6')
  const [table, setTable] = useState(false)
  const [hover, setHover] = useState(null)
  const now = seoulNow()
  const thisKey = ym(now.y, now.m)
  const byMonth = useMemo(() => new Map(months.map((m) => [m.month, m])), [months])

  // 최근 12개월보다 오래된 수익이 있으면 그 해도 고를 수 있게
  const from12 = lastMonths(now, 12)[0]
  const oldYears = [...new Set(months.filter((m) => m.month < from12).map((m) => m.month.slice(0, 4)))].sort().reverse()
  const ranges = [['6', '6개월'], ['12', '12개월'], ...oldYears.map((y) => [y, `${y}년`])]

  const keys = range.length === 4 ? Array.from({ length: 12 }, (_, i) => ym(range, i + 1)) : lastMonths(now, Number(range))
  const rows = keys.map((key) => ({ key, amount: byMonth.get(key)?.amount ?? 0, count: byMonth.get(key)?.count ?? 0 }))
  const sum = rows.reduce((a, r) => a + r.amount, 0)
  const best = rows.reduce((a, r) => (r.amount > a.amount ? r : a), rows[0])
  const { top, ticks } = scale(best.amount)

  const thisMonth = byMonth.get(thisKey)?.amount ?? 0
  const prevMonth = byMonth.get(lastMonths(now, 2)[0])?.amount ?? 0
  const edge = rows.length > 6 ? 2 : 1 // 좁은 화면에서 설명을 안쪽으로 붙일 양 끝 칸 수
  const periodName = range.length === 4 ? `${range}년` : `최근 ${range}개월`

  return (
    <section className="sheet er-chart">
      <header className="er-chart-head">
        <div>
          <h2>달별 수익</h2>
          <p className="er-month"><span>이번 달</span><strong>{won(thisMonth)}</strong></p>
          <p className="muted small">
            {prevMonth === 0
              ? (thisMonth > 0 ? '이번 달에 확정된 단계의 내 몫이에요' : '아직 이번 달에 확정된 단계가 없어요')
              : thisMonth > prevMonth ? `지난달보다 ${won(thisMonth - prevMonth)} 더 벌었어요` : `지난달은 ${won(prevMonth)}이었어요`}
          </p>
        </div>
        <div className="er-range" role="group" aria-label="볼 기간">
          {ranges.map(([key, label]) => (
            <button key={key} type="button" className={range === key ? 'is-on' : ''} aria-pressed={range === key}
              onClick={() => { setRange(key); setHover(null) }}>{label}</button>
          ))}
        </div>
      </header>

      {table ? (
        <table className="er-table">
          <thead><tr><th scope="col">달</th><th scope="col">확정된 단계</th><th scope="col">수익</th></tr></thead>
          <tbody>
            {[...rows].reverse().map((r) => (
              <tr key={r.key}><th scope="row">{monthName(r.key)}</th><td>{r.count}건</td><td>{won(r.amount)}</td></tr>
            ))}
          </tbody>
        </table>
      ) : (
        <div className={`er-plot${rows.length > 6 ? ' is-many' : ''}`}>
          <div className="er-grid" aria-hidden="true">
            {ticks.map((t) => <span key={t} style={{ bottom: `${(t / top) * 100}%` }}><i>{short(t)}</i></span>)}
          </div>
          {/* key: 기간을 바꾸면 막대가 다시 자라나요 */}
          <ul className="er-bars" key={range} onPointerLeave={() => setHover(null)}>
            {rows.map((r, i) => {
              const label = r.amount > 0 && (r.key === thisKey || r.key === best.key)
              return (
                <li key={r.key} className={`${r.key === thisKey ? 'is-now' : ''}${hover === r.key ? ' is-hover' : ''}`} style={{ '--i': i, '--h': `${(r.amount / top) * 100}%` }}
                  tabIndex={0} aria-label={`${monthName(r.key)} ${won(r.amount)}, 확정된 단계 ${r.count}건`}
                  onPointerEnter={() => setHover(r.key)} onFocus={() => setHover(r.key)} onBlur={() => setHover(null)}>
                  <span className="er-col" aria-hidden="true">
                    {r.amount > 0 && <span className="er-bar" />}
                    {label && hover !== r.key && <span className="er-cap">{short(r.amount)}</span>}
                    {hover === r.key && (
                      <span className={`er-tip${i < edge ? ' is-first' : i >= rows.length - edge ? ' is-last' : ''}`}>
                        <b>{won(r.amount)}</b>
                        <span>{monthName(r.key)}{r.count > 0 && ` · 단계 ${r.count}건`}</span>
                      </span>
                    )}
                  </span>
                  <span className="er-x" aria-hidden="true">
                    {Number(r.key.slice(5))}<em>월</em>
                    {(i === 0 || r.key.endsWith('-01')) && <small>{r.key.slice(0, 4)}</small>}
                  </span>
                </li>
              )
            })}
          </ul>
          {sum === 0 && <p className="er-none">{periodName} 동안 받은 돈이 없어요.<br />단계가 확정되면 여기에 막대가 자라요.</p>}
        </div>
      )}

      <footer className="er-chart-foot">
        <dl>
          <div><dt>{periodName} 합계</dt><dd>{won(sum)}</dd></div>
          {sum > 0 && <div><dt>가장 많이 번 달</dt><dd>{monthName(best.key)}</dd></div>}
        </dl>
        <button type="button" className="er-toggle" aria-pressed={table} onClick={() => { setTable((v) => !v); setHover(null) }}>
          {table ? '그래프로 보기' : '표로 보기'}
        </button>
      </footer>
    </section>
  )
}
