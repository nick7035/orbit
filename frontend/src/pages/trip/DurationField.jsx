import { useState } from 'react'
import { DURATION_CHOICES, durationError, endTime, formatDuration } from './tripCodes.js'

/**
 * 소요 시간 고르기 (안 정함 · 30분 ~ 3시간 · 직접 입력). 일정 추가·수정 창이 같이 써요.
 *
 *   <DurationField value={분 또는 null} startTime="17:00" onChange={(분 또는 null) => ...} />
 *
 * 저장을 막는 건 부르는 쪽에서 durationError(value) 로 해요.
 */
export default function DurationField({ label = '소요 시간', value, startTime, onChange }) {
  const [custom, setCustom] = useState(() => value != null && !DURATION_CHOICES.some((c) => c.minutes === value))
  const bad = durationError(value)
  const ends = startTime && value > 0 && !bad ? endTime(startTime, value) : ''

  return (
    <div className="field trip-wide">
      <span>{label}{ends && <em className="trip-dur-end"> · {ends}에 끝나요</em>}</span>
      <div className="trip-dur" role="group" aria-label={label}>
        {DURATION_CHOICES.map((c) => {
          const on = !custom && value === c.minutes
          return (
            <button key={c.label} type="button" aria-pressed={on} className={`trip-dur-btn${on ? ' is-on' : ''}`}
              onClick={() => { setCustom(false); onChange(c.minutes) }}>{c.label}</button>
          )
        })}
        <button type="button" aria-pressed={custom} className={`trip-dur-btn${custom ? ' is-on' : ''}`} onClick={() => setCustom(true)}>직접 입력</button>
      </div>
      {custom && (
        <label className="trip-dur-custom">
          <input type="number" min={0} step={1} value={value ?? ''} autoFocus aria-invalid={!!bad}
            onChange={(e) => onChange(e.target.value === '' ? null : Number(e.target.value))}
            placeholder="분" aria-label={`${label} (분)`} />
          {bad
            ? <span className="bad small" role="alert">{bad}</span>
            : <span className="muted small">분{value > 0 ? ` (${formatDuration(value)})` : ''}</span>}
        </label>
      )}
    </div>
  )
}
