/**
 * 페이지 번호 (‹ 1 … 4 5 6 … 12 ›). page 는 1부터.
 * 전체가 한 페이지면 아무것도 안 그려요.
 */
export default function Pagination({ page, total, size, onChange }) {
  const last = Math.max(1, Math.ceil((total ?? 0) / size))
  if (last <= 1) return null
  const go = (p) => {
    if (p < 1 || p > last || p === page) return
    onChange(p)
  }
  return (
    <nav className="mk-pager" aria-label="페이지">
      <button type="button" className="mk-pg is-arrow" onClick={() => go(page - 1)} disabled={page <= 1} aria-label="이전 페이지">‹</button>
      {pages(page, last).map((p, i) => p === '…'
        ? <span key={`gap${i}`} className="mk-pg-gap">…</span>
        : (
          <button key={p} type="button" className={`mk-pg${p === page ? ' is-on' : ''}`}
            aria-current={p === page ? 'page' : undefined} onClick={() => go(p)}>{p}</button>
        ))}
      <button type="button" className="mk-pg is-arrow" onClick={() => go(page + 1)} disabled={page >= last} aria-label="다음 페이지">›</button>
    </nav>
  )
}

/** 처음·끝은 늘 보이고, 지금 페이지 앞뒤로 하나씩. 건너뛴 곳은 … */
export function pages(page, last) {
  if (last <= 7) return Array.from({ length: last }, (_, i) => i + 1)
  const set = new Set([1, last, page - 1, page, page + 1])
  if (page <= 3) [2, 3, 4].forEach((p) => set.add(p))
  if (page >= last - 2) [last - 3, last - 2, last - 1].forEach((p) => set.add(p))
  const sorted = [...set].filter((p) => p >= 1 && p <= last).sort((a, b) => a - b)
  const out = []
  sorted.forEach((p, i) => {
    if (i > 0 && p - sorted[i - 1] > 1) out.push(p - sorted[i - 1] === 2 ? p - 1 : '…')
    out.push(p)
  })
  return out
}

/** 주소의 ?page= 값 (1부터, 잘못된 값이면 1) */
export function pageOf(params) {
  const n = Number(params.get('page'))
  return Number.isInteger(n) && n > 0 ? n : 1
}
