import { getLoginUser } from '../../auth.js'
import { todayKst } from './useNow.js'

/**
 * 대시보드 타이머 위젯의 저장소와 알림.
 * 남은 시간은 localStorage 에 "끝나는 시각(endAt)"으로 적어 둬서, 다른 화면으로 가거나 새로고침해도 이어져요.
 * 끝났는지는 위젯(보일 때)과 TimerWatcher(앱 어디서나) 가 같은 finishDue() 로 확인해요. 먼저 본 쪽이 한 번만 알려요.
 *   orbit.pomo.u<회원 id>.<위젯 id>   = { mode, running, endAt, leftMs, count, date, done, sound }
 *   orbit.remind.u<회원 id>.<위젯 id> = [{ id, text, endAt, sound }]
 * 한 브라우저를 여럿이 써도 남의 타이머가 울리지 않게 지금 로그인한 사람 것만 봐요.
 * 회원 id 가 없는 옛 값은 그 위젯이 내 대시보드에 보일 때만 내 것으로 옮겨요 (위젯 id 는 사람마다 달라요).
 */

const POMO = 'orbit.pomo.'
const REMIND = 'orbit.remind.'
/** 지금 로그인한 사람의 저장 이름 앞부분. 로그인하지 않았으면 null */
const mine = (kind) => {
  const id = getLoginUser()?.id
  return id == null ? null : `${kind}u${id}.`
}
export const MAX_REMINDERS = 10
export const CHANGED = 'orbit:timers-changed' // 저장값이 바뀌면 (같은 탭)
export const ALERT = 'orbit:timer-alert' // 앱 안 알림을 띄울 때

const read = (key) => {
  try {
    return JSON.parse(localStorage.getItem(key) || 'null')
  } catch {
    return null
  }
}
const write = (key, value) => {
  try {
    if (value == null) localStorage.removeItem(key)
    else localStorage.setItem(key, JSON.stringify(value))
  } catch {
    // 저장이 막힌 환경에서도 지금 화면에서는 동작해요
  }
}
/** 이 위젯의 저장 이름. 옛 값이 있으면 옮겨 와요. 로그인하지 않았으면 null */
function keyOf(kind, widgetId) {
  const prefix = mine(kind)
  if (!prefix) return null
  const key = prefix + widgetId
  try {
    const old = localStorage.getItem(kind + widgetId)
    if (old !== null) {
      if (localStorage.getItem(key) === null) localStorage.setItem(key, old)
      localStorage.removeItem(kind + widgetId)
    }
  } catch {
    // 저장이 막힌 환경
  }
  return key
}
const changed = () => window.dispatchEvent(new Event(CHANGED))

// ---------------------------------------------------------------- 집중 타이머

export function loadPomo(id) {
  const key = keyOf(POMO, id)
  const raw = key && read(key)
  return raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : null
}

export function savePomo(id, st) {
  const key = keyOf(POMO, id)
  if (!key) return
  write(key, {
    mode: st.mode, running: st.running, endAt: st.endAt, leftMs: st.leftMs, count: st.count, date: st.date, done: !!st.done, sound: st.sound !== false,
  })
  changed()
}

/** 끝난 집중/휴식을 완료 상태로 바꾼 값 */
function completed(raw) {
  const today = todayKst()
  const base = raw.date === today && Number.isInteger(raw.count) && raw.count >= 0 ? raw.count : 0
  // 어제 끝난 집중을 오늘 열었으면 오늘 횟수에 세지 않아요
  const endedToday = !Number.isFinite(raw.endAt) || todayKst(raw.endAt) === today
  return { ...raw, running: false, endAt: null, leftMs: 0, count: raw.mode === 'work' && endedToday ? base + 1 : base, date: today, done: true }
}

// ---------------------------------------------------------------- 간단한 알림 (N분 뒤)

const readReminders = (key) => {
  const raw = key && read(key)
  return Array.isArray(raw)
    ? raw.filter((r) => r && typeof r.id === 'string' && Number.isFinite(r.endAt)).map((r) => ({ ...r, text: String(r.text ?? '').slice(0, 80) }))
    : []
}

export const loadReminders = (id) => readReminders(keyOf(REMIND, id))

export function saveReminders(id, list) {
  const key = keyOf(REMIND, id)
  if (!key) return
  write(key, list.length ? list.slice(0, MAX_REMINDERS) : null)
  changed()
}

/** 지금부터 minutes 분 뒤에 알려 줄 항목을 더해요 */
export function addReminder(id, { text, minutes, sound }) {
  const item = { id: Math.random().toString(36).slice(2, 10), text, endAt: Date.now() + minutes * 60000, sound }
  saveReminders(id, [...loadReminders(id), item])
}

// ---------------------------------------------------------------- 끝났는지 확인

/** 지금 로그인한 사람의 타이머를 모두 보고, 끝난 것이 있으면 완료로 바꾸고 알려요. 바꾼 게 있으면 true */
export function finishDue(now = Date.now()) {
  let any = false
  let keys = []
  const pomo = mine(POMO)
  const remind = mine(REMIND)
  if (!pomo) return false
  try {
    keys = Object.keys(localStorage).filter((k) => k.startsWith(pomo) || k.startsWith(remind))
  } catch {
    return false
  }
  for (const key of keys) {
    if (key.startsWith(pomo)) {
      const raw = read(key)
      if (!raw?.running || !Number.isFinite(raw.endAt) || raw.endAt > now) continue
      const next = completed(raw)
      write(key, next)
      any = true
      const rest = raw.mode === 'rest'
      notify({
        title: rest ? '휴식이 끝났어요' : '집중 시간이 끝났어요',
        body: rest ? '다시 집중해 볼까요?' : `오늘 ${next.count}회째 집중을 마쳤어요. 잠깐 쉬어 가요.`,
        sound: raw.sound !== false,
      })
    } else {
      const list = readReminders(key)
      const due = list.filter((r) => r.endAt <= now)
      if (!due.length) continue
      write(key, list.length > due.length ? list.filter((r) => r.endAt > now) : null)
      any = true
      for (const r of due) notify({ title: '알림', body: r.text || '정해 둔 시간이 됐어요', sound: r.sound !== false })
    }
  }
  if (any) changed()
  return any
}

// ---------------------------------------------------------------- 알리기: 소리 · 브라우저 알림 · 앱 안 알림

export function playChime() {
  try {
    const Ctx = window.AudioContext || window.webkitAudioContext
    if (!Ctx) return
    const ctx = new Ctx()
    const now = ctx.currentTime
    ;[523.25, 659.25, 783.99].forEach((freq, i) => {
      const osc = ctx.createOscillator()
      const gain = ctx.createGain()
      osc.type = 'sine'
      osc.frequency.setValueAtTime(freq, now + i * 0.16)
      gain.gain.setValueAtTime(0.001, now + i * 0.16)
      gain.gain.exponentialRampToValueAtTime(0.08, now + i * 0.16 + 0.02)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + i * 0.16 + 0.45)
      osc.connect(gain).connect(ctx.destination)
      osc.start(now + i * 0.16)
      osc.stop(now + i * 0.16 + 0.46)
    })
    setTimeout(() => ctx.close().catch(() => {}), 1100)
  } catch {
    // 브라우저 자동 재생 정책으로 막히면 조용히 넘어가요
  }
}

const canNotify = () => typeof window !== 'undefined' && 'Notification' in window

/** 타이머를 시작하거나 알림을 만들 때(사용자가 누를 때) 한 번만 브라우저 알림 권한을 물어요 */
export function askNotifyPermission() {
  if (!canNotify() || Notification.permission !== 'default') return
  try {
    Notification.requestPermission().catch(() => {})
  } catch {
    // 옛 브라우저는 콜백 방식이라 무시해요
  }
}

function notify({ title, body, sound }) {
  if (sound) playChime()
  // 앱 안 알림은 항상, 브라우저 알림은 허락받았고 이 탭을 안 보고 있을 때만
  window.dispatchEvent(new CustomEvent(ALERT, { detail: { title, body } }))
  if (canNotify() && Notification.permission === 'granted' && document.visibilityState === 'hidden') {
    try {
      const n = new Notification(title, { body, tag: 'orbit-timer', icon: '/orbit.svg' })
      n.onclick = () => { window.focus(); n.close() }
    } catch {
      // 모바일 크롬처럼 new Notification 을 못 쓰는 곳은 앱 안 알림만 남아요
    }
  }
}
