const STEPS = [[50_000, '+5만'], [100_000, '+10만'], [500_000, '+50만'], [1_000_000, '+100만']]

/**
 * 금액 칸 아래 빠른 더하기: 누를 때마다 지금 금액에 더해요.
 *   <MoneyAdd label="최대" value={max} from={min} onChange={(v) => …} />
 * @param from 칸이 비어 있을 때 여기서부터 더해요 (최대 금액은 최소 금액부터)
 */
export default function MoneyAdd({ label, value, from = '', onChange, max = 1_000_000_000 }) {
  const base = Number(value === '' || value == null ? from : value) || 0
  return (
    <div className="mk-money-add" role="group" aria-label={`${label} 빠르게 더하기`}>
      {STEPS.map(([n, text]) => (
        <button key={n} type="button" aria-label={`${label} ${text} 원`} disabled={base + n > max}
          onClick={() => onChange(String(base + n))}>{text}</button>
      ))}
      <button type="button" className="is-clear" aria-label={`${label} 지우기`} disabled={value === '' || value == null}
        onClick={() => onChange('')}>지우기</button>
    </div>
  )
}
