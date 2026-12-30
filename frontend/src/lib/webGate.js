/**
 * 윈도우 브라우저에서는 Orbit 화면 대신 "앱에서 열려요" 안내를 보여 줘요.
 * 보안 장치가 아니라 안내예요 (서버 API·권한은 그대로예요).
 */
import { IN_DESKTOP, isMarketPath } from '../paths.js'
import { hasAnyDraft, hasDrafts } from './docDrafts.js'

/** 윈도우 브라우저라서 앱으로 보내야 하는지. 앱은 메인 창·새 창 모두 이름에 Electron/ 이 있어요 */
export function needsDesktopApp(ua, { dev, desktop }) {
  return !dev && !desktop && ua.includes('Windows') && !ua.includes('Electron/')
}

/** 지금 이 브라우저가 그런지. 개발 서버(npm run dev)는 팀원이 브라우저로 만들고 보니까 막지 않아요 */
export const WEB_ONLY = typeof navigator !== 'undefined'
  && needsDesktopApp(navigator.userAgent, { dev: !!(import.meta.env && import.meta.env.DEV), desktop: IN_DESKTOP })

let openedForDrafts = false // 한 번 열어 준 탭은 새로고침할 때까지 열어 둬요 (쓰던 글이 저장돼도 화면이 안내로 안 바뀌게)

/** 저장 못 한 글 때문에 이 탭을 열어 줬는지 */
export const isOpenedForDrafts = () => openedForDrafts

/**
 * 이 브라우저에서 Orbit 화면을 막을지. 저장 못 한 글은 이 브라우저에만 있어서, 남아 있으면 막지 않아요.
 * 로그인했으면 그 회원의 글만, 안 했으면(userId 없음) 누구의 글이든 봐요.
 */
export function blocksOrbit(userId, webOnly = WEB_ONLY) {
  if (!webOnly || openedForDrafts) return false
  openedForDrafts = userId == null ? hasAnyDraft() : hasDrafts(userId)
  return !openedForDrafts
}

const OPEN_PATHS = new Set(['/login', '/login/oauth', '/login/kakao', '/signup', '/password-reset'])

/**
 * 웹에서도 여는 주소. 여기 없는 주소는 막아요 (소개 페이지는 App.jsx 가 isMarketingPath 로 따로 봐요).
 *   isOpenOnWeb('/join/abc') → true   isOpenOnWeb('/joinx') → false
 */
export function isOpenOnWeb(pathname) {
  const path = pathname.toLowerCase().replace(/\/+$/, '')
  return OPEN_PATHS.has(path) || /^\/(join|invite)\/./.test(path) || isMarketPath(pathname)
}
