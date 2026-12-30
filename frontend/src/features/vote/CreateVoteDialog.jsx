import { useMemo, useRef, useState } from 'react'
import { post } from '../../api.js'
import { kstAt, kstInput, kstInputDate, kstShort } from '../../format.js'
import { isComposingKey } from '../../ime.js'
import { leaderText } from '../../pages/team/roles.js'
import Modal from '../../components/Modal.jsx'
import Icon from '../../components/Icon.jsx'
import './vote.css'

const MAX_OPTIONS = 10

/** 마감 빠른 고르기. at(now) 가 지난 시각이면 그 칩은 숨겨요 */
const DEADLINES = [
  { key: 'none', label: '없음' },
  { key: '1h', label: '1시간 뒤', at: (now) => new Date(now.getTime() + 60 * 60 * 1000) },
  { key: 'today', label: '오늘 밤 9시', at: (now) => kstAt(now, 0, 21) },
  { key: 'tomorrow', label: '내일 저녁 6시', at: (now) => kstAt(now, 1, 18) },
  { key: 'week', label: '일주일 뒤', at: (now) => kstAt(now, 7, 18) },
  { key: 'custom', label: '직접 고르기' },
]

function deadlineText(d, travel) {
  if (!d) return leaderText('마감 없이 열어 둬요 (만든 사람·팀장이 직접 마감할 수 있어요)', travel)
  return `${kstShort(d)}에 마감돼요`
}

/**
 * 채팅방에서 투표 만들기.
 * 선택지에서 Enter → 다음 칸 (마지막이면 새 칸), 빈 칸에서 Backspace → 그 칸 빼기
 */
export default function CreateVoteDialog({ roomId, travel = false, onClose, onCreated }) {
  const [title, setTitle] = useState('')
  const [options, setOptions] = useState(['', ''])
  const [multiple, setMultiple] = useState(false)
  const [anonymous, setAnonymous] = useState(false)
  const [deadline, setDeadline] = useState('none')
  const [custom, setCustom] = useState(() => {
    const d = new Date(Date.now() + 60 * 60 * 1000) // 지금부터 1시간 뒤 (분은 0으로)
    d.setMinutes(0, 0, 0)
    return kstInput(d)
  })
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const inputs = useRef([])
  const now = useMemo(() => new Date(), [])

  const trimmed = options.map((o) => o.trim())
  const filled = trimmed.filter(Boolean)
  const seen = new Map()
  const dupIndexes = new Set()
  trimmed.forEach((o, i) => {
    if (!o) return
    const k = o.toLowerCase()
    if (seen.has(k)) {
      dupIndexes.add(i)
      dupIndexes.add(seen.get(k))
    } else seen.set(k, i)
  })

  const chips = DEADLINES.filter((d) => !d.at || d.at(now) > now)
  const closesAt = deadline === 'none' ? null
    : deadline === 'custom' ? (custom ? kstInputDate(custom) : null)
      : DEADLINES.find((d) => d.key === deadline)?.at(now) ?? null
  const pastDeadline = closesAt && closesAt <= new Date()
  const noDate = deadline === 'custom' && (!closesAt || Number.isNaN(closesAt.getTime()))

  const problem = !title.trim() ? '무엇을 정할지 입력해 주세요'
    : filled.length < 2 ? '선택지를 2개 이상 입력해 주세요'
      : dupIndexes.size ? '같은 선택지가 있어요'
        : noDate ? '마감 날짜와 시간을 골라 주세요'
          : pastDeadline ? '마감 시간이 이미 지났어요'
            : null
  const canSubmit = !problem && !busy

  const setOption = (i, v) => setOptions((list) => list.map((o, j) => (j === i ? v : o)))
  const focusOption = (i) => requestAnimationFrame(() => inputs.current[i]?.focus())
  const addOption = (focus = true) => {
    if (options.length >= MAX_OPTIONS) return
    setOptions((list) => [...list, ''])
    if (focus) focusOption(options.length)
  }
  const removeOption = (i) => {
    setOptions((list) => list.filter((_, j) => j !== i))
    focusOption(Math.max(0, i - 1))
  }

  const onOptionKey = (e, i) => {
    if (isComposingKey(e)) return
    if (e.key === 'Enter') {
      e.preventDefault()
      if (i < options.length - 1) focusOption(i + 1)
      else if (options[i].trim() && options.length < MAX_OPTIONS) addOption()
    } else if (e.key === 'Backspace' && !options[i] && options.length > 2) {
      e.preventDefault()
      removeOption(i)
    }
  }

  // 올리는 중에 닫으면 취소한 줄 알았던 투표가 뒤늦게 올라와요
  const close = () => { if (!busy) onClose() }

  const submit = async (e) => {
    e.preventDefault()
    if (!canSubmit) return
    setBusy(true)
    setError('')
    try {
      const msg = await post(`/api/rooms/${roomId}/votes`, {
        title: title.trim(),
        options: filled,
        multiple,
        anonymous,
        closesAt: closesAt ? closesAt.toISOString() : null,
      })
      onCreated?.(msg)
      onClose()
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return (
    <Modal title="투표 만들기" onClose={close} width={560}
      footer={<>
        {problem && (title || filled.length > 0) && <span className="muted small vote-form-problem">{problem}</span>}
        <button type="button" className="btn" onClick={close} disabled={busy}>취소</button>
        <button type="submit" form="create-vote" className="btn btn-primary" disabled={!canSubmit}>
          {busy ? '올리는 중…' : '채팅에 올리기'}
        </button>
      </>}>
      <form id="create-vote" className="vote-form" onSubmit={submit}>
        <label className="field">
          <span>무엇을 정할까요?</span>
          <input className="input" value={title} maxLength={200} onChange={(e) => setTitle(e.target.value)}
            placeholder="투표 제목" />
        </label>

        <fieldset className="vote-form-options">
          <legend>선택지<span className="vote-form-count num">{filled.length}/{MAX_OPTIONS}</span></legend>
          {options.map((o, i) => (
            <div key={i} className={`vote-form-option${dupIndexes.has(i) ? ' is-dup' : ''}`}>
              <span className="vote-form-num num" aria-hidden="true">{i + 1}</span>
              <input ref={(el) => { inputs.current[i] = el }} className="input" value={o}
                aria-label={`선택지 ${i + 1}`} aria-invalid={dupIndexes.has(i) || undefined}
                onChange={(e) => setOption(i, e.target.value)} onKeyDown={(e) => onOptionKey(e, i)}
                placeholder={`선택지 ${i + 1}`} />
              {options.length > 2 && (
                <button type="button" className="icon-btn" aria-label={`선택지 ${i + 1} 빼기`} data-tip="빼기" onClick={() => removeOption(i)}>
                  <Icon name="close" size={14} />
                </button>
              )}
            </div>
          ))}
          {options.length < MAX_OPTIONS && (
            <button type="button" className="vote-form-add" onClick={() => addOption()}>
              <Icon name="plus" size={14} /> 선택지 추가 <kbd>Enter</kbd>
            </button>
          )}
        </fieldset>

        <div className="vote-form-settings">
          <SettingSwitch label="여러 개 선택" hint="한 사람이 선택지를 여러 개 선택할 수 있어요" on={multiple} onChange={setMultiple} />
          <SettingSwitch label="익명 투표" hint="누가 무엇을 골랐는지 숨기고 수만 보여요" on={anonymous} onChange={setAnonymous} />
        </div>

        <fieldset className="vote-form-deadline">
          <legend>마감</legend>
          <div className="vote-form-chips" role="radiogroup" aria-label="마감">
            {chips.map((d) => (
              <button key={d.key} type="button" role="radio" aria-checked={deadline === d.key}
                className={`vote-chip${deadline === d.key ? ' is-on' : ''}`} onClick={() => setDeadline(d.key)}>
                {d.label}
              </button>
            ))}
          </div>
          {deadline === 'custom' && (
            <input className="input" type="datetime-local" aria-label="마감 날짜와 시간" value={custom}
              min={kstInput()} onChange={(e) => setCustom(e.target.value)} />
          )}
          <p className={`small ${pastDeadline || noDate ? 'hint bad' : 'muted'}`} style={{ margin: 0 }}>
            {noDate ? '마감 날짜와 시간을 골라 주세요.' : pastDeadline ? '마감 시간이 이미 지났어요. 다시 골라 주세요.' : deadlineText(closesAt, travel)}
          </p>
        </fieldset>

        {error && <p className="error-banner" role="alert">{error}</p>}
      </form>
    </Modal>
  )
}

function SettingSwitch({ label, hint, on, onChange }) {
  return (
    <div className="vote-form-setting">
      <span className="vote-form-setting-text">
        <b>{label}</b>
        <span className="muted small">{hint}</span>
      </span>
      <button type="button" role="switch" aria-checked={on} aria-label={label}
        className={`switch${on ? ' on' : ''}`} onClick={() => onChange(!on)}>
        <span className="switch-knob" />
      </button>
    </div>
  )
}
