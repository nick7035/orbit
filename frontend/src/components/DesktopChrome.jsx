import Icon from './Icon.jsx'

/** Electron 데스크톱 앱 안에서만 보이는 상단 메뉴(≡) 버튼. 누르면 네이티브 앱 메뉴가 열려요 */
export function DesktopMenuButton() {
  const desk = typeof window !== 'undefined' ? window.orbitDesktop : null
  if (!desk?.isDesktop || !desk.popupMenu) return null

  const openMenu = (e) => {
    const r = e.currentTarget.getBoundingClientRect()
    desk.popupMenu({ x: r.left, y: r.bottom + 4 })
  }

  return (
    <span className="ws-desk-controls">
      <button
        type="button"
        className="icon-btn ws-desk-menu-btn"
        aria-label="앱 메뉴"
        title="앱 메뉴 (뒤로 · 새로고침 · 확대/축소 · 개발자 도구)"
        onClick={openMenu}
      >
        <Icon name="menu" size={16} />
      </button>
      {desk.platform !== 'darwin' && <span className="ws-desk-sep" aria-hidden="true" />}
    </span>
  )
}

/** 로그인·가입·비로그인 홈 등 단독 화면용 데스크톱 드래그 영역 + 앱 메뉴 버튼 */
export function DesktopStandaloneChrome() {
  const desk = typeof window !== 'undefined' ? window.orbitDesktop : null
  if (!desk?.isDesktop) return null

  return (
    <>
      <div className="desk-standalone-drag" aria-hidden="true" />
      <div className="desk-standalone-actions">
        <DesktopMenuButton />
      </div>
    </>
  )
}
