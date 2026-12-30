/**
 * 주소 나누기 (디스코드처럼): / 는 소개 사이트, /app 은 로그인한 뒤 들어가는 앱의 첫 화면.
 * /teams/…, /market/… 같은 앱 안 주소는 그대로예요.
 */
export const APP_HOME = '/app'

/** 데스크톱(Electron) 앱 안에서 열렸는지. 앱 안에서는 소개 사이트(소개·다운로드)를 보여 줄 필요가 없어요 */
export const IN_DESKTOP = typeof window !== 'undefined' && !!window.orbitDesktop?.isDesktop

/** 로고를 눌렀을 때 갈 곳: 웹은 소개 첫 화면(/), 데스크톱 앱은 앱 첫 화면(/app) */
export const BRAND_HOME = IN_DESKTOP ? APP_HOME : '/'

/**
 * 로그인·가입 뒤 돌아갈 주소. 같은 사이트 안 주소만 받고, 없거나 / (소개 첫 화면)면 앱 첫 화면으로.
 *   safeRedirect('/join/abc') → '/join/abc'   safeRedirect('//evil.com') → '/app'   safeRedirect('/') → '/app'
 */
export function safeRedirect(raw) {
  if (!raw || raw === '/' || !raw.startsWith('/') || raw.startsWith('//') || raw.includes('\\')) return APP_HOME
  return raw
}

/**
 * Orbit 화면 밖(따로 만든 화면)의 주소인지. 이런 곳은 navigate() 로 못 가고 window.location 으로 가야 해요.
 *   isOutsideApp('/community/blueprint/1') → true   isOutsideApp('/communityabc') → false
 */
export function isOutsideApp(path) {
  return /^\/community(?=[/?#]|$)/.test(path) || isMarketPath(path) || isMobilePath(path)
}

export function isMobilePath(path) {
  return /^\/m(?=[/?#]|$)/.test(path)
}

/**
 * 마켓 웹 페이지(market/index.html)가 그리는 주소인지. 마켓·나의 스튜디오는 Orbit 과 따로 떨어진 웹 페이지예요.
 *   isMarketPath('/market/requests/3') → true   isMarketPath('/contracts?tab=WORKER') → true   isMarketPath('/marketplace') → false
 * 이 목록을 바꾸면 marketFallback.js(개발 서버)와 nginx.conf(배포)의 주소도 같이 바꿔요
 */
export function isMarketPath(path) {
  return /^\/(market|studio|messages|contracts)(?=[/?#]|$)/.test(path ?? '')
}

/** 마켓 창 이름. 이미 열려 있으면 새로 띄우지 않고 그 창에서 열어요 */
const MARKET_WINDOW = 'orbit-market'

/**
 * 마켓 웹 페이지를 새 창으로 열어요 (Orbit 화면은 그대로 두고). 웹은 새 탭·창, 데스크톱 앱은 기본 브라우저(크롬 등)예요.
 *   openMarket()  openMarket('/studio')  openMarket('/contracts/12')
 * 팝업이 막혀 창이 안 열리면 false 를 돌려줘요
 */
export function openMarket(path = '/market') {
  const to = isMarketPath(path) ? path : '/market'
  const win = window.open(to, MARKET_WINDOW)
  // 데스크톱 앱은 브라우저로 넘기고 창을 돌려주지 않아요 (막힌 게 아니에요)
  if (!win) return IN_DESKTOP
  try {
    win.focus()
  } catch {
    // 다른 창에 초점을 못 옮겨도 열리기는 했어요
  }
  return true
}

/** 커뮤니티 창 이름. 이미 열려 있으면 새로 띄우지 않고 그 창에서 열어요 */
const COMMUNITY_WINDOW = 'orbit-community'

/**
 * 커뮤니티 화면(community/index.html)을 새 창으로 열어요 (Orbit 화면은 그대로 두고). 웹은 새 탭·창, 데스크톱 앱은 기본 브라우저(크롬 등)예요.
 *   openCommunity()  openCommunity('/community/blueprint/3')
 * 팝업이 막혀 창이 안 열리면 false 를 돌려줘요
 */
export function openCommunity(path = '/community') {
  const to = /^\/community(?=[/?#]|$)/.test(path ?? '') ? path : '/community'
  const win = window.open(to, COMMUNITY_WINDOW)
  // 데스크톱 앱은 브라우저로 넘기고 창을 돌려주지 않아요 (막힌 게 아니에요)
  if (!win) return IN_DESKTOP
  try {
    win.focus()
  } catch {
    // 다른 창에 초점을 못 옮겨도 열리기는 했어요
  }
  return true
}
