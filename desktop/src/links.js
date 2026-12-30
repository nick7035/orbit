// 앱 안의 링크를 어디에서 열지 정하는 부분 (Electron 을 몰라서 node --test 로 확인해요)

/** Orbit 과 따로 떨어진 웹 페이지(외주 마켓 · 커뮤니티) 주소. 마켓은 frontend/src/paths.js 의 isMarketPath 와 같은 목록이에요 */
const WEB_PAGE = /^\/(market|studio|messages|contracts|community)(?=\/|$)/

/** base(Orbit 서버) 의 마켓 · 커뮤니티 주소인지. 이 화면들은 앱이 아니라 기본 브라우저(크롬 등)에서 열어요 */
function isWebPageUrl(url, base) {
  try {
    const u = new URL(url)
    return u.origin === new URL(base).origin && /^https?:$/.test(u.protocol) && WEB_PAGE.test(u.pathname)
  } catch {
    return false
  }
}

/**
 * 웹(마켓)이 넘긴 로그인 코드. orbit://open?code=… 이고 코드 모양이 맞을 때만, 아니면 null.
 * 아무 웹 페이지나 이 주소를 부를 수 있어서 code 말고는 아무것도 쓰지 않아요. 코드가 진짜인지는 서버가 확인해요
 */
function appLoginCode(link) {
  try {
    const u = new URL(link)
    if (u.protocol !== 'orbit:' || u.hostname !== 'open') return null
    const code = u.searchParams.get('code')
    return code && /^[A-Za-z0-9_-]{43}$/.test(code) ? code : null
  } catch {
    return null
  }
}

/** 지금 앱 창이 로그인 전 화면인지. 로그인해서 쓰는 중이면 웹에서 온 코드로 화면을 바꾸지 않아요 (회의·편집이 끊기지 않게) */
function isLoginPage(url, base) {
  try {
    const u = new URL(url)
    return u.origin === new URL(base).origin && /^\/(login|signup|password-reset)(?=\/|$)/.test(u.pathname)
  } catch {
    return false
  }
}

module.exports = { isWebPageUrl, appLoginCode, isLoginPage }
