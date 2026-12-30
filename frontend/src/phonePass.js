import { del, get, post } from './api.js'
import { kstParts } from './format.js'

// 등록한 휴대폰 (허용된 와이파이에서 등록하면 밖에서도 열려요)
const path = '/api/phone-pass'
const key = 'orbit.phonePass.seen'
const MINUTE = 60_000
const HALF_DAY = 12 * 60 * MINUTE
const SOON = 5 * 24 * 60 * MINUTE

// 등록 · 끊기 · seen 은 한 번에 하나씩 보내요. 늦게 온 seen 의 쿠키가 방금 만든 쿠키를 덮으면 안 돼요.
function locked(task) {
  return navigator.locks ? navigator.locks.request('orbit.phone-pass', task) : Promise.resolve().then(task)
}

/** 목록이 바뀌었을 수 있어요. 열려 있는 화면이 다시 읽어요 */
export function changed() {
  if (typeof window !== 'undefined') window.dispatchEvent(new Event('orbit:phone-pass'))
}

/** 기한을 늘리러 부를 때인지. 와이파이에서 늘렸으면 12시간, 그 밖에는 1분 쉬어요 */
export function shouldSee(last, userId, now) {
  if (!last || last.user !== userId || now < last.at) return true
  return now - last.at >= (last.extended ? HALF_DAY : MINUTE)
}

/** 밖에서 열었고 기한이 5일 이하로 남았는지 */
export function endsSoon(data, now) {
  return data?.gate === 'pass' && data.current.state === 'mine' && Date.parse(data.current.expiresAt) - now <= SOON
}

export function dayLabel(iso) {
  const { m, d } = kstParts(iso)
  return `${m}월 ${d}일`
}

export async function phoneName() {
  try {
    const { model } = await navigator.userAgentData.getHighEntropyValues(['model'])
    if (model) return model
  } catch { /* 기종을 못 읽는 브라우저 */ }
  return '안드로이드 휴대폰'
}

export const loadPhones = () => get(path)

export function addPhone(name) {
  return locked(() => post(path, { name })).then(changed)
}

export function removePhone(phone) {
  return locked(() => del(`${path}/${phone.current ? 'current' : phone.id}`)).then(changed)
}

/** 이 휴대폰에서 앱을 열었다고 알려요. 쉬는 중이면 부르지 않아요 */
export function touchPhone(userId) {
  return locked(async () => {
    let last = null
    try { last = JSON.parse(localStorage.getItem(key)) } catch { /* 처음처럼 불러요 */ }
    if (!shouldSee(last, userId, Date.now())) return
    const data = await post(path + '/seen')
    const extended = data.gate === 'inside' && data.current.state === 'mine'
    try {
      localStorage.setItem(key, JSON.stringify({ user: userId, at: Date.now(), extended }))
    } catch { /* 다음에 또 불러요 */ }
    changed()
  })
}
