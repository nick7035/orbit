/**
 * 금액 입력칸 (여행 예산·지출 금액). 숫자 입력(type="number") 대신 글자 입력이라
 * 위·아래 화살표가 없고, 마우스 휠로 값이 바뀌지 않아요. 입력하면서 쉼표를 찍어 보여 줘요 (600,000).
 *   value: 숫자 글자 ('' 또는 '600000'), onChange(next: '' | '600000')
 *   unit: 칸 오른쪽 단위 (기본 '원', 소요 시간은 '분')
 * 숫자가 아닌 글자는 버리고, max 를 넘으면 max 로 맞춰요.
 * 원 단위 칸은 아래에 빠른 더하기 버튼(+1천 · +1만 · +5만 · +10만 · 지우기)이 붙어요 (quick={false} 로 끌 수 있어요).
 */
const QUICK = [
  { label: '+1천', add: 1000 },
  { label: '+1만', add: 10000 },
  { label: '+5만', add: 50000 },
  { label: '+10만', add: 100000 },
]
const comma = new Intl.NumberFormat('ko-KR')

export const digitsOnly = (text) => String(text ?? '').replace(/[^0-9]/g, '').replace(/^0+(?=\d)/, '')

export function formatComma(digits) {
  return digits === '' || digits == null ? '' : comma.format(Number(digits))
}

export default function MoneyInput({ value, onChange, max = 1000000000, unit = '원', quick = unit === '원', ...rest }) {
  const change = (e) => {
    const el = e.target
    const raw = el.value
    // 커서 앞에 있던 숫자 개수를 기억해 두었다가, 쉼표를 다시 찍은 뒤에도 같은 자리에 둬요
    const before = digitsOnly(raw.slice(0, el.selectionStart ?? raw.length)).length
    let next = digitsOnly(raw)
    if (next !== '' && Number(next) > max) next = String(max)
    onChange(next)
    requestAnimationFrame(() => {
      if (document.activeElement !== el) return
      const shown = el.value
      let pos = 0
      let seen = 0
      while (pos < shown.length && seen < before) {
        if (/\d/.test(shown[pos])) seen += 1
        pos += 1
      }
      el.setSelectionRange(pos, pos)
    })
  }
  const plus = (add) => onChange(String(Math.min(max, (Number(value) || 0) + add)))
  const field = (
    <span className="trip-money">
      <input
        {...rest}
        type="text"
        inputMode="numeric"
        autoComplete="off"
        className={`num${rest.className ? ` ${rest.className}` : ''}`}
        value={formatComma(value)}
        onChange={change}
      />
      <span className="trip-money-unit" aria-hidden="true">{unit}</span>
    </span>
  )
  if (!quick || rest.disabled) return field
  return (
    <span className="trip-money-wrap">
      {field}
      <span className="trip-money-quick" role="group" aria-label="금액 빠르게 더하기">
        {QUICK.map((q) => (
          <button key={q.add} type="button" onClick={() => plus(q.add)}>{q.label}</button>
        ))}
        {value !== '' && Number(value) > 0 && (
          <button type="button" className="is-clear" onClick={() => onChange('')}>지우기</button>
        )}
      </span>
    </span>
  )
}
