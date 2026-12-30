import { getLoginUser } from '../../../auth.js'

/**
 * 쓰던 의뢰 임시 저장 (이 브라우저에만, 계정마다 따로). 파일은 저장할 수 없어서 빠져요.
 * 로그인하지 않고 쓴 것은 로그인하면 그 계정으로 옮겨요. 같이 쓰는 컴퓨터에 남지 않게 하루만 두고, 로그인한 사람 것은 2주 둬요.
 * 질문 화면에서 적다 만 답은 talk.memo 에 있어요.
 *   { at, chat: true|false, form, answers, draft, direct }
 */
const DAY = 24 * 60 * 60 * 1000
const keyOf = (who) => `orbit.market.request-draft.${who}`

export function pickDraft(mine, guest, now) {
  const fresh = (d, max) => (d && typeof d === 'object' && now - d.at < max ? d : null)
  const m = fresh(mine, 14 * DAY)
  const g = fresh(guest, DAY)
  return g && (!m || g.at > m.at) ? g : m // 방금 로그인하기 전에 쓰던 것이 먼저
}

const read = (key) => {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null')
  } catch {
    return null
  }
}

export function loadRequestDraft() {
  const id = getLoginUser()?.id
  const guest = read(keyOf('guest'))
  if (id == null) return pickDraft(null, guest, Date.now())
  const d = pickDraft(read(keyOf(id)), guest, Date.now())
  try {
    if (guest) {
      if (d === guest) localStorage.setItem(keyOf(id), JSON.stringify(guest))
      localStorage.removeItem(keyOf('guest'))
    }
  } catch { /* 저장이 막힌 브라우저 */ }
  return d
}

/** 저장했으면 true */
export function saveRequestDraft(data) {
  try {
    localStorage.setItem(keyOf(getLoginUser()?.id ?? 'guest'), JSON.stringify({ ...data, at: Date.now() }))
    return true
  } catch {
    return false // 저장이 막혔거나 자리가 없으면 임시 저장만 안 돼요
  }
}

export function clearRequestDraft() {
  try {
    localStorage.removeItem(keyOf(getLoginUser()?.id ?? 'guest'))
  } catch { /* 저장이 막힌 브라우저 */ }
}
