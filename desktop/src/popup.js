// Orbit 모양 팝업: 상단 ≡ 메뉴와 알림창(업데이트 안내 등)
// 윈도우 기본 메뉴·메시지 상자는 모양을 바꿀 수 없어서, 앱 창 위에 투명한 창을 덮고 그 안에 HTML 로 그려요 (pages/popup.*)
//   showMenu(owner, items, pos)  → 고른 항목 id, 닫으면 null
//   showMessage(owner, options)  → { response } (dialog.showMessageBox 와 같은 모양이라 바꿔 끼우기 쉬워요)
// 앱 창이 숨어 있거나 없으면 보이지 않으니, 그때는 윈도우 기본 창으로 대신 보여요

const { BrowserWindow, dialog, ipcMain, screen } = require('electron')
const path = require('node:path')
const { fileURLToPath } = require('node:url')

const PAGE = path.join(__dirname, 'pages', 'popup.html')

let current = null // { win, init, resolve }
let themeOf = () => 'light'

/** 지금 테마(light | dark)를 알려 주는 함수. main.js 가 한 번 넣어 줘요 */
function setThemeSource(fn) {
  themeOf = fn
}

const usable = (owner) => !!owner && !owner.isDestroyed() && owner.isVisible() && !owner.isMinimized()

function finish(value) {
  if (!current) return
  const { win, resolve } = current
  current = null
  resolve(value)
  if (!win.isDestroyed()) win.close()
}

/** 앱 창 안쪽을 그대로 덮는 투명한 창을 열어요. 하나만 열려요 (새로 열면 앞의 것은 닫기로 끝나요) */
function open(owner, init, { modal }) {
  finish(null)
  const pwin = new BrowserWindow({
    ...owner.getContentBounds(),
    parent: owner,
    modal,
    frame: false,
    transparent: true,
    backgroundColor: '#00000000',
    hasShadow: false,
    resizable: false,
    movable: false,
    minimizable: false,
    maximizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    show: false,
    title: 'Orbit',
    webPreferences: {
      preload: path.join(__dirname, 'preload-popup.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: false,
    },
  })
  pwin.setMenuBarVisibility(false)
  pwin.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  pwin.webContents.on('will-navigate', (e) => e.preventDefault())

  return new Promise((resolve) => {
    current = { win: pwin, init: { ...init, theme: themeOf() }, resolve }
    const cancel = init.kind === 'message' ? (init.cancelId ?? null) : null
    pwin.on('closed', () => {
      if (current?.win === pwin) {
        current = null
        resolve(cancel)
      }
    })
    // 메뉴는 다른 곳을 누르거나 다른 창으로 가면 닫혀요
    if (init.kind === 'menu') pwin.on('blur', () => { if (current?.win === pwin) finish(null) })
    const follow = () => { if (!pwin.isDestroyed() && !owner.isDestroyed()) pwin.setBounds(owner.getContentBounds()) }
    owner.on('resize', follow)
    owner.on('move', follow)
    pwin.on('closed', () => { owner.removeListener('resize', follow); owner.removeListener('move', follow) })
    pwin.once('ready-to-show', () => { pwin.show(); pwin.focus() })
    pwin.loadFile(PAGE)
  })
}

/**
 * items: { id, label, accel?, enabled?, danger? } | { type: 'separator' } | { type: 'group', label, items: [{ id, label }] }
 * pos: 앱 창 안쪽 기준 { x, y }. 없으면 마우스 자리
 */
async function showMenu(owner, items, pos) {
  if (!usable(owner)) return null
  let at = pos
  if (!at || !Number.isFinite(at.x) || !Number.isFinite(at.y)) {
    const cursor = screen.getCursorScreenPoint()
    const b = owner.getContentBounds()
    at = { x: cursor.x - b.x, y: cursor.y - b.y }
  }
  const id = await open(owner, { kind: 'menu', items, x: Math.round(at.x), y: Math.round(at.y) }, { modal: false })
  return typeof id === 'string' ? id : null
}

/** options: { title, message, detail, buttons, defaultId, cancelId, cancelLast? } → { response }. cancelLast 면 취소가 맨 오른쪽 */
async function showMessage(owner, options) {
  const buttons = options.buttons?.length ? options.buttons : ['확인']
  const cancelId = options.cancelId ?? buttons.length - 1
  if (!usable(owner)) return dialog.showMessageBox(owner && !owner.isDestroyed() ? owner : undefined, { ...options, buttons, cancelId, noLink: true })
  const response = await open(owner, {
    kind: 'message',
    title: options.title || 'Orbit',
    message: options.message || '',
    detail: options.detail || '',
    buttons,
    defaultId: options.defaultId ?? 0,
    cancelId,
    cancelLast: options.cancelLast === true,
  }, { modal: true })
  return { response: Number.isInteger(response) && response >= 0 && response < buttons.length ? response : cancelId }
}

// 팝업 창(pages/popup.html)에서만 받아요
function fromPopup(e) {
  if (!current || e.sender !== current.win.webContents || e.senderFrame !== e.sender.mainFrame) return false
  try {
    const url = e.senderFrame.url
    return new URL(url).protocol === 'file:' && path.resolve(fileURLToPath(url)).toLowerCase() === PAGE.toLowerCase()
  } catch {
    return false
  }
}

ipcMain.handle('orbit:ui-init', (e) => (fromPopup(e) ? current.init : null))
ipcMain.handle('orbit:ui-done', (e, value) => {
  if (!fromPopup(e)) return null
  finish(typeof value === 'string' || Number.isInteger(value) ? value : null)
  return true
})

module.exports = { setThemeSource, showMenu, showMessage }
