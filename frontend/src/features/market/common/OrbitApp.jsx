import { CAN_USE_APP, IN_ORBIT_APP, hasOrbitAsk, launchOrbitApp, openOrbitApp } from '../../../components/OpenOrbitApp.jsx'
import { APP_HOME } from '../../../paths.js'
import { useStudioMode } from './layout.jsx'

/** 작업자 화면에서 Orbit 데스크톱 앱을 여는 버튼을 보여 줄지 */
export function useOrbitAppEntry() {
  const studio = useStudioMode()
  return CAN_USE_APP && studio
}

/** 앱 안에서 연 마켓 창: 이 창을 연 Orbit 창을 앞으로 가져와요. 못 찾으면 이 창에서 열어요 */
function backToOrbit() {
  const orbit = window.opener
  try {
    if (orbit && !orbit.closed && orbit.location.origin === window.location.origin) {
      orbit.focus()
      return
    }
  } catch {
    // 다른 사이트가 연 창이면 opener 를 못 읽어요. 아래처럼 이 창에서 열어요
  }
  window.location.assign(APP_HOME)
}

/**
 * 마켓에서 Orbit 으로 갈 때는 웹이 아니라 데스크톱 앱만 열어요. 묻지 않고 바로 열어 보고, 안 열리면 설치를 권하는 창을 띄워요 (<OrbitAppAsk />).
 * 이미 앱 안이면 Orbit 창으로 돌아가요.
 */
export function askOrbitApp() {
  if (IN_ORBIT_APP) {
    openOrbitApp()
    backToOrbit()
  } else launchOrbitApp()
}

/**
 * Orbit 화면(/teams/…)으로 가는 마켓 링크의 onClick. 웹에서는 링크 대신 앱을 열어요.
 * 앱 안이거나 마켓 페이지가 아니면(<OrbitAppAsk /> 가 없으면) 링크 그대로 가요.
 */
export function openInOrbitApp(e) {
  if (IN_ORBIT_APP || !hasOrbitAsk()) return
  e.preventDefault()
  askOrbitApp()
}
