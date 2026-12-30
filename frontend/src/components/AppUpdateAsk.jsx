import { useEffect, useState } from 'react'
import { appVersion, isOldVersion } from '../lib/appVersion.js'
import { fetchDesktopRelease } from '../pages/marketing/desktopRelease.js'
import { IN_DESKTOP } from '../paths.js'
import Icon from './Icon.jsx'
import Modal from './Modal.jsx'

/** 앱 창으로 돌아올 때마다 서버에 묻지 않게, 이만큼 지나야 다시 확인해요 */
const CHECK_EVERY_MS = 10 * 60 * 1000
const CLOSED_KEY = 'orbit-update-closed' // 닫은 버전. 앱을 껐다 켜면 지워져서 다시 알려 줘요

function wasClosed(version) {
  try {
    return sessionStorage.getItem(CLOSED_KEY) === version
  } catch {
    return false
  }
}
function rememberClosed(version) {
  try {
    sessionStorage.setItem(CLOSED_KEY, version)
  } catch {
    // 저장소를 못 쓰면 다음에 확인할 때 다시 보여 줘요
  }
}

/** 데스크톱 앱이 최신 버전이 아닐 때만 뜨는 창. 앱을 켤 때와 앱 창으로 돌아올 때 확인해요. 웹에서는 아무것도 안 해요 */
export default function AppUpdateAsk() {
  const [latest, setLatest] = useState(null)

  useEffect(() => {
    const current = IN_DESKTOP ? appVersion(navigator.userAgent) : null
    if (!current) return undefined
    let alive = true
    let checkedAt = 0
    const check = () => {
      if (Date.now() - checkedAt < CHECK_EVERY_MS || window.location.pathname === '/download') return
      checkedAt = Date.now()
      fetchDesktopRelease().then(({ version }) => {
        if (alive && isOldVersion(current, version) && !wasClosed(version)) setLatest(version)
      })
    }
    check()
    window.addEventListener('focus', check)
    return () => {
      alive = false
      window.removeEventListener('focus', check)
    }
  }, [])

  if (!latest) return null
  const close = () => {
    rememberClosed(latest)
    setLatest(null)
  }
  const install = () => {
    close()
    window.location.assign('/download')
  }
  return (
    <Modal title="최신 버전이 나왔어요" onClose={close} width={440}
      footer={<button type="button" className="btn btn-primary" onClick={install}><Icon name="download" size={14} />설치하러 가기</button>}>
      <p style={{ margin: 0 }}>새 버전을 설치해 주세요.</p>
      <p className="muted small" style={{ margin: '10px 0 0' }}>지금 버전 {appVersion(navigator.userAgent)} · 최신 버전 {latest}</p>
    </Modal>
  )
}
