import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { clockLabel, splitByDay } from '../calendar/calUtil.js'
import { MAX_CHECKLIST, POMO_REST, POMO_REST_MAX, POMO_WORK, POMO_WORK_MAX, cleanText, newId } from './dashboardLayout.js'
import {
  CHANGED, MAX_REMINDERS, addReminder, askNotifyPermission, finishDue, loadPomo, loadReminders, savePomo, saveReminders,
} from './timerStore.js'
import { todayKst, useNow } from './useNow.js'
import { SectionHead } from './widgets.jsx'
import { atLeast, useWidgetSize } from './widgetSize.js'

// ---------------------------------------------------------------- 집중 타이머 (뽀모도로) · 간단한 알림

/** 저장값 → 화면 상태. 남은 시간은 끝나는 시각에서 다시 계산해요 (새로고침해도 이어져요) */
function readPomo(id, workMs) {
  const today = todayKst()
  const raw = loadPomo(id)
  if (!raw) return { mode: 'work', running: false, endAt: null, leftMs: workMs, count: 0, date: today, done: false }
  const mode = raw.mode === 'rest' ? 'rest' : 'work'
  const count = raw.date === today && Number.isInteger(raw.count) && raw.count >= 0 ? raw.count : 0
  if (raw.running && Number.isFinite(raw.endAt)) {
    return { mode, running: true, endAt: raw.endAt, leftMs: Math.max(0, raw.endAt - Date.now()), count, date: today, done: false }
  }
  const leftMs = Number.isFinite(raw.leftMs) && raw.leftMs >= 0 ? raw.leftMs : workMs
  return { mode, running: false, endAt: null, leftMs, count, date: today, done: !!raw.done || !!raw.doneBanner }
}

/** 저장값이 바뀌면(이 탭의 다른 곳, 다른 탭) 다시 읽어요. reload 는 useCallback 으로 넘겨요 */
function useStoreSync(reload) {
  useEffect(() => {
    window.addEventListener(CHANGED, reload)
    window.addEventListener('storage', reload)
    return () => {
      window.removeEventListener(CHANGED, reload)
      window.removeEventListener('storage', reload)
    }
  }, [reload])
}

function formatClock(ms, round = Math.ceil) {
  const sec = Math.max(0, round(ms / 1000))
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  const s = sec % 60
  const mmss = `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
  return h ? `${h}:${mmss}` : mmss
}

const viewKey = (id) => `orbit.timerView.${id}`

/** 정해 둔 분 + "직접" 입력. 적은 값은 Enter 나 칸을 벗어날 때 저장해요 */
function MinutePicker({ label, value, presets, max, onPick, compact = false, extra = null }) {
  const isPreset = presets.includes(value)
  const [custom, setCustom] = useState(!isPreset)
  const [draft, setDraft] = useState(isPreset ? '' : String(value))
  const commit = () => {
    const n = Math.round(Number(draft))
    if (Number.isFinite(n) && n >= 1) {
      const v = Math.min(max, n)
      setDraft(String(v))
      if (v !== value) onPick(v)
    } else {
      setDraft(isPreset ? '' : String(value)) // 비우거나 잘못 적으면 원래 값으로
    }
  }
  return (
    <div className={`hd-min-pick${compact ? ' is-compact' : ''}`} role="group" aria-label={label}>
      {compact && <span className="hd-min-label">{label.replace(' 시간', '')}</span>}
      <div className="hd-chip-list">
        {presets.map((m) => (
          <button key={m} type="button" aria-pressed={!custom && value === m} className={`hd-chip${!custom && value === m ? ' is-on' : ''}`}
            onClick={() => { setCustom(false); setDraft(''); onPick(m) }}>{m}분</button>
        ))}
        <button type="button" aria-pressed={custom} className={`hd-chip${custom ? ' is-on' : ''}`}
          onClick={() => { setCustom(true); setDraft(String(value)) }}>직접</button>
      </div>
      {custom && (
        <label className="hd-min-input">
          <input type="number" min={1} max={max} step={1} inputMode="numeric" value={draft} aria-label={`${label} (분, 1~${max})`}
            onChange={(e) => setDraft(e.target.value)} onBlur={commit}
            onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); commit() } }} />
          <span className="muted small">{compact ? '분' : `분 (1~${max})`}</span>
        </label>
      )}
      {extra}
    </div>
  )
}

/** 타이머 시간 설정. 편집 사이드바와 위젯 안 설정에서 같이 써요. compact 는 위젯 안에서 쓰는 짧은 모양 */
export function TimerSettings({ cfg, onCfg, compact = false }) {
  if (compact) {
    return (
      <div className="hd-timer-settings is-compact">
        <MinutePicker compact label="집중 시간" value={cfg.work} presets={POMO_WORK} max={POMO_WORK_MAX} onPick={(work) => onCfg({ work })} />
        {/* 알림음은 휴식 줄 끝(분 오른쪽)에 붙여서 한 줄을 아껴요 */}
        <MinutePicker compact label="휴식 시간" value={cfg.rest} presets={POMO_REST} max={POMO_REST_MAX} onPick={(rest) => onCfg({ rest })}
          extra={(
            <label className="hd-check hd-min-sound">
              <input type="checkbox" checked={cfg.sound} onChange={(e) => onCfg({ sound: e.target.checked })} />
              알림음
            </label>
          )} />
      </div>
    )
  }
  return (
    <div className="hd-timer-settings">
      <h3>집중 시간</h3>
      <MinutePicker label="집중 시간" value={cfg.work} presets={POMO_WORK} max={POMO_WORK_MAX} onPick={(work) => onCfg({ work })} />
      <h3>휴식 시간</h3>
      <MinutePicker label="휴식 시간" value={cfg.rest} presets={POMO_REST} max={POMO_REST_MAX} onPick={(rest) => onCfg({ rest })} />
      <label className="hd-check">
        <input type="checkbox" checked={cfg.sound} onChange={(e) => onCfg({ sound: e.target.checked })} />
        끝날 때 알림음
      </label>
      <p className="hd-side-hint small">돌고 있는 타이머는 그대로 두고, 멈춘 뒤나 다음 회차부터 바뀐 시간으로 해요. 끝나면 화면 오른쪽 아래에 알려 주고, 브라우저 알림을 허락하면 다른 탭을 보고 있어도 알려요.</p>
    </div>
  )
}

export function PomodoroWidget({ widget, onCfg, editing }) {
  const [view, setView] = useState(() => {
    try {
      return localStorage.getItem(viewKey(widget.id)) === 'remind' ? 'remind' : 'timer'
    } catch {
      return 'timer'
    }
  })
  const [reminders, setReminders] = useState(() => loadReminders(widget.id))
  useStoreSync(useCallback(() => setReminders(loadReminders(widget.id)), [widget.id]))
  const pick = (next) => {
    setView(next)
    try {
      localStorage.setItem(viewKey(widget.id), next)
    } catch {
      // 저장이 막혀도 지금은 바뀌어요
    }
  }

  // 집중 · 알림 탭이 제목을 대신해요 (따로 "집중 타이머" · "알림" 제목을 두지 않아요)
  const tabs = (
      <div className="hd-pomo-views" role="tablist" aria-label="타이머 종류">
        <button type="button" role="tab" aria-selected={view === 'timer'} className={view === 'timer' ? 'is-on' : ''} onClick={() => pick('timer')}>
          <Icon name="timer" size={13} /> 집중
        </button>
        <button type="button" role="tab" aria-selected={view === 'remind'} className={view === 'remind' ? 'is-on' : ''} onClick={() => pick('remind')}>
          <Icon name="bell" size={13} /> 알림{reminders.length > 0 && <span className="num hd-pomo-views-count">{reminders.length}</span>}
        </button>
      </div>
  )

  return (
    <section className={`sheet hd-pomo${view === 'remind' ? ' is-remind' : ''}`}>
      {/* 편집 중에도 톱니바퀴는 그대로 보여요 (편집 중에는 위젯 안을 누를 수 없어서 사이드바에서 바꿔요) */}
      {view === 'timer'
        ? <FocusTimer widget={widget} onCfg={onCfg} editing={editing} tabs={tabs} />
        : <Reminders widgetId={widget.id} list={reminders} sound={widget.cfg.sound} tabs={tabs} />}
    </section>
  )
}

function FocusTimer({ widget, onCfg, editing, tabs }) {
  const { tier } = useWidgetSize()
  const [setting, setSetting] = useState(false) // 위젯 안에서 시간 바꾸기
  // 설정을 열 때 타이머 본문 높이를 재 두고, 설정 상자를 같은 높이로 맞춰서 위젯 크기가 바뀌지 않게 해요
  const bodyRef = useRef(null)
  const [bodyH, setBodyH] = useState(null)
  const toggleSetting = () => {
    if (!setting) setBodyH(bodyRef.current?.getBoundingClientRect().height ?? null)
    setSetting(!setting)
  }
  const { work, rest, sound } = widget.cfg
  const workMs = work * 60 * 1000
  const restMs = rest * 60 * 1000

  const [state, setState] = useState(() => readPomo(widget.id, workMs))
  useStoreSync(useCallback(() => setState(readPomo(widget.id, workMs)), [widget.id, workMs]))
  const prevDur = useRef({ workMs, restMs })

  // 상태를 바꾸면 바로 저장해요 (저장하면 CHANGED 로 다시 읽어요)
  const commit = (next) => {
    setState(next)
    savePomo(widget.id, { ...next, sound })
  }

  // 설정에서 집중/휴식 분을 바꾸면 정지 상태일 때 바로 반영해요
  useEffect(() => {
    const prev = prevDur.current
    prevDur.current = { workMs, restMs }
    if (prev.workMs === workMs && prev.restMs === restMs) return
    const cur = readPomo(widget.id, workMs)
    if (cur.running) return
    // 저장하면 CHANGED 로 화면도 다시 읽어요
    savePomo(widget.id, { ...cur, leftMs: cur.mode === 'work' ? workMs : restMs, done: false, sound })
  }, [widget.id, workMs, restMs, sound])

  // 알림음 설정을 바꾸면 돌고 있는 타이머에도 반영해요
  useEffect(() => {
    const raw = loadPomo(widget.id)
    if (raw && raw.sound !== sound) savePomo(widget.id, { ...raw, sound })
  }, [widget.id, sound])

  useEffect(() => {
    if (!state.running || !state.endAt) return undefined
    const tick = () => {
      const left = state.endAt - Date.now()
      // 0이 되면 저장소에서 완료 처리하고 알려요 (앱 어디서나 같은 함수라 한 번만 알려요)
      if (left <= 0) finishDue()
      else setState((cur) => (cur.running ? { ...cur, leftMs: left } : cur))
    }
    const id = setInterval(tick, 250)
    return () => clearInterval(id)
  }, [state.running, state.endAt])

  const totalMs = state.mode === 'work' ? workMs : restMs
  const progress = Math.min(1, Math.max(0, 1 - state.leftMs / Math.max(1, totalMs)))
  const active = state.running || (state.leftMs < totalMs && state.leftMs > 0)

  const toggle = () => {
    const day = todayKst()
    const count = state.date === day ? state.count : 0
    if (state.running) {
      commit({ ...state, running: false, endAt: null, leftMs: Math.max(0, (state.endAt ?? Date.now()) - Date.now()), count, date: day })
      return
    }
    askNotifyPermission()
    // 끝난 직후 다시 누르면 다음 단계(집중 ↔ 휴식)로 자연스럽게 시작해요
    const finished = state.done || state.leftMs <= 0
    const nextMode = finished ? (state.mode === 'work' ? 'rest' : 'work') : state.mode
    const dur = finished ? (nextMode === 'work' ? workMs : restMs) : state.leftMs
    commit({ mode: nextMode, running: true, endAt: Date.now() + dur, leftMs: dur, count, date: day, done: false })
  }

  const switchMode = (nextMode) => commit({
    ...state, mode: nextMode, running: false, endAt: null, leftMs: nextMode === 'work' ? workMs : restMs, done: false,
  })
  const reset = () => switchMode(state.mode)

  const isRest = state.mode === 'rest'
  const wide = atLeast(tier, 'm')
  const xs = tier === 'xs'
  const radius = wide ? 46 : 38
  const stroke = 4.5
  const box = (radius + stroke) * 2
  const circ = 2 * Math.PI * radius
  const dashOffset = circ * (1 - progress)
  const cyclePos = state.count % 4

  const badge = state.done
    ? <span className={`pill ${isRest ? 'accent' : 'good'}`}>{isRest ? '휴식 끝' : '집중 완료'}</span>
    : active
      ? <span className={`pill ${isRest ? 'good' : 'accent'}`}>{isRest ? '휴식' : '집중'}</span>
      : null

  const modeToggle = (
    <div className="hd-pomo-modes" role="radiogroup" aria-label="타이머 모드">
      <button type="button" role="radio" aria-checked={!isRest} className={!isRest ? 'is-on' : ''} onClick={() => switchMode('work')}>
        집중 {work}분
      </button>
      <button type="button" role="radio" aria-checked={isRest} className={isRest ? 'is-on is-rest' : ''} onClick={() => switchMode('rest')}>
        휴식 {rest}분
      </button>
    </div>
  )

  return (
    <div className={`hd-pomo-pane${isRest ? ' is-rest' : ''}${state.running ? ' is-running' : ''}`}>
      <div className="hd-pomo-top">
        {tabs}
        <span className="hd-pomo-top-side">
          {!xs && badge}
          {!xs && !wide && !setting && (
            <button type="button" className="link-button small" onClick={() => switchMode(isRest ? 'work' : 'rest')}>
              {isRest ? `집중 ${work}분` : `휴식 ${rest}분`}
            </button>
          )}
          {/* 대시보드 편집을 열지 않고도 위젯에서 바로 시간을 바꿔요 */}
          {onCfg && (
            <button type="button" className={`icon-btn hd-pomo-set${setting && !editing ? ' is-on' : ''}`} aria-expanded={setting && !editing}
              aria-label="타이머 시간 설정" title="시간 설정" onClick={toggleSetting}>
              <Icon name="settings" size={14} />
            </button>
          )}
        </span>
      </div>

      {setting && onCfg && !editing ? (
        <div className="hd-pomo-settings" style={bodyH ? { minHeight: bodyH } : undefined}>
          {/* 닫기는 톱니바퀴를 한 번 더 눌러요 */}
          <TimerSettings compact cfg={widget.cfg} onCfg={onCfg} />
        </div>
      ) : xs ? (
        <div className="hd-pomo-xs" ref={bodyRef}>
          <div className="hd-pomo-xs-row">
            <strong className="hd-pomo-time num">{formatClock(state.leftMs)}</strong>
            <span className="hd-pomo-btns">
              <button type="button" className={`btn btn-sm ${state.running ? 'btn-secondary' : 'btn-primary'}`}
                aria-label={state.running ? '일시정지' : '시작'} onClick={toggle}>
                <Icon name={state.running ? 'pause' : 'play'} size={13} />
              </button>
              <button type="button" className="icon-btn" aria-label="초기화" onClick={reset}>
                <Icon name="restore" size={14} />
              </button>
            </span>
          </div>
          <div className="hd-bar" aria-hidden="true">
            <span className={isRest ? 'is-good' : 'is-accent'} style={{ width: `${Math.round(progress * 100)}%` }} />
          </div>
        </div>
      ) : (
        <div className={`hd-pomo-body${wide ? ' is-wide' : ''}`} ref={bodyRef}>
          <div className="hd-pomo-ring" style={{ width: box, height: box }}>
            <svg width={box} height={box} viewBox={`0 0 ${box} ${box}`} aria-hidden="true">
              <circle className="hd-pomo-track" cx={box / 2} cy={box / 2} r={radius} strokeWidth={stroke} />
              <circle
                className={`hd-pomo-arc${isRest ? ' is-rest' : ''}`}
                cx={box / 2} cy={box / 2} r={radius} strokeWidth={stroke}
                strokeDasharray={circ} strokeDashoffset={dashOffset}
              />
            </svg>
            <div className="hd-pomo-center">
              <strong className="hd-pomo-time num">{formatClock(state.leftMs)}</strong>
              <span className="hd-pomo-sub muted">{isRest ? '휴식' : '집중'}</span>
            </div>
          </div>

          <div className="hd-pomo-side">
            {wide && modeToggle}
            <div className="hd-pomo-actions">
              <button type="button" className={`btn btn-sm ${state.running ? 'btn-secondary' : 'btn-primary'}`} onClick={toggle}>
                <Icon name={state.running ? 'pause' : 'play'} size={13} />
                {state.running ? '일시정지' : state.done ? (isRest ? '다시 집중' : '휴식 시작') : active ? '계속' : '시작'}
              </button>
              <button type="button" className="icon-btn" aria-label="초기화" title="초기화" onClick={reset}>
                <Icon name="restore" size={14} />
              </button>
            </div>
            <div className="hd-pomo-dots" title={`오늘 집중 ${state.count}회 완료 (4회 = 1세트)`}>
              {[0, 1, 2, 3].map((i) => (
                <i key={i} className={i < (state.count > 0 && cyclePos === 0 ? 4 : cyclePos) ? 'is-on' : ''} aria-hidden="true" />
              ))}
              <small className="muted num">오늘 {state.count}회</small>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}

const QUICK_MINUTES = [5, 10, 30, 60]
const minuteLabel = (m) => (m >= 60 && m % 60 === 0 ? `${m / 60}시간` : `${m}분`)

/** "N분 뒤 알려 줘": 적은 글(선택)과 시간을 고르면 그때 소리·앱 안 알림·브라우저 알림으로 알려요 */
function Reminders({ widgetId, list, sound, tabs }) {
  const { tier } = useWidgetSize()
  const now = useNow(list.length > 0)
  const [text, setText] = useState('')
  const [custom, setCustom] = useState('')
  const full = list.length >= MAX_REMINDERS
  const sorted = [...list].sort((a, b) => a.endAt - b.endAt)
  const xs = tier === 'xs'

  const add = (minutes) => {
    const m = Math.round(Number(minutes))
    if (!Number.isFinite(m) || m < 1 || m > 24 * 60 || full) return
    askNotifyPermission()
    addReminder(widgetId, { text: cleanText(text.trim(), 80), minutes: m, sound: sound !== false })
    setText('')
    setCustom('')
  }
  const cancel = (id) => saveReminders(widgetId, loadReminders(widgetId).filter((r) => r.id !== id))
  const at = (r) => new Date(r.endAt).toLocaleTimeString('ko-KR', { hour: 'numeric', minute: '2-digit' })

  return (
    <div className="hd-remind">
      <div className="hd-pomo-top">{tabs}</div>
      {sorted.length > 0 && (
        <ul className="hd-remind-list">
          {sorted.slice(0, xs ? 2 : 5).map((r) => (
            <li key={r.id}>
              <Icon name="bell" size={13} className="hd-remind-icon" />
              <span className="hd-remind-text">{r.text || '알림'}</span>
              <span className="hd-remind-left num" title={`${at(r)}에 알려요`}>{formatClock(r.endAt - now, Math.floor)}</span>
              <button type="button" className="icon-btn" aria-label={`${r.text || '알림'} 취소`} title="취소" onClick={() => cancel(r.id)}>
                <Icon name="close" size={12} />
              </button>
            </li>
          ))}
          {sorted.length > (xs ? 2 : 5) && <li className="muted small">+{sorted.length - (xs ? 2 : 5)}개 더</li>}
        </ul>
      )}
      {full ? (
        <p className="muted small" style={{ margin: 0 }}>알림은 {MAX_REMINDERS}개까지 걸어 둘 수 있어요.</p>
      ) : (
        <form className="hd-remind-form" onSubmit={(e) => { e.preventDefault(); add(custom) }}>
          {/* 위젯이 작아도 알림 내용 칸은 남겨요 */}
          <input value={text} maxLength={80} placeholder={xs ? '알림 내용 (선택)' : '무엇을 알려 줄까요? (선택)'} aria-label="알림 내용"
            onChange={(e) => setText(e.target.value)} />
          <div className="hd-remind-quick">
            {QUICK_MINUTES.slice(0, xs ? 3 : 4).map((m) => (
              <button key={m} type="button" className="hd-chip" onClick={() => add(m)}>{minuteLabel(m)} 뒤</button>
            ))}
            {!xs && (
              <span className="hd-remind-custom">
                <input type="number" min={1} max={1440} inputMode="numeric" value={custom} placeholder="분" aria-label="직접 정한 분"
                  onChange={(e) => setCustom(e.target.value)} />
                <button type="submit" className="btn btn-secondary btn-sm" disabled={!custom}>추가</button>
              </span>
            )}
          </div>
        </form>
      )}
    </div>
  )
}

// ---------------------------------------------------------------- 개인 체크리스트

export function ChecklistWidget({ widget, onCfg }) {
  const { tier } = useWidgetSize()
  const { title, items, hideDone } = widget.cfg
  const [draft, setDraft] = useState('')
  const doneCount = items.filter((it) => it.done).length
  const total = items.length
  const shown = hideDone ? items.filter((it) => !it.done) : items
  const pct = total ? Math.round((doneCount / total) * 100) : 0
  const full = total >= MAX_CHECKLIST

  const add = (e) => {
    e.preventDefault()
    const text = cleanText(draft.trim(), 120)
    if (!text || full) return
    onCfg({ items: [...items, { id: newId(), text, done: false }] })
    setDraft('')
  }
  const toggleItem = (id) => onCfg({ items: items.map((it) => (it.id === id ? { ...it, done: !it.done } : it)) })
  const removeItem = (id) => onCfg({ items: items.filter((it) => it.id !== id) })
  const clearDone = () => onCfg({ items: items.filter((it) => !it.done) })

  return (
    <section className="sheet hd-chk">
      <SectionHead
        title={title || '체크리스트'}
        count={total > 0 ? `${doneCount}/${total}` : null}
        badge={total > 0 && doneCount === total ? <span className="pill good">모두 완료</span> : null}
        tools={doneCount > 0 ? (
          <button type="button" className="link-button small" onClick={clearDone}>완료 지우기</button>
        ) : null}
      />

      {total > 0 && (
        <div className="hd-chk-bar" aria-hidden="true">
          <span className={doneCount === total ? 'is-good' : ''} style={{ width: `${pct}%` }} />
        </div>
      )}

      {shown.length > 0 ? (
        <ul className="hd-chk-list">
          {shown.map((it) => (
            <li key={it.id} className={it.done ? 'is-done' : ''}>
              <button
                type="button"
                role="checkbox"
                aria-checked={it.done}
                className="hd-chk-row"
                onClick={() => toggleItem(it.id)}
              >
                <span className="hd-chk-box" aria-hidden="true">
                  {it.done && <Icon name="check" size={11} filled />}
                </span>
                <span className="hd-chk-text">{it.text}</span>
              </button>
              <button
                type="button"
                className="icon-btn hd-chk-del"
                aria-label={`${it.text} 삭제`}
                onClick={() => removeItem(it.id)}
              >
                <Icon name="close" size={12} />
              </button>
            </li>
          ))}
        </ul>
      ) : total > 0 && hideDone ? (
        <p className="hd-empty-inline"><Icon name="checkCircle" size={15} /> 남은 항목이 없어요</p>
      ) : null}

      <form className="hd-chk-form" onSubmit={add}>
        <input
          value={draft}
          maxLength={120}
          disabled={full}
          placeholder={full ? `최대 ${MAX_CHECKLIST}개까지 적을 수 있어요` : '할 일 적고 Enter'}
          aria-label="체크리스트 항목 추가"
          onChange={(e) => setDraft(e.target.value)}
        />
        {tier !== 'xs' && (
          <button type="submit" className="icon-btn hd-chk-add" disabled={full || !draft.trim()} aria-label="추가" title="추가">
            <Icon name="plus" size={15} />
          </button>
        )}
      </form>
    </section>
  )
}

// ---------------------------------------------------------------- 미니 월간 캘린더

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

const toKstDateKey = (iso) => {
  if (!iso) return null
  const s = String(iso)
  if (/^\d{4}-\d{2}-\d{2}$/.test(s)) return s
  const d = new Date(s)
  if (Number.isNaN(d.getTime())) return null
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' }).format(d)
}

const formatDayHeading = (ymd) => {
  const [y, m, d] = ymd.split('-').map(Number)
  const wd = WEEKDAYS[new Date(y, m - 1, d).getDay()]
  return `${m}월 ${d}일 (${wd})`
}

function buildMonthCells(year, month) {
  const firstDow = new Date(year, month - 1, 1).getDay()
  const daysInMonth = new Date(year, month, 0).getDate()
  const prevDays = new Date(year, month - 1, 0).getDate()
  const cells = []
  const pad = (n) => String(n).padStart(2, '0')
  const ym = (y, m) => {
    const dt = new Date(y, m - 1, 1)
    return [dt.getFullYear(), dt.getMonth() + 1]
  }
  const [py, pm] = ym(year, month - 1)
  const [ny, nm] = ym(year, month + 1)

  for (let i = firstDow - 1; i >= 0; i--) {
    const day = prevDays - i
    cells.push({ key: `${py}-${pad(pm)}-${pad(day)}`, day, out: true })
  }
  for (let day = 1; day <= daysInMonth; day++) {
    cells.push({ key: `${year}-${pad(month)}-${pad(day)}`, day, out: false })
  }
  const rest = (7 - (cells.length % 7)) % 7
  for (let day = 1; day <= rest; day++) {
    cells.push({ key: `${ny}-${pad(nm)}-${pad(day)}`, day, out: true })
  }
  return cells
}

export function MiniCalendarWidget({ cfg, teamId, overview, board }) {
  const { tier } = useWidgetSize()
  const today = todayKst(useNow())
  const [ty, tm] = today.split('-').map(Number)
  const [view, setView] = useState({ year: ty, month: tm })
  const [picked, setPicked] = useState(today)
  const cells = useMemo(() => buildMonthCells(view.year, view.month), [view.year, view.month])

  // 보고 있는 달의 일정·회의. 개요의 '다가오는 일정' 은 30일 안 5건뿐이라 쓰지 않아요
  const [events, setEvents] = useState([])
  const [eventsError, setEventsError] = useState('')
  const [tick, setTick] = useState(0)
  const range = `from=${cells[0].key}&to=${cells[cells.length - 1].key}`
  useEffect(() => {
    if (!cfg.showEvents) return undefined
    let alive = true
    api(`/api/teams/${teamId}/calendar?${range}`)
      .then((list) => {
        if (!alive) return
        setEvents(list)
        setEventsError('')
      })
      .catch((e) => alive && setEventsError(e.message))
    return () => { alive = false }
  }, [cfg.showEvents, teamId, range, tick])
  useEffect(() => {
    // AI 비서가 일정을 만들거나 지우면 다시 받아요
    const onChanged = (e) => { if (String(e.detail?.teamId) === String(teamId)) setTick((n) => n + 1) }
    window.addEventListener('orbit:calendar-changed', onChanged)
    return () => window.removeEventListener('orbit:calendar-changed', onChanged)
  }, [teamId])

  const byDate = useMemo(() => {
    const map = new Map()
    const push = (dateKey, entry) => {
      if (!dateKey) return
      if (!map.has(dateKey)) map.set(dateKey, [])
      map.get(dateKey).push(entry)
    }

    if (cfg.showTasks && board?.tasks) {
      for (const t of board.tasks) {
        const key = toKstDateKey(t.dueDate)
        if (!key) continue
        const overdue = !t.done && t.overdue
        push(key, {
          id: `t-${t.id}`,
          kind: 'task',
          tone: t.done ? 'good' : overdue ? 'bad' : 'muted',
          tag: t.done ? '완료' : `#${t.number}`,
          title: t.title,
          done: t.done,
          to: `/teams/${teamId}/board?task=${t.id}`,
        })
      }
    }
    if (cfg.showEvents) {
      for (const ev of events) {
        const meeting = ev.source === 'MEETING'
        // 여러 날 일정은 걸친 날마다 보여요
        splitByDay(ev).forEach((part, i) => push(part.key, {
          id: `e-${ev.source}-${ev.id}-${part.key}`,
          kind: meeting ? 'meeting' : 'event',
          tone: 'accent',
          tag: part.allDay ? '종일' : i > 0 ? '계속' : meeting ? '회의' : clockLabel(part.start, true),
          title: ev.title,
          done: false,
          to: `/teams/${teamId}/calendar`,
        }))
      }
    }
    if (overview?.team?.finalDeadline) {
      const key = toKstDateKey(overview.team.finalDeadline)
      push(key, {
        id: 'final-deadline',
        kind: 'deadline',
        tone: 'bad',
        tag: '마감',
        title: '팀 최종 마감일',
        done: false,
        to: `/teams/${teamId}/board`,
      })
    }
    return map
  }, [cfg.showTasks, cfg.showEvents, board?.tasks, events, overview?.team?.finalDeadline, teamId])

  const dayItems = byDate.get(picked) ?? []
  const isThisMonth = view.year === ty && view.month === tm
  const wide = atLeast(tier, 'm')
  const xs = tier === 'xs'

  const shift = (delta) => {
    const dt = new Date(view.year, view.month - 1 + delta, 1)
    const [year, month] = [dt.getFullYear(), dt.getMonth() + 1]
    setView({ year, month })
    // 아래 목록도 넘긴 달로 (이번 달이면 오늘, 아니면 1일)
    setPicked(year === ty && month === tm ? today : `${year}-${String(month).padStart(2, '0')}-01`)
  }
  const goToday = () => {
    setView({ year: ty, month: tm })
    setPicked(today)
  }

  return (
    <section className="sheet hd-mcal">
      <SectionHead
        title={`${view.year}년 ${view.month}월`}
        meta={!isThisMonth ? (
          <button type="button" className="link-button small" onClick={goToday}>오늘</button>
        ) : null}
        tools={(
          <>
            <button type="button" className="icon-btn hd-mcal-nav" aria-label="이전 달" onClick={() => shift(-1)}>
              <Icon name="chevronLeft" size={14} />
            </button>
            <button type="button" className="icon-btn hd-mcal-nav" aria-label="다음 달" onClick={() => shift(1)}>
              <Icon name="chevron" size={14} />
            </button>
            {!xs && <Link className="hd-more-link" to={`/teams/${teamId}/calendar`}>캘린더 <Icon name="chevron" size={14} /></Link>}
          </>
        )}
      />

      <div className={`hd-mcal-body${wide ? ' is-wide' : ''}`}>
        <div className="hd-mcal-grid-wrap">
          <div className="hd-mcal-dow" aria-hidden="true">
            {WEEKDAYS.map((w, i) => <span key={w} className={i === 0 ? 'is-sun' : i === 6 ? 'is-sat' : ''}>{w}</span>)}
          </div>
          <div className="hd-mcal-grid" role="grid" aria-label={`${view.year}년 ${view.month}월 달력`}>
            {cells.map((c, idx) => {
              const items = byDate.get(c.key)
              const tones = items ? [...new Set(items.map((x) => x.tone))].slice(0, 3) : []
              const dow = idx % 7
              const isToday = c.key === today
              const isPicked = c.key === picked
              return (
                <button
                  key={c.key}
                  type="button"
                  className={`hd-mcal-cell${c.out ? ' is-out' : ''}${isToday ? ' is-today' : ''}${isPicked ? ' is-picked' : ''}${dow === 0 ? ' is-sun' : dow === 6 ? ' is-sat' : ''}`}
                  aria-pressed={isPicked}
                  aria-label={`${c.key}${items ? `, 일정 ${items.length}개` : ''}`}
                  onClick={() => {
                    setPicked(c.key)
                    if (c.out) {
                      const [cy, cm] = c.key.split('-').map(Number)
                      setView({ year: cy, month: cm })
                    }
                  }}
                >
                  <span className="hd-mcal-num num">{c.day}</span>
                  <span className="hd-mcal-dots" aria-hidden="true">
                    {tones.map((t) => <i key={t} className={`is-${t}`} />)}
                  </span>
                </button>
              )
            })}
          </div>
        </div>

        {!xs && (
          <div className="hd-mcal-agenda">
            <div className="hd-mcal-agenda-head">
              <b>{formatDayHeading(picked)}</b>
              {picked === today && <span className="pill accent">오늘</span>}
              {dayItems.length > 0 && <span className="muted num">{dayItems.length}</span>}
            </div>
            {eventsError && (
              <p className="muted small hd-mcal-empty">
                일정을 불러오지 못했어요.{' '}
                <button type="button" className="link-button" onClick={() => setTick((n) => n + 1)}>다시 시도</button>
              </p>
            )}
            {dayItems.length === 0 ? !eventsError && (
              <p className="muted small hd-mcal-empty">일정·마감이 없어요.</p>
            ) : (
              <ul className="hd-mcal-list">
                {dayItems.slice(0, wide ? 6 : 4).map((it) => (
                  <li key={it.id} className={it.done ? 'is-done' : ''}>
                    <Link to={it.to}>
                      <i className={`hd-mcal-bullet is-${it.tone}`} aria-hidden="true" />
                      <span className="hd-mcal-item-title">{it.title}</span>
                      <span className="hd-mcal-item-tag mono">{it.tag}</span>
                    </Link>
                  </li>
                ))}
                {dayItems.length > (wide ? 6 : 4) && (
                  <li className="hd-mcal-more">
                    <Link to={`/teams/${teamId}/calendar`}>+{dayItems.length - (wide ? 6 : 4)}개 더 보기</Link>
                  </li>
                )}
              </ul>
            )}
          </div>
        )}
      </div>
    </section>
  )
}
