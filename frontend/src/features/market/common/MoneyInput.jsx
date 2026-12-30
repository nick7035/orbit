/**
 * 금액 입력칸. 쓰는 동안에도 300000000 이 아니라 300,000,000 으로 보여요.
 * 값은 숫자만 든 문자열('300000000')로 돌려줘요. onChange 는 기존 입력칸처럼 e.target.value 로 받으면 돼요.
 * max 를 넘는 숫자는 입력되지 않아요.
 */
export default function MoneyInput({ value, onChange, max = 1_000_000_000, ...rest }) {
  const digits = value == null ? '' : String(value).replace(/\D/g, '')
  const shown = digits === '' ? '' : Number(digits).toLocaleString('ko-KR')
  const handle = (e) => {
    const next = e.target.value.replace(/\D/g, '').replace(/^0+(?=\d)/, '')
    if (next !== '' && Number(next) > max) return
    onChange({ target: { value: next } })
  }
  return <input {...rest} type="text" inputMode="numeric" autoComplete="off" value={shown} onChange={handle} />
}
