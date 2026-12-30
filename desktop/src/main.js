// Orbit 데스크톱 앱 (Electron)
// - Orbit 웹 화면(서버 주소)을 창으로 띄워요. 화면 코드는 frontend 를 그대로 써요.
// - 설치한 앱은 기본 서버(package.json 의 orbit.defaultServerUrl)로 정해져 있어요 (주소 바꾸기 메뉴 없음).
//   개발 실행은 서버 주소를 물어보고, 메뉴 → "서버 주소 바꾸기" 로 바꿀 수 있어요.
// - 설치한 앱은 새 버전을 스스로 받아요 (updater.js)
// - 창을 닫으면 트레이(작업 표시줄 오른쪽 아래)로 숨거나 완전히 꺼져요. 처음 닫을 때 물어보고, 트레이·≡ 메뉴에서 바꿔요.
// - 화상 회의의 카메라·마이크·화면 공유, 데스크톱 알림을 허용해요 (Orbit 서버 주소에만).
const { app, BrowserWindow, Menu, Tray, shell, session, ipcMain, desktopCapturer, nativeImage, nativeTheme, screen, Notification, dialog } = require('electron')
const path = require('node:path')
const { fileURLToPath } = require('node:url')
const config = require('./config')
const terminal = require('./terminal')
const workspace = require('./workspace')
const { setupDownloads } = require('./downloads')
const updater = require('./updater')
const popup = require('./popup')
const launch = require('./launch')
const { isWebPageUrl, appLoginCode, isLoginPage } = require('./links')
const { removeOldShortcuts } = require('./old-shortcuts')
const { keepShortcutIcons } = require('./app-icon')
const zoom = require('./zoom')

const APP_ID = 'com.orbit.desktop'
const ICON = path.join(__dirname, 'assets', 'icon.png')
const TRAY_ICON = path.join(__dirname, 'assets', 'tray.png')
// GitHub 연결·카카오 로그인(OAuth)은 앱 창 안에서 로그인 화면을 거쳐 Orbit 으로 돌아와요.
// 바깥 브라우저로 열면 앱 창의 로그인 쿠키가 없어서 실패하고, 앱 창의 버튼은 "이동하는 중…" 에 멈춰요
const IN_APP_HOSTS = ['github.com', 'kauth.kakao.com', 'accounts.kakao.com', 'logins.daum.net']
// 앱에 들어 있는 화면 폴더. file: 은 여기 있는 정해진 파일만 믿어요
const PAGES = path.join(__dirname, 'pages')
const ALLOWED_PERMISSIONS = new Set(['notifications', 'media', 'display-capture', 'fullscreen', 'clipboard-sanitized-write'])
// 앱 상단바(.ws-topbar = 56px)와 같은 높이로 윈도우 제어 버튼(− □ ×)을 맞춰요
const TITLEBAR_HEIGHT = 56
const EXTERNAL_TITLEBAR_HEIGHT = 36
const THEMES = {
  light: { bg: '#f4f5f7', symbol: '#4e5968', externalBg: '#f6f8fa' },
  dark: { bg: '#17171c', symbol: '#b0b8c1', externalBg: '#0d1117' },
}
const normalizeTheme = (value) => (value === 'dark' ? 'dark' : 'light')

let win = null
let tray = null
let quitting = false
let pendingMaximize = false // 트레이로 숨어서 켜졌을 때는 처음 열 때 최대화해요
let currentTheme = 'light'

if (!app.requestSingleInstanceLock()) {
  app.quit() // 이미 켜져 있으면 그 창을 앞으로 (second-instance)
} else {
  app.on('second-instance', (_e, argv) => openFromLink(argv.find(isAppLink)))
  app.whenReady().then(start)
}

/**
 * orbit:// 주소를 이 앱에 연결해요. 웹(마켓의 "오르빗으로 일하기")에서 누르면 앱이 켜지거나 이미 켜진 창이 앞으로 와요.
 * 아무 웹 페이지나 부를 수 있어서, 주소에서는 한 번짜리 로그인 코드(links.js 의 appLoginCode)만 꺼내 써요.
 */
const APP_SCHEME = 'orbit'
const isAppLink = (url) => String(url).toLowerCase().startsWith(APP_SCHEME + ':')
function registerAppLink() {
  const installed = app.isPackaged && !process.env.PORTABLE_EXECUTABLE_FILE
  if (installed) {
    app.setAsDefaultProtocolClient(APP_SCHEME)
    return
  }
  // 포터블·개발 실행은 연결된 앱이 없을 때만 (설치한 앱의 연결을 빼앗지 않게)
  if (app.getApplicationNameForProtocol(APP_SCHEME + '://')) return
  if (app.isPackaged) app.setAsDefaultProtocolClient(APP_SCHEME, process.env.PORTABLE_EXECUTABLE_FILE)
  else app.setAsDefaultProtocolClient(APP_SCHEME, process.execPath, [app.getAppPath()])
}
/** 웹에서 앱을 열었어요: 창을 앞으로 가져오고, 로그인 전 화면이면 웹에서 넘긴 로그인을 이어받아요 */
function openFromLink(link) {
  const code = appLoginCode(link)
  const base = config.serverUrl()
  // 이미 로그인해서 쓰는 중이면 보던 화면을 그대로 둬요
  if (code && base && win && !win.isDestroyed() && isLoginPage(win.webContents.getURL(), base)) openServer(code)
  showWindow()
}
app.on('open-url', (e, url) => { e.preventDefault(); openFromLink(url) }) // macOS

function start() {
  // 앱 ID 를 정하기 전에, 예전 개발 실행이 남긴 바로가기부터 치워요 (작업 표시줄 아이콘이 Electron 으로 보여요)
  if (process.platform === 'win32' && app.isPackaged) removeOldShortcuts(app, shell)
  // 업데이트 중에 바로가기 아이콘이 빈 종이가 되지 않게 (설치한 앱에서만)
  keepShortcutIcons({ app, shell })
  registerAppLink()
  // 윈도우 알림에 "Orbit" 으로 보이게. 설치한 앱에서만 정해요:
  // 7번 파일로 켤 때(개발용)는 이 ID 에 연결된 바로가기가 없어서, 작업 표시줄이 창 아이콘 대신 Electron 기본 아이콘을 보여 줬어요
  if (app.isPackaged) app.setAppUserModelId(APP_ID)
  // 트레이에 숨어 있을 때 알림을 눌러도 창이 앞으로 와요 (웹 화면의 window.focus() 는 숨은 창을 못 꺼내요)
  if (process.platform === 'win32') Notification.handleActivation?.(() => showWindow())
  setupPermissions()
  setupDownloads(session.defaultSession, () => win, serverOnly)
  createWindow()
  createTray()
  Menu.setApplicationMenu(buildMenu())
  updater.setup({ getWindow: () => win, beforeInstall: () => { quitting = true } })
}

// ── 창 ────────────────────────────────────────────────────

/** 저장한 창 위치가 지금 연결된 화면 안에 걸쳐 있을 때만 써요 (모니터를 뺐으면 화면 밖에 뜨지 않게) */
function onScreen(saved) {
  if (!Number.isFinite(saved.x) || !Number.isFinite(saved.y)) return false
  const w = saved.width || 1360
  const h = saved.height || 860
  return screen.getAllDisplays().some(({ workArea: a }) =>
    saved.x + w - 80 > a.x && saved.x + 80 < a.x + a.width && saved.y >= a.y - 20 && saved.y + 40 < a.y + a.height)
}

/** 페이지 열기 실패는 did-fail-load 가 안내 화면으로 바꿔 줘요. 여기서는 처리 안 된 Promise 오류만 막아요 */
function load(target, url) {
  if (!target || target.isDestroyed()) return
  target.loadURL(url).catch(() => {})
}
function loadPage(name, options) {
  if (!win || win.isDestroyed()) return
  win.loadFile(path.join(__dirname, 'pages', name), options).catch(() => {})
}

function createWindow() {
  const saved = config.get().window || {}
  const placed = onScreen(saved)
  currentTheme = normalizeTheme(config.get().theme)
  nativeTheme.themeSource = currentTheme
  const palette = THEMES[currentTheme]
  win = new BrowserWindow({
    width: saved.width || 1360,
    height: saved.height || 860,
    x: placed ? saved.x : undefined,
    y: placed ? saved.y : undefined,
    minWidth: 960,
    minHeight: 640,
    title: 'Orbit',
    icon: ICON,
    backgroundColor: palette.bg,
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'hidden',
    ...(process.platform !== 'darwin' ? {
      titleBarOverlay: {
        color: '#00000000',
        symbolColor: palette.symbol,
        height: TITLEBAR_HEIGHT,
      },
    } : {}),
    autoHideMenuBar: false,
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: false,
    },
  })
  // 기본 윈도우 메뉴바(파일·편집·보기·도움말)는 숨기고, 상단 ≡ 버튼과 단축키로만 써요
  win.setMenuBarVisibility(false)
  // maximize() 는 창을 바로 보여 주기까지 해서, 숨어서 켜질 때는 부르지 않아요
  pendingMaximize = !!saved.maximized
  win.once('ready-to-show', () => {
    if (!process.argv.includes('--hidden')) showWindow()
  })

  // 닫기 → 트레이로 숨기 (알림은 계속 받아요)
  win.on('close', (e) => {
    saveWindowState()
    if (!quitting) {
      e.preventDefault()
      closeWindow()
    }
  })

  const wc = win.webContents
  // 새 창으로 열리는 링크: Orbit 안이면 앱의 새 창으로(보던 회의·편집을 덮지 않게), 마켓·커뮤니티와 밖이면 기본 브라우저로
  wc.setWindowOpenHandler(({ url }) => {
    if (openWebPageOutside(url)) return { action: 'deny' }
    if (isAppUrl(url)) {
      return {
        action: 'allow',
        overrideBrowserWindowOptions: {
          width: 1200,
          height: 800,
          icon: ICON,
          autoHideMenuBar: true,
          backgroundColor: THEMES[currentTheme].bg,
          // 같은 Orbit 서버 화면이라 메인 창과 같은 보안 설정을 써요 (preload 는 붙이지 않아요)
          webPreferences: {
            contextIsolation: true,
            nodeIntegration: false,
            sandbox: true,
            spellcheck: false,
          },
        },
      }
    }
    if (/^https?:/i.test(url)) shell.openExternal(url)
    return { action: 'deny' }
  })
  // 그렇게 연 새 창도 Orbit 밖으로 나가는 링크는 브라우저로 보내요
  wc.on('did-create-window', (child) => {
    child.setMenuBarVisibility(false)
    const cwc = child.webContents
    cwc.setWindowOpenHandler(({ url }) => {
      if (/^https?:/i.test(url)) shell.openExternal(url)
      return { action: 'deny' }
    })
    guardMoves(cwc, child)
    askBeforeUnload(cwc, child)
  })
  guardMoves(wc, win)
  askBeforeUnload(wc, win)
  // 서버에 못 붙으면 안내 화면
  wc.on('did-fail-load', (_e, code, desc, url, isMainFrame) => {
    if (!isMainFrame || code === -3) return // -3: 사용자가 멈춤/다른 곳으로 이동
    showOffline(url, `${desc} (${code})`)
  })
  // 알림 개수 → 작업 표시줄 아이콘 깜빡임
  wc.on('page-title-updated', (_e, title) => {
    if (!win.isFocused() && /^\(\d+\)/.test(title)) win.flashFrame(true)
  })
  // GitHub OAuth 등 외부 호스트 화면과 Orbit 화면을 오갈 때 상단 제어 버튼 색·높이를 맞춰요
  wc.on('did-navigate', (_e, url) => syncTitleBarOverlay(url))
  wc.on('did-finish-load', () => syncTitleBarOverlay())
  win.on('focus', () => win.flashFrame(false))

  openServer(appLoginCode(process.argv.find(isAppLink))) // 꺼져 있던 앱을 웹에서 켰으면 로그인 코드가 같이 와요
}

/** 창 안에서 다른 주소로 옮길 때. 메인 창과 앱이 연 새 창이 같은 기준을 써요 */
function guardMoves(wc, owner) {
  const main = owner === win
  const inside = (url) => isAppUrl(url) || isInAppHost(url) || (main && isBundledPage(url, ['setup.html', 'offline.html']))
  // Orbit 과 GitHub · 카카오 로그인은 창 안에서, 나머지는 브라우저로
  wc.on('will-navigate', (e, url) => {
    if (openWebPageOutside(url)) return e.preventDefault()
    if (inside(url)) return
    e.preventDefault()
    if (!main && isAppLink(url)) showWindow() // 앱에서 연 창의 "오르빗으로 일하기"
    if (/^https?:/i.test(url)) shell.openExternal(url)
  })
  // 서버가 다른 곳으로 넘기는 것(리다이렉트)도 같은 기준. 사람이 누른 주소가 아니라서 브라우저로도 열지 않고, 멈춘 까닭을 알려 줘요
  wc.on('will-redirect', (e) => {
    if (!e.isMainFrame || inside(e.url)) return
    e.preventDefault()
    if (owner.isDestroyed()) return
    let host = '알 수 없는 주소'
    try {
      host = new URL(e.url).host || host
    } catch {
      // 주소가 이상하면 그대로 "알 수 없는 주소"
    }
    dialog.showMessageBox(owner, {
      type: 'info',
      title: 'Orbit',
      message: 'Orbit 밖의 주소로 넘어가려고 해서 멈췄어요',
      detail: `${host}\n\n그 주소가 꼭 필요하면 웹 브라우저에서 직접 열어 주세요.`,
      buttons: ['확인'],
      noLink: true,
    }).catch(() => {})
  })
}

function syncTitleBarOverlay(url) {
  if (process.platform === 'darwin' || !win || win.isDestroyed()) return
  const palette = THEMES[currentTheme]
  const currentUrl = url ?? win.webContents.getURL()
  const external = isInAppHost(currentUrl)
  try {
    win.setTitleBarOverlay(external
      ? { color: palette.externalBg, symbolColor: palette.symbol, height: EXTERNAL_TITLEBAR_HEIGHT }
      : { color: '#00000000', symbolColor: palette.symbol, height: TITLEBAR_HEIGHT })
  } catch {
    // 지원하지 않는 환경에서는 무시해요
  }
}

function applyTheme(next) {
  currentTheme = normalizeTheme(next)
  nativeTheme.themeSource = currentTheme
  config.set({ theme: currentTheme })
  if (win && !win.isDestroyed()) {
    win.setBackgroundColor(THEMES[currentTheme].bg)
    syncTitleBarOverlay()
  }
}

// 서버 주소의 / 는 소개 사이트라서, 앱은 바로 /app (앱 첫 화면)으로 열어요
const APP_PATH = '/app'
// 웹에서 넘긴 로그인 코드를 받는 화면. 코드는 # 뒤에 둬서 서버 기록에 남지 않아요. 이미 로그인돼 있으면 그대로 /app 으로 가요
const LOGIN_PATH = '/login/app'

function openServer(code) {
  const url = config.serverUrl()
  if (!url) {
    loadPage('setup.html')
  } else {
    load(win, url + (code ? `${LOGIN_PATH}#code=${code}` : APP_PATH))
  }
}

function showOffline(url, reason) {
  // fixed=1: 설치한 앱이라 [서버 주소 바꾸기] 버튼과 개발용 안내를 숨겨요
  loadPage('offline.html', { query: { url: url || config.serverUrl() || '', reason, fixed: config.serverFixed() ? '1' : '' } })
}

/** 서버 주소 바꾸기 메뉴 항목. 설치한 앱(주소 고정)에서는 빠져요 */
function changeServerItems(click) {
  return config.serverFixed() ? [] : [{ label: '서버 주소 바꾸기…', click }]
}

function showWindow() {
  if (!win || win.isDestroyed()) return
  if (win.isMinimized()) win.restore()
  if (pendingMaximize) {
    pendingMaximize = false
    win.maximize()
  }
  win.show()
  win.focus()
}

// ── 창 닫기: 트레이로 숨기기 / 완전히 끄기 ────────────────────

/** 'tray' | 'quit' | null(아직 안 골랐어요) */
function closeAction() {
  const { closeAction: saved } = config.get()
  return saved === 'tray' || saved === 'quit' ? saved : null
}

function setCloseAction(next) {
  config.set({ closeAction: next })
  refreshTrayMenu()
}

let askingClose = false

/** 처음 닫을 때 한 번 물어보고, 그 뒤로는 고른 대로 해요 */
async function closeWindow() {
  if (askingClose) return
  let action = closeAction()
  if (!action) {
    askingClose = true
    try {
      const { response } = await popup.showMessage(win, {
        type: 'question',
        title: '창 닫기',
        message: '창을 닫으면 어떻게 할까요?',
        detail: '트레이로 숨기면 작업 표시줄 오른쪽 아래에 남아서 대화와 알림을 계속 받아요. 완전히 끄면 알림이 오지 않아요.\n나중에 ≡ 메뉴나 트레이 메뉴의 "창을 닫으면" 에서 바꿀 수 있어요.',
        buttons: ['트레이로 숨기기', '완전히 끄기', '취소'],
        defaultId: 0,
        cancelId: 2,
        cancelLast: true, // 완전히 끄기 · 트레이로 숨기기 · 취소
      })
      if (response !== 0 && response !== 1) return
      action = response === 1 ? 'quit' : 'tray'
      setCloseAction(action)
    } finally {
      askingClose = false
    }
  }
  if (action === 'quit') quit()
  else if (win && !win.isDestroyed()) win.hide()
}

function saveWindowState() {
  if (!win || win.isDestroyed()) return
  const maximized = pendingMaximize || win.isMaximized()
  // 최소화한 채 닫아도 화면 밖 좌표가 아니라 원래 크기·위치를 저장해요
  const b = win.getNormalBounds()
  config.set({ window: { x: b.x, y: b.y, width: b.width, height: b.height, maximized } })
}

// ── 서버 주소 ──────────────────────────────────────────────

function isAppUrl(url) {
  const base = config.serverUrl()
  if (!base) return false
  try {
    return new URL(url).origin === new URL(base).origin
  } catch {
    return false
  }
}

/** 마켓과 커뮤니티는 앱 창이 아니라 기본 브라우저(크롬 등)에서 열어요. 열었으면 true */
function openWebPageOutside(url) {
  if (!isWebPageUrl(url, config.serverUrl())) return false
  shell.openExternal(url)
  return true
}

function isInAppHost(url) {
  try {
    const { protocol, hostname: host } = new URL(url)
    if (protocol !== 'https:') return false
    return IN_APP_HOSTS.some((h) => host === h || host.endsWith('.' + h))
  } catch {
    return false
  }
}

// 앱에 들어 있는 화면 중 names 에 있는 파일인지 (query 는 상관없어요). 윈도우는 대소문자를 안 가려요
function isBundledPage(url, names) {
  try {
    if (new URL(url).protocol !== 'file:') return false
    const file = path.resolve(fileURLToPath(url)).toLowerCase()
    return names.some((name) => file === path.join(PAGES, name).toLowerCase())
  } catch {
    return false
  }
}

// 서버 주소를 바꾸는 기능은 앱에 들어 있는 안내 화면(file://)에서만 써요 (웹 페이지가 몰래 바꾸지 못하게)
const fromAppPage = (e) => isBundledPage(e.senderFrame?.url || '', ['setup.html', 'offline.html', 'terminal.html'])
const local = (fn) => (e, ...args) => (fromAppPage(e) ? fn(e, ...args) : null)

ipcMain.handle('orbit:get-server', local(() => config.serverUrl() || ''))
ipcMain.handle('orbit:set-server', local(async (_e, raw) => {
  if (config.serverFixed()) return { ok: false, message: '설치한 앱은 서버 주소가 정해져 있어요' }
  const url = config.normalizeUrl(raw)
  if (!url) return { ok: false, message: 'http:// 또는 https:// 로 시작하는 주소를 적어 주세요' }
  config.set({ serverUrl: url })
  // 앱에서 주소를 직접 고르면 그게 우선이에요. ORBIT_URL 이 남아 있으면 새 주소가 앱 주소로 인정되지 않아
  // 데스크톱 기능(알림·터미널 등)이 모두 막혀요
  delete process.env.ORBIT_URL
  load(win, url + APP_PATH)
  return { ok: true, url }
}))
ipcMain.handle('orbit:change-server', local(() => (config.serverFixed() ? null : loadPage('setup.html'))))
ipcMain.handle('orbit:retry', local(() => openServer()))

// ── 터미널·작업 폴더 ───────────────────────────────────────

// 보낸 쪽이 Orbit 서버 주소를 연 맨 바깥 화면일 때만 (안에 끼워 넣은 화면·다른 사이트는 안 돼요)
const fromServerPage = (e) => !!e.senderFrame && e.senderFrame === e.sender.mainFrame && isAppUrl(e.senderFrame.url)
const serverOnly = (channel, fn) => ipcMain.handle(channel, (e, ...args) => (fromServerPage(e) ? fn(e, ...args) : null))
const parentOf = (e) => BrowserWindow.fromWebContents(e.sender)
const originOf = (e) => new URL(e.senderFrame.url).origin

// 웹 화면은 폴더 고르기·터미널 창 열기만. 실행은 앱 확인창에서 사용자가 정해요
serverOnly('orbit:ws-pick', (e, key) => workspace.pickFolder(parentOf(e), key))
serverOnly('orbit:ws-get', (_e, key) => workspace.getFolder(key))
serverOnly('orbit:term-open', (e, options) => {
  const { key, mode } = options || {}
  // 화면이 보낼 수 있는 건 key 와 mode('claude' 하나뿐). 명령·경로·입력은 받지 않아요
  return terminal.open({ parent: parentOf(e), origin: originOf(e), key, mode: mode === 'claude' ? 'claude' : null, folder: workspace.getFolder(key) })
})

// 메인 창 클라우드의 "AI로 시작". 번호와 도구 이름만 받고, 부를 수 있는 화면 · 아는 도구인지는 launch.js 가 봐요
serverOnly('orbit:launch-start', (e, recipeId, tool) =>
  launch.start({ parent: parentOf(e), origin: originOf(e), pageUrl: e.senderFrame.url, recipeId, tool, main: parentOf(e) === win }))

// ── 상단바 테마 동기화 · 팝업 메뉴 ────────────────────────────
const fromTrustedPage = (e) => fromServerPage(e) || (fromAppPage(e) && e.senderFrame === e.sender.mainFrame)

ipcMain.handle('orbit:get-theme', (e) => (fromTrustedPage(e) ? currentTheme : null))
ipcMain.handle('orbit:set-theme', (e, next) => {
  if (!fromTrustedPage(e)) return null
  applyTheme(next)
  return currentTheme
})
popup.setThemeSource(() => currentTheme)
ipcMain.handle('orbit:popup-menu', async (e, pos) => {
  if (!fromTrustedPage(e)) return null
  const target = parentOf(e)
  if (!target || target.isDestroyed()) return null
  let at = null
  if (pos && Number.isFinite(pos.x) && Number.isFinite(pos.y)) {
    const zoom = e.sender.getZoomFactor() || 1
    at = { x: pos.x * zoom, y: pos.y * zoom }
  }
  // 윈도우 기본 메뉴 대신 Orbit 모양 메뉴(popup.js). 고른 항목은 여기서 실행해요
  const items = popupMenuItems()
  const id = await popup.showMenu(target, items.map(({ run, ...shown }) => ({
    ...shown,
    ...(shown.items ? { items: shown.items.map(({ run: _run, ...sub }) => sub) } : {}),
  })), at)
  const picked = items.flatMap((it) => it.items ?? [it]).find((it) => it.id && it.id === id)
  if (picked && picked.enabled !== false) picked.run()
  return true
})

// 키 입력 등 pty 채널은 앱에 들어 있는 터미널 창에서만
const terminalOnly = (channel, fn) => ipcMain.handle(channel, (e, ...args) =>
  (fromAppPage(e) && e.senderFrame === e.sender.mainFrame && terminal.isTerminalWindow(e.sender) ? fn(e, ...args) : null))
const MAX_INPUT = 1024 * 1024

terminalOnly('orbit:term-info', (e) => terminal.info(e.sender))
terminalOnly('orbit:term-create', (e, size) => {
  const { cols, rows, kind } = size || {}
  // kind 는 두 값만. 어느 AI 도구인지는 창을 열 때 main 이 정했어요
  return terminal.create(e.sender, { cols, rows, kind: kind === 'ai' ? 'ai' : 'powershell' })
})
terminalOnly('orbit:term-install', (e, size) => {
  const { cols, rows } = size || {}
  return terminal.installTool(e.sender, { cols, rows })
})
terminalOnly('orbit:term-write', (e, id, data) => {
  if (Number.isInteger(id) && typeof data === 'string' && data.length <= MAX_INPUT) terminal.write(e.sender, id, data)
})
terminalOnly('orbit:term-resize', (e, id, cols, rows) => {
  if (Number.isInteger(id)) terminal.resize(e.sender, id, cols, rows)
})
terminalOnly('orbit:term-kill', (e, id) => {
  if (Number.isInteger(id)) terminal.kill(e.sender, id)
})

// ── 권한: 카메라·마이크·화면 공유·알림은 Orbit 서버에만 ─────────────

function setupPermissions() {
  const ses = session.defaultSession
  // 요청한 프레임의 주소로만 판단해요. 주소를 모르면 거절해요 (창의 주소로 대신 믿지 않아요)
  const trusted = (origin) => !!origin && isAppUrl(origin)
  ses.setPermissionRequestHandler((_wc, permission, callback, details) => {
    callback(ALLOWED_PERMISSIONS.has(permission) && trusted(details.requestingUrl))
  })
  ses.setPermissionCheckHandler((_wc, permission, requestingOrigin) =>
    ALLOWED_PERMISSIONS.has(permission) && trusted(requestingOrigin))

  // 화면 공유(getDisplayMedia): 모니터가 하나여도 항상 사용자에게 확인하고 골라요
  ses.setDisplayMediaRequestHandler(async (request, callback) => {
    // callback 은 한 번만 불러요. 빈 응답({})은 요청을 거절하면서 예외를 던져서 여기서 삼켜요
    const answer = (streams) => {
      try { callback(streams) } catch { /* 거절·취소 */ }
    }
    if (!isAppUrl(request.securityOrigin || request.frame?.url || '')) {
      answer({})
      return
    }
    let pick
    try {
      pick = await pickShareSource(win)
    } catch (err) {
      console.warn('[share-picker]', err)
      pick = null
    }
    answer(pick ? { video: pick } : {})
  })
}

// ── 화면 공유 선택 창 ───────────────────────────────────────
// 앱 창 위에 투명한 창을 겹쳐서, 웹 화면의 팝업(모달)과 같은 모양(어두운 배경 + 가운데 카드)으로 그려요.
// 화면/창 탭 · 썸네일 격자 · 고른 표시 · 취소/공유 시작 (pages/share-picker.*)

let picker = null // { win, sources: Map(id → source), resolve, init }

async function pickShareSource(parent) {
  if (picker) { picker.win.focus(); return null } // 이미 열려 있으면 하나만
  const sources = await desktopCapturer.getSources({
    types: ['screen', 'window'], thumbnailSize: { width: 480, height: 270 }, fetchWindowIcons: true,
  })
  const screens = sources.filter((s) => s.id.startsWith('screen:'))
  const windows = sources.filter((s) => s.id.startsWith('window:') && s.name && s.name.trim())
  if (screens.length + windows.length === 0) return null

  const toItem = (s, name) => ({
    id: s.id,
    name,
    thumb: s.thumbnail && !s.thumbnail.isEmpty() ? s.thumbnail.toDataURL() : null,
    icon: s.appIcon && !s.appIcon.isEmpty() ? s.appIcon.resize({ width: 32, height: 32 }).toDataURL() : null,
  })
  const init = {
    theme: currentTheme,
    screens: screens.map((s, i) => toItem(s, screens.length === 1 ? '전체 화면' : `화면 ${i + 1}`)),
    windows: windows.map((s) => toItem(s, s.name)),
  }

  const owner = parent && !parent.isDestroyed() ? parent : win
  const bounds = owner.getContentBounds()
  const pwin = new BrowserWindow({
    ...bounds,
    parent: owner,
    modal: true,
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
    title: '화면 공유',
    webPreferences: {
      preload: path.join(__dirname, 'preload-picker.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: false,
    },
  })
  pwin.setMenuBarVisibility(false)
  // 선택 창 안에서는 다른 곳으로 이동하거나 새 창을 열지 않아요
  pwin.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  pwin.webContents.on('will-navigate', (e) => e.preventDefault())

  return new Promise((resolve) => {
    picker = { win: pwin, sources: new Map(sources.map((s) => [s.id, s])), resolve, init }
    const close = () => {
      if (!picker || picker.win !== pwin) return
      picker = null
      resolve(null)
    }
    pwin.on('closed', close)
    // 앱 창 크기가 바뀌면 같이 맞춰요
    const follow = () => { if (!pwin.isDestroyed() && !owner.isDestroyed()) pwin.setBounds(owner.getContentBounds()) }
    owner.on('resize', follow)
    owner.on('move', follow)
    pwin.on('closed', () => { owner.removeListener('resize', follow); owner.removeListener('move', follow) })
    pwin.once('ready-to-show', () => { pwin.show(); pwin.focus() })
    pwin.loadFile(path.join(PAGES, 'share-picker.html'))
  })
}

// 선택 창에서만 받아요
const fromPicker = (e) => !!picker && e.sender === picker.win.webContents && isBundledPage(e.senderFrame?.url || '', ['share-picker.html'])

ipcMain.handle('orbit:picker-init', (e) => (fromPicker(e) ? picker.init : null))
ipcMain.handle('orbit:picker-done', (e, id) => {
  if (!fromPicker(e)) return null
  const current = picker
  picker = null
  current.resolve((typeof id === 'string' && current.sources.get(id)) || null)
  if (!current.win.isDestroyed()) current.win.close()
  return true
})

// ── 트레이 · 메뉴 ──────────────────────────────────────────

function createTray() {
  tray = new Tray(nativeImage.createFromPath(TRAY_ICON))
  tray.setToolTip('Orbit')
  refreshTrayMenu()
  tray.on('click', showWindow)
}

function refreshTrayMenu() {
  if (!tray || tray.isDestroyed()) return
  const quits = closeAction() === 'quit'
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Orbit 열기', click: showWindow },
    ...changeServerItems(() => { showWindow(); loadPage('setup.html') }),
    { type: 'separator' },
    { label: '윈도우 시작할 때 켜기', type: 'checkbox', checked: app.getLoginItemSettings({ args: ['--hidden'] }).openAtLogin,
      click: (item) => app.setLoginItemSettings({ openAtLogin: item.checked, args: ['--hidden'] }) },
    {
      label: '창을 닫으면',
      submenu: [
        { label: '트레이로 숨기기', type: 'radio', checked: !quits, click: () => setCloseAction('tray') },
        { label: '완전히 끄기', type: 'radio', checked: quits, click: () => setCloseAction('quit') },
      ],
    },
    { type: 'separator' },
    { label: '종료', click: quit },
  ]))
}

/** 메뉴·단축키의 확대(1) · 축소(-1). 지금 보고 있는 창에 해요 */
const stepZoom = (dir) => (_item, target) => {
  const wc = target?.webContents
  if (wc) wc.setZoomLevel(zoom.stepZoom(wc.getZoomLevel(), dir))
}

function buildMenu() {
  return Menu.buildFromTemplate([
    {
      label: '파일',
      submenu: [
        ...changeServerItems(() => loadPage('setup.html')),
        { label: '처음 화면', accelerator: 'Alt+Home', click: () => openServer() },
        { label: '터미널 허용 취소', click: () => terminal.revoke() },
        { type: 'separator' },
        { label: '종료', accelerator: 'Ctrl+Q', click: quit },
      ],
    },
    {
      label: '편집',
      submenu: [
        { role: 'undo', label: '실행 취소' }, { role: 'redo', label: '다시 실행' }, { type: 'separator' },
        { role: 'cut', label: '잘라내기' }, { role: 'copy', label: '복사' }, { role: 'paste', label: '붙여넣기' },
        { role: 'selectAll', label: '모두 선택' },
      ],
    },
    {
      label: '보기',
      submenu: [
        { role: 'reload', label: '새로고침' },
        { label: '뒤로', accelerator: 'Alt+Left', click: () => win.webContents.navigationHistory.goBack() },
        { label: '앞으로', accelerator: 'Alt+Right', click: () => win.webContents.navigationHistory.goForward() },
        { type: 'separator' },
        { label: '확대', accelerator: 'CmdOrCtrl+Plus', click: stepZoom(1) },
        { label: '확대', accelerator: 'CmdOrCtrl+=', visible: false, acceleratorWorksWhenHidden: true, click: stepZoom(1) }, // Shift 없이 눌러도 돼요
        { label: '축소', accelerator: 'CmdOrCtrl+-', click: stepZoom(-1) },
        { role: 'resetZoom', label: '원래 크기' },
        { type: 'separator' },
        { role: 'togglefullscreen', label: '전체 화면' },
        { role: 'toggleDevTools', label: '개발자 도구' },
      ],
    },
    {
      label: '도움말',
      submenu: [
        { label: `Orbit 데스크톱 ${app.getVersion()}`, enabled: false },
        { label: '업데이트 확인…', click: () => updater.checkByUser() },
        { label: '설정 폴더 열기', click: () => shell.openPath(app.getPath('userData')) },
      ],
    },
  ])
}

/**
 * 상단 ≡ 버튼을 눌렀을 때 열리는 메뉴 항목 (기존 메뉴의 모든 항목을 한 번에 접근하기 쉽게 정리).
 * 그리는 건 popup.js (Orbit 모양). run 은 고르면 여기서 실행하고, 화면에는 보내지 않아요
 */
function popupMenuItems() {
  const wc = win && !win.isDestroyed() ? win.webContents : null
  if (!wc) return []
  const nav = wc.navigationHistory
  // 누를 때마다 더 커지지 않게 정해 둔 크기로 바꾸고, 지금 크기를 표시해요
  const zoomItem = (id, label, level) => ({
    id, label, checked: Math.abs(wc.getZoomLevel() - level) < 0.01, run: () => wc.setZoomLevel(level),
  })
  const sep = { type: 'separator' }
  return [
    { id: 'back', label: '뒤로', accel: 'Alt+←', enabled: nav.canGoBack(), run: () => nav.goBack() },
    { id: 'forward', label: '앞으로', accel: 'Alt+→', enabled: nav.canGoForward(), run: () => nav.goForward() },
    { id: 'reload', label: '새로고침', accel: 'Ctrl+R', run: () => wc.reload() },
    sep,
    { id: 'home', label: '처음 화면', accel: 'Alt+Home', run: () => openServer() },
    ...(config.serverFixed() ? [] : [{ id: 'server', label: '서버 주소 바꾸기…', run: () => loadPage('setup.html') }]),
    { id: 'term-revoke', label: '터미널 허용 취소', run: () => terminal.revoke() },
    sep,
    {
      type: 'group',
      label: '확대/축소',
      items: [
        zoomItem('zoom-out', '축소', zoom.SMALL),
        zoomItem('zoom-reset', '원래대로', zoom.NORMAL),
        zoomItem('zoom-in', '확대', zoom.LARGE),
      ],
    },
    {
      type: 'group',
      label: '창을 닫으면',
      items: [
        { id: 'close-tray', label: '트레이로', checked: closeAction() !== 'quit', run: () => setCloseAction('tray') },
        { id: 'close-quit', label: '완전히 끄기', checked: closeAction() === 'quit', run: () => setCloseAction('quit') },
      ],
    },
    { id: 'fullscreen', label: win.isFullScreen() ? '전체 화면 끝내기' : '전체 화면', accel: 'F11', run: () => win.setFullScreen(!win.isFullScreen()) },
    { id: 'devtools', label: '개발자 도구', accel: 'Ctrl+Shift+I', run: () => wc.toggleDevTools() },
    sep,
    { id: 'user-data', label: '설정 폴더 열기', run: () => shell.openPath(app.getPath('userData')) },
    { id: 'update', label: '업데이트 확인…', run: () => updater.checkByUser() },
    { type: 'note', label: `Orbit 데스크톱 ${app.getVersion()}` },
    sep,
    { id: 'quit', label: '종료', accel: 'Ctrl+Q', danger: true, run: quit },
  ]
}

/**
 * 저장하지 않은 내용이 있어서 화면이 닫기 · 새로 고침을 막았을 때. 앱에는 브라우저 확인창이 없어서 직접 물어봐요
 * (안 물어보면 눌러도 아무 일이 없고, 종료 중이었으면 그 뒤로 창 닫기가 트레이로 안 숨어요).
 * 이 사건은 기다려 주지 않아서 바로 답을 받는 창(Sync)을 써요
 */
function askBeforeUnload(wc, owner) {
  wc.on('will-prevent-unload', (e) => {
    if (owner.isDestroyed()) return
    if (!owner.isVisible()) owner.show() // 트레이에 숨은 채 종료하면 무엇이 막았는지 보이게
    const leave = dialog.showMessageBoxSync(owner, {
      type: 'warning',
      title: 'Orbit',
      message: '아직 저장하지 않은 내용이 있어요',
      detail: '지금 나가면 사라질 수 있어요. 그래도 나갈까요?',
      buttons: ['머무르기', '나가기'],
      defaultId: 0,
      cancelId: 0,
      noLink: true,
    }) === 1
    if (leave) e.preventDefault() // 막은 것을 무시하고 나가요
    else quitting = false // 종료를 그만뒀어요
  })
}

function quit() {
  quitting = true
  app.quit()
}

app.on('before-quit', () => {
  quitting = true
})
// 여기까지 오면 정말 꺼져요. 종료를 그만둘 수 있는 before-quit 에서 끄면 하던 작업만 사라져요
app.on('will-quit', () => terminal.killAll())
app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})
app.on('activate', showWindow) // macOS: 독 아이콘 클릭

// 자동 테스트용: 개발 실행(npm start)에서만, ORBIT_SELFTEST=파일.png 면 화면을 찍고 꺼요
if (!app.isPackaged && process.env.ORBIT_SELFTEST) {
  app.whenReady().then(() => {
    if (process.env.ORBIT_SELFTEST_SETUP) { // 서버 주소 화면에 주소를 넣고 "연결" 누르기
      setTimeout(() => win.webContents.executeJavaScript(
        `document.getElementById('url').value = ${JSON.stringify(process.env.ORBIT_SELFTEST_SETUP)};
         document.getElementById('ok').click()`), 2000)
    }
    if (process.env.ORBIT_SELFTEST_JS) { // 웹 페이지 안에서 코드 실행 (예: 권한 확인)
      setTimeout(async () => console.log('SELFTEST js=' + JSON.stringify(
        await win.webContents.executeJavaScript(process.env.ORBIT_SELFTEST_JS).catch((e) => 'error: ' + e.message))), 4000)
    }
    setTimeout(async () => {
      try {
        const img = await win.webContents.capturePage()
        require('node:fs').writeFileSync(process.env.ORBIT_SELFTEST, img.toPNG())
        console.log('SELFTEST url=' + win.webContents.getURL() + ' title=' + win.getTitle())
      } finally {
        quit()
      }
    }, Number(process.env.ORBIT_SELFTEST_WAIT || 6000))
  })
}
