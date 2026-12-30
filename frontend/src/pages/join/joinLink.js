/**
 * 팀 가입 주소 도우미. 주소는 {origin}/join/{slug} 예요.
 * 규칙은 서버의 TeamSlug.java 와 맞춰 주세요.
 */
const SLUG_FORMAT = /^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$/
const RESERVED = ['new', 'admin', 'api', 'join', 'invite', 'teams', 'team', 'settings', 'login', 'signup', 'me']

const isSlug = (value) => SLUG_FORMAT.test(value) && !RESERVED.includes(value)

/**
 * 붙여 넣은 값에서 팀 주소만 꺼내요.
 *   "http://localhost:5173/join/capstone-7" · "/join/capstone-7" · "capstone-7" → "capstone-7"
 *   알아볼 수 없으면 ''
 */
export function extractTeamSlug(input) {
  const text = (input || '').trim().toLowerCase()
  const fromUrl = text.match(/\/join\/([^/?#\s]+)/)
  const slug = fromUrl ? fromUrl[1] : text
  return isSlug(slug) ? slug : ''
}

export function joinUrl(slug) {
  return `${window.location.origin}/join/${slug}`
}
