// 자동 업데이트 (electron-updater)
// - 설치한 앱(Orbit-버전-setup.exe)만 해요. 포터블·개발 실행(npm start)은 다운로드 페이지에서 새 버전을 받아요
// - 업데이트 주소는 빌드할 때 정해져요 (package.json build.publish → 앱 안의 app-update.yml).
//   서버 주소를 다른 곳으로 바꿔도 업데이트는 그 주소에서 받지 않아요 (앱 실행 파일을 아무 서버나 바꾸지 못하게)
// - 켜질 때와 6시간마다 확인해서, 새 버전이 있으면 뒤에서 받아 둬요. 다 받으면 "다시 시작" 을 물어보고,
//   나중에를 고르면 앱을 끌 때 설치돼요. 받은 파일은 latest.yml 의 sha512 와 맞아야 설치해요
// - 기록: %APPDATA%\Orbit\update.log
const { app, Notification, BrowserWindow } = require('electron')
const fs = require('node:fs')
const path = require('node:path')
const popup = require('./popup')

const CHECK_EVERY_MS = 6 * 60 * 60 * 1000
const LOG_MAX_BYTES = 256 * 1024

let updater = null // electron-updater 의 autoUpdater (설치한 앱에서만 불러요)
let ready = null // 다 받은 새 버전 정보
let asked = null // 이미 물어본 버전 (같은 버전은 한 번만 물어봐요)
let waitingShow = false // 창이 보일 때 물어보려고 기다리는 중
let notified = null // 알림을 띄운 버전
let shownOnce = false // 창이 한 번이라도 보였는지 (그 뒤에 숨었으면 트레이에 있는 거예요)
let beforeInstall = () => {}
let getWindow = () => null

function enabled() {
  return app.isPackaged && process.platform === 'win32' && !process.env.PORTABLE_EXECUTABLE_DIR
}

function log(...parts) {
  const line = `${new Date().toISOString()} ${parts.join(' ')}\n`
  try {
    const file = path.join(app.getPath('userData'), 'update.log')
    if (fs.existsSync(file) && fs.statSync(file).size > LOG_MAX_BYTES) fs.renameSync(file, file + '.old')
    fs.appendFileSync(file, line)
  } catch {
    // 기록을 못 남겨도 업데이트는 계속해요
  }
}

/**
 * @param {{ getWindow: () => BrowserWindow|null, beforeInstall: () => void }} options
 *   beforeInstall: 설치하려고 앱을 끄기 직전에 불러요 (창 닫기 → 트레이로 숨기를 풀어야 진짜로 꺼져요)
 */
function setup(options) {
  getWindow = options.getWindow
  beforeInstall = options.beforeInstall
  if (!enabled()) return
  getWindow()?.once('show', () => { shownOnce = true })

  updater = require('electron-updater').autoUpdater
  updater.autoDownload = true
  updater.autoInstallOnAppQuit = true
  updater.logger = { info: (m) => log('info', m), warn: (m) => log('warn', m), error: (m) => log('error', m), debug: () => {} }

  updater.on('update-available', (info) => log('available', info.version))
  updater.on('update-not-available', (info) => log('latest', info.version))
  updater.on('error', (err) => log('error', err?.message || String(err)))
  updater.on('update-downloaded', (info) => {
    log('downloaded', info.version)
    ready = info
    offer(info)
  })

  check()
  setInterval(check, CHECK_EVERY_MS).unref?.()
}

function check() {
  if (!updater) return Promise.resolve(null)
  return updater.checkForUpdates().catch((err) => {
    log('check-failed', err?.message || String(err))
    return null
  })
}

function installNow() {
  if (!updater || !ready) return
  log('install', ready.version)
  beforeInstall()
  // 조용히 설치하고(isSilent) 설치가 끝나면 다시 켜요(isForceRunAfter)
  setImmediate(() => updater.quitAndInstall(true, true))
}

/**
 * 새 버전을 다 받았어요: 창이 보이면 바로 물어봐요.
 * 창이 안 보이면(켜지는 중이거나 트레이에 숨어 있으면) 창이 보일 때 물어봐요.
 * 트레이에 숨어 있을 때는 알림도 띄워요 (누르면 바로 다시 시작)
 */
function offer(info) {
  if (asked === info.version) return
  const win = getWindow()
  if (!win || win.isDestroyed()) return
  if (win.isVisible()) {
    asked = info.version
    ask(win, info)
    return
  }
  if (!waitingShow) {
    waitingShow = true
    win.once('show', () => {
      waitingShow = false
      setTimeout(() => offer(info), 800)
    })
  }
  // 켜지는 중이면 곧 창이 뜨니까 알림은 안 띄워요. 트레이에 숨어 있을 때만
  const inTray = process.argv.includes('--hidden') || shownOnce
  if (inTray && notified !== info.version && Notification.isSupported()) {
    notified = info.version
    const n = new Notification({ title: 'Orbit 업데이트 준비 완료', body: `새 버전 ${info.version} 을 받았어요. 눌러서 지금 다시 시작하거나, 앱을 끌 때 설치돼요.` })
    n.on('click', installNow)
    n.show()
  }
}

async function ask(win, info) {
  const { response } = await popup.showMessage(win, {
    type: 'info',
    title: 'Orbit 업데이트',
    message: `새 버전 ${info.version} 을 받았어요`,
    detail: `지금 버전은 ${app.getVersion()} 이에요. 다시 시작하면 바로 새 버전으로 바뀌어요.\n나중에를 고르면 앱을 끌 때 설치돼요.`,
    buttons: ['지금 다시 시작', '나중에'],
    defaultId: 0,
    cancelId: 1,
    noLink: true,
  })
  if (response === 0) installNow()
}

/** 메뉴 → 업데이트 확인 */
async function checkByUser() {
  const win = BrowserWindow.getFocusedWindow() || getWindow()
  const show = (message, detail) => popup.showMessage(win, { type: 'info', title: 'Orbit 업데이트', message, detail })
  if (!enabled()) {
    await show('설치한 앱에서만 자동 업데이트돼요', '포터블·개발 실행은 다운로드 페이지(/download)에서 새 버전을 받아 주세요.')
    return
  }
  if (ready) {
    asked = null
    offer(ready)
    return
  }
  const result = await check()
  if (!result) {
    await show('업데이트를 확인하지 못했어요', '인터넷 연결을 확인하고 잠시 뒤에 다시 해 주세요. 기록: 설정 폴더의 update.log')
  } else if (result.isUpdateAvailable) {
    await show(`새 버전 ${result.updateInfo.version} 을 받고 있어요`, '다 받으면 다시 시작할지 물어볼게요.')
  } else {
    await show('최신 버전이에요', `지금 버전: ${app.getVersion()}`)
  }
}

module.exports = { setup, checkByUser }
