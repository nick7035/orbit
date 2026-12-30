export const DAYS = [
  ['MONDAY', '월'], ['TUESDAY', '화'], ['WEDNESDAY', '수'], ['THURSDAY', '목'],
  ['FRIDAY', '금'], ['SATURDAY', '토'], ['SUNDAY', '일'],
]

const pad = (n) => String(n).padStart(2, '0')
const HOURS = Array.from({ length: 24 }, (_, h) => pad(h))
const MINUTES = Array.from({ length: 12 }, (_, i) => pad(i * 5))

/**
 * 24시간제 시각 고르기 ("HH:mm"). 브라우저 시각 입력칸은 오전/오후로 보여서 00시·12시가 헷갈려 따로 만들었어요.
 * 분은 5분 단위 (저장된 값이 5분 단위가 아니면 그 값도 목록에 넣어요)
 */
export default function TimeSelect({ label, value, onChange, disabled }) {
  const [h, m] = (value || '00:00').split(':')
  const minutes = MINUTES.includes(m) ? MINUTES : [...MINUTES, m].sort()
  return (
    <fieldset className="ns-time" disabled={disabled}>
      <legend>{label}</legend>
      <select className="small-select num" aria-label={`${label} 시`} value={h} onChange={(e) => onChange(`${e.target.value}:${m}`)}>
        {HOURS.map((x) => <option key={x} value={x}>{x}시</option>)}
      </select>
      <span aria-hidden="true">:</span>
      <select className="small-select num" aria-label={`${label} 분`} value={m} onChange={(e) => onChange(`${h}:${e.target.value}`)}>
        {minutes.map((x) => <option key={x} value={x}>{x}분</option>)}
      </select>
    </fieldset>
  )
}
