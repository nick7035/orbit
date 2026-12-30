import { wasExpired } from '../../../src/auth.js'
import { withHttps } from '../../../src/lib/webUrl.js'

// 서버가 남아 있던 출입증을 거절(401)해서 커뮤니티가 대신 로그아웃했는지.
// Orbit 의 logout() 은 "저절로 끝남" 표시를 지워서 여기 따로 둬요. 로그인 화면에 갔다 오면 페이지가 새로 열려 처음으로 돌아가요
let sessionEnded = false

/** 출입증이 끊겨 로그아웃시킬 때 불러요 (api.js 의 publicGet). 로그인 화면에 "로그인이 끝났어요" 가 뜨게 해요 */
export function markSessionEnded() {
  sessionEnded = true
}

/**
 * 지금 주소로 돌아오는 로그인 주소. 소셜 로그인은 | 가 그대로 있으면 주소를 버려서 %7C 로 바꿔요.
 * hash 를 주면 돌아올 주소에 붙여요 (보통은 버려요).
 * 출입증이 끝나 로그아웃된 거면 expired=1 을 붙여 로그인 화면에 "로그인이 끝났어요" 를 띄워요 (Orbit 의 RequireLogin 과 같아요)
 */
export function loginUrl(hash = '') {
  const here = (window.location.pathname + window.location.search + hash).replaceAll('|', '%7C')
  const expired = sessionEnded || wasExpired() ? 'expired=1&' : ''
  return `/login?${expired}redirect=${encodeURIComponent(here)}`
}

/** 적은 주소에 문제가 있으면 안내 글, 없으면 null. https:// 는 저장할 때 붙여 주니 빠져도 괜찮아요 */
export function linkProblem(url) {
  const value = withHttps(url)
  if (/[\s\p{Cc}]/u.test(value)) return '주소에 빈칸이 있어요. 빈칸을 지워 주세요.'
  return safeHref(value) ? null : 'http:// 나 https:// 로 시작하는 주소를 적어 주세요.'
}

/** 사용자가 적은 링크는 http·https 만 걸어요. 아니면 null */
export function safeHref(url) {
  try {
    const { protocol, href } = new URL(url)
    return protocol === 'http:' || protocol === 'https:' ? href : null
  } catch {
    return null
  }
}

export function boardHref(teamId, milestoneId, taskId) {
  const query = taskId != null ? `task=${taskId}` : `milestone=${milestoneId}`
  return `/teams/${teamId}/board?${query}`
}

/** GitHub 저장소 주소인지 (버튼에 GitHub 표시를 붙일 때) */
export function isGitHub(url) {
  try {
    const host = new URL(url).hostname.toLowerCase()
    return host === 'github.com' || host === 'www.github.com'
  } catch {
    return false
  }
}
