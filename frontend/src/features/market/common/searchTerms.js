import { getLoginUser } from '../../../auth.js'

/** 띄어쓰기와 대소문자만 다르면 같은 말이에요 ('로고디자인' = '로고 디자인') */
const sameKey = (term) => term.replace(/\s+/g, '').toLowerCase()
const unique = (terms) => terms.filter((t, i) => terms.findIndex((x) => sameKey(x) === sameKey(t)) === i)

// ── 내가 최근에 찾은 말 (이 브라우저에만, 계정마다 따로) ──
const RECENT_MAX = 5
const recentKey = () => `orbit.market.recent-search.${getLoginUser()?.id ?? 'guest'}`

/** 새로 찾은 말을 맨 앞에. 같은 말은 한 번만, 5개까지 */
export function withRecent(list, q) {
  const term = q.trim()
  return term ? unique([term, ...list]).slice(0, RECENT_MAX) : list
}

export function readRecent() {
  try {
    const list = JSON.parse(localStorage.getItem(recentKey()) ?? '[]')
    return Array.isArray(list) ? list.filter((t) => typeof t === 'string' && t).slice(0, RECENT_MAX) : []
  } catch {
    return [] // 저장이 막혔거나 값이 깨졌으면 없는 것으로
  }
}

export function saveRecent(list) {
  try {
    if (list.length) localStorage.setItem(recentKey(), JSON.stringify(list))
    else localStorage.removeItem(recentKey())
  } catch { /* 저장이 막힌 브라우저 */ }
}

/** 찾은 말을 최근 검색어에 남겨요 */
export const rememberSearch = (q) => saveRecent(withRecent(readRecent(), q))
