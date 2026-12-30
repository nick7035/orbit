// 터미널: 앱에 들어 있는 별도 창(pages/terminal.html)에서만 PowerShell·AI 도구(tools.js)를 써요 (main 프로세스)
// Orbit 서버에서 받은 웹 화면은 오염될 수 있다고 봐요. 웹 화면은 "창 열어 줘"만 할 수 있고 키 입력은 보낼 수 없어요.
const { BrowserWindow, dialog, screen } = require('electron')
const { execFile } = require('node:child_process')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const pty = require('node-pty')
const config = require('./config')
const { toolCommand, isTextInput, keepsPrompt } = require('./launch-files')
const { TOOLS, toolId } = require('./tools')

const MAX_WINDOWS = 4
// 창 하나에 종류(kind)마다 하나씩: PowerShell 1개 + AI 도구 1개 (어느 도구인지는 창 기록의 tool)
const KINDS = new Set(['powershell', 'ai'])
// PATH 나 작업 폴더에 있는 가짜 powershell.exe 가 실행되지 않게 전체 경로로
const SHELL = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe')
const SYSTEM32 = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32')
const WHERE = path.join(SYSTEM32, 'where.exe')
const PAGE = path.join(__dirname, 'pages', 'terminal.html')

const sessions = new Map() // id → { proc, wc, kind, prompt, typed }
const windows = new Map() // 서버·key·폴더 → { win, folder, theme }
const watched = new WeakSet()
let nextId = 1
let asking = false
let revokes = 0 // "터미널 허용 취소"를 누른 횟수
let showDialog = (win, options) => dialog.showMessageBox(win, options)

/** 테스트에서 확인창을 바꿔 끼워요 */
function setDialog(fn) {
  showDialog = fn
}

// ── pty ───────────────────────────────────────────────────

const clamp = (n, fallback) => (Number.isInteger(n) ? Math.min(500, Math.max(2, n)) : fallback)

function isDirectory(p) {
  try {
    return typeof p === 'string' && p !== '' && fs.statSync(p).isDirectory()
  } catch {
    return false
  }
}

function send(wc, channel, ...args) {
  if (!wc.isDestroyed()) wc.send(channel, ...args)
}

/** 창을 새로 고치거나, 화면이 죽거나, 닫히면 그 창의 터미널을 꺼요 */
function watch(wc) {
  if (watched.has(wc)) return
  watched.add(wc)
  wc.on('did-start-navigation', (details) => {
    if (details.isMainFrame && !details.isSameDocument) killAll(wc)
  })
  wc.on('render-process-gone', () => killAll(wc))
  wc.once('destroyed', () => killAll(wc))
}

function recordOf(wc) {
  return [...windows.values()].find((w) => !w.win.isDestroyed() && w.win.webContents === wc) || null
}

const inside = (child, parent) => {
  const rel = path.relative(path.resolve(parent), path.resolve(child))
  return rel === '' || (!rel.startsWith('..') && !path.isAbsolute(rel))
}

/**
 * AI 도구의 실행 파일을 전체 경로로 찾아요. 작업 폴더에 있는 가짜 claude.exe/.cmd 가 걸리지 않게
 * 홈 폴더에서 where 를 실행하고, 작업 폴더나 홈 폴더 바로 아래에 있는 결과는 버려요.
 */
async function findTool(tool, folder) {
  const home = os.homedir()
  // where 는 PATH 가 느리면 몇 초 걸려요. 기다리는 동안 앱 전체가 멈추지 않게 따로 돌려요
  const found = await new Promise((resolve) => {
    execFile(WHERE, [TOOLS[tool].command], { cwd: home, encoding: 'utf8', timeout: 5000, windowsHide: true }, (err, out) => {
      // 못 찾으면 where 가 오류 코드로 끝나요
      resolve(err ? [] : String(out).split(/\r?\n/).map((l) => l.trim()).filter(Boolean))
    })
  })
  // 앱이 켜진 뒤에 설치했거나 PATH 가 아직 반영되지 않은 경우를 위해 알려진 설치 위치도 봐요
  found.push(...TOOLS[tool].places({ home, roaming: process.env.APPDATA, local: process.env.LOCALAPPDATA }).filter(Boolean))
  const ok = found.filter((f) => path.isAbsolute(f)
    && /\.(exe|cmd|bat)$/i.test(f)
    && fs.existsSync(f)
    && !(isDirectory(folder) && inside(f, folder))
    && path.dirname(path.resolve(f)).toLowerCase() !== home.toLowerCase())
  return ok.find((f) => /\.exe$/i.test(f)) || ok[0] || null
}

/**
 * 폴더는 창을 열 때 main 이 정한 것만 써요 (화면이 경로를 보내지 않아요).
 * 반환: 세션 번호 · AI 도구를 못 찾으면 'TOOL_MISSING' · 열 수 없으면 null
 */
async function create(wc, { cols, rows, kind } = {}) {
  let record = recordOf(wc)
  if (!record) return null
  if (!KINDS.has(kind)) kind = 'powershell'
  let file = SHELL
  let args = ['-NoLogo']
  let prompt = null
  if (kind === 'ai') {
    const tool = TOOLS[record.tool]
    const exe = await findTool(record.tool, record.folder)
    record = recordOf(wc) // 찾는 동안 창이 닫혔을 수 있어요
    if (!record) return null
    if (!exe) return 'TOOL_MISSING'
    prompt = record.firstPrompt || null
    // .cmd 를 cmd /c 에 그대로 넘기면 경로 속 & | ^ 를 명령으로 읽어요.
    // PowerShell 작은따옴표 문자열은 아무것도 풀지 않으니 그 안에 넣어 실행해요 (toolCommand)
    ;({ file, args } = toolCommand(exe, SHELL, prompt ? tool.promptArgs(prompt) : []))
  }
  return spawnSession(wc, record, kind, file, args, cols, rows, prompt)
}

/** prompt: args 에 첫 문장을 넣었을 때만 (설치 스크립트에는 안 넣어요) */
function spawnSession(wc, record, kind, file, args, cols, rows, prompt = null) {
  // 새로 만든 폴더의 창은 그 폴더가 없어지면 홈에서 켜지 않아요 (확인받지 않은 곳이에요)
  const exists = isDirectory(record.folder) // 한 번만 봐요. 두 번 보면 그 사이에 없어질 수 있어요
  if (record.strict && !exists) return null
  const cwd = exists ? record.folder : os.homedir()
  // 같은 종류가 이미 있으면 그것만 새로 시작 (다른 종류는 그대로 둬요)
  for (const [oid, s] of [...sessions]) {
    if (s.wc === wc && s.kind === kind) kill(wc, oid)
  }
  watch(wc)
  const id = nextId++
  const proc = pty.spawn(file, args, {
    name: 'xterm-256color',
    cwd,
    cols: clamp(cols, 80),
    rows: clamp(rows, 24),
    env: process.env,
  })
  // 첫 문장은 한 번만. 켜다가 실패하면(위의 예외) 남아 있어요
  if (prompt) record.firstPrompt = null
  const session = { proc, wc, kind, prompt, typed: false }
  sessions.set(id, session)
  proc.onData((chunk) => {
    if (sessions.has(id)) send(wc, 'orbit:term-data', id, chunk)
  })
  proc.onExit(({ exitCode }) => {
    // 우리가 끈 것은 kill 에서 이미 지워서 여기 안 들어와요
    if (!sessions.delete(id)) return
    if (keepsPrompt({ ...session, exitCode, quitsWithZero: TOOLS[record.tool].quitsWithZero })) record.firstPrompt = session.prompt
    send(wc, 'orbit:term-exit', id, exitCode)
  })
  return id
}

// 설치 명령은 앱 안에 고정해요 (tools.js). 화면(웹·터미널 창)은 명령을 보낼 수 없어요
let installAsking = false

/**
 * AI 탭의 "설치하기". 앱 확인창에서 사용자가 허용하면 같은 탭에서 공식 설치 스크립트를 실행해요.
 * 반환: 세션 번호 · 'ALREADY'(이미 설치됨) · 'DENIED' · 'BUSY' · null
 */
async function installTool(wc, { cols, rows } = {}) {
  const record = recordOf(wc)
  if (!record) return null
  const { name, install } = TOOLS[record.tool]
  if (await findTool(record.tool, record.folder)) return 'ALREADY'
  if (!recordOf(wc)) return null
  if (installAsking) return 'BUSY'
  installAsking = true
  try {
    const { response } = await showDialog(record.win, {
      type: 'question',
      title: `${name} 설치`,
      message: `${name} 를 이 PC 에 설치할까요?`,
      detail: `${install.by} 공식 설치 스크립트를 내려받아 실행해요.\n\n실행할 명령:\n${install.script}\n\n관리자 권한은 필요 없어요. 설치가 끝나면 처음 한 번 로그인해야 해요.`,
      buttons: ['설치', '취소'],
      defaultId: 1,
      cancelId: 1,
      noLink: true,
    })
    if (response !== 0) return 'DENIED'
  } finally {
    installAsking = false
  }
  if (!recordOf(wc)) return null
  return spawnSession(wc, record, 'ai', SHELL, ['-NoLogo', '-NoProfile', '-Command', install.script], cols, rows)
}

function own(wc, id) {
  const s = sessions.get(id)
  return s && s.wc === wc ? s : null
}

function write(wc, id, data) {
  const s = own(wc, id)
  if (!s) return
  if (s.prompt && isTextInput(data)) s.typed = true
  s.proc.write(data)
}

function resize(wc, id, cols, rows) {
  own(wc, id)?.proc.resize(clamp(cols, 80), clamp(rows, 24))
}

function kill(wc, id) {
  const s = own(wc, id)
  if (!s) return
  sessions.delete(id)
  try {
    s.proc.kill()
  } catch {
    // 이미 꺼진 경우
  }
}

/** wc 를 안 주면 전부 (앱이 끝날 때) */
function killAll(wc) {
  for (const [id, s] of [...sessions]) {
    if (!wc || s.wc === wc) kill(s.wc, id)
  }
}

// ── 창 ────────────────────────────────────────────────────

const isTerminalWindow = (wc) => !!recordOf(wc)

function info(wc) {
  const record = recordOf(wc)
  if (!record) return null
  const { name, short, install, note } = TOOLS[record.tool]
  return { folder: record.folder, theme: record.theme, tab: record.mode ? 'ai' : 'powershell', tool: { name, short, script: install.script, note } }
}

function createWindow(id, folder, theme, mode, bounds, firstPrompt) {
  const dark = theme === 'dark'
  const win = new BrowserWindow({
    width: 900,
    height: 520,
    ...(bounds || {}),
    minWidth: 420,
    minHeight: 240,
    title: `Orbit 터미널 — ${folder}`,
    icon: path.join(__dirname, 'assets', 'icon.png'),
    backgroundColor: dark ? '#17171c' : '#ffffff',
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'hidden',
    ...(process.platform !== 'darwin' ? {
      titleBarOverlay: {
        color: dark ? '#202027' : '#f2f4f6',
        symbolColor: dark ? '#b0b8c1' : '#4e5968',
        height: 40,
      },
    } : {}),
    autoHideMenuBar: false,
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload-terminal.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: false,
    },
  })
  // 메뉴의 새로 고침·확대 단축키가 터미널 입력을 가로채지 않게
  win.removeMenu()
  win.setMenuBarVisibility(false)
  win.on('page-title-updated', (e) => e.preventDefault())
  // 이 창은 터미널 화면에서 벗어나지 않아요
  win.webContents.on('will-navigate', (e) => e.preventDefault())
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  // mode 가 없으면 PowerShell 탭부터 보여 주고, AI 탭은 Claude 예요
  const record = { win, folder, theme, mode, tool: mode || 'claude', firstPrompt, strict: !!firstPrompt }
  windows.set(id, record)
  win.on('closed', () => {
    if (windows.get(id) === record) windows.delete(id)
  })
  win.once('ready-to-show', () => win.show())
  win.loadFile(PAGE)
}

/**
 * "Claude와 같이 보기": 터미널 창을 메인 창 오른쪽에 붙여요 (화면을 나눈 것처럼).
 * 오른쪽에 자리가 없으면 메인 창 폭을 줄여요. 열 때 한 번만 맞추고 그 뒤는 따라가지 않아요.
 */
function dockBounds(parent) {
  if (!parent || parent.isDestroyed()) return null
  // 최소화한 창의 좌표는 화면 밖이고, 전체 화면은 unmaximize 로 풀리지 않아요
  if (parent.isMinimized()) parent.restore()
  if (parent.isFullScreen()) parent.setFullScreen(false)
  const wa = screen.getDisplayMatching(parent.getBounds()).workArea
  const width = Math.min(720, Math.max(480, Math.round(wa.width * 0.4)))
  const b = parent.getBounds()
  if (!parent.isMaximized() && b.x + b.width + width <= wa.x + wa.width) {
    return { x: b.x + b.width, y: b.y, width, height: b.height }
  }
  if (parent.isMaximized()) parent.unmaximize()
  parent.setBounds({ x: wa.x, y: wa.y, width: wa.width - width, height: wa.height })
  return { x: wa.x + wa.width - width, y: wa.y, width, height: wa.height }
}

/**
 * 웹 화면의 "터미널 열기". origin 과 folder 는 main 이 확인한 값이에요.
 * 처음 보는 서버면 앱 확인창에서 사용자가 허용해야 열려요.
 */
async function open({ parent, origin, key, folder, mode }) {
  mode = mode === 'claude' ? 'claude' : null
  if (!folder) return { ok: false, reason: 'NO_FOLDER' }
  const id = `${origin}|${key}|${folder}`
  const existing = windows.get(id)
  if (existing && !existing.win.isDestroyed()) {
    if (existing.win.isMinimized()) existing.win.restore()
    // "Claude와 같이 보기" 로 다시 열면 이미 열린 창도 메인 창 옆에 붙이고 Claude 탭으로 바꿔요
    if (mode === 'claude' && parent && !parent.isDestroyed()) existing.win.setBounds(dockBounds(parent))
    existing.win.show()
    if (mode === 'claude') {
      existing.mode = 'claude'
      existing.win.webContents.send('orbit:term-show', 'ai')
    }
    existing.win.focus()
    return { ok: true }
  }
  if (!hasRoom()) return { ok: false, reason: 'TOO_MANY' }

  const allowed = await allowOrigin({ parent, origin, folder })
  if (!allowed.ok) return allowed
  openAllowed({ id, folder, mode, parent })
  return { ok: true }
}

const hasRoom = () => windows.size < MAX_WINDOWS

/** 처음 보는 서버면 앱 확인창에서 허용을 받아요. folder 가 없으면(아직 안 만든 폴더) 그 줄을 빼요 */
async function allowOrigin({ parent, origin, folder }) {
  if (config.get().terminalAllowedOrigins?.includes(origin)) return { ok: true }
  if (asking) return { ok: false, reason: 'BUSY' }
  asking = true
  try {
    const { response, checkboxChecked } = await showDialog(parent, {
      type: 'warning',
      title: '터미널',
      message: '이 서버가 내 PC 에서 터미널(PowerShell·AI 도구)을 열려고 해요',
      detail: `서버: ${origin}${folder ? `\n폴더: ${folder}` : ''}\n\n믿을 수 있는 팀 서버일 때만 허용하세요. 터미널에서는 이 PC 의 파일을 바꾸거나 프로그램을 실행할 수 있어요.`,
      buttons: ['허용', '취소'],
      defaultId: 1,
      cancelId: 1,
      noLink: true,
      checkboxLabel: '이 서버는 다시 묻지 않기',
      checkboxChecked: true,
    })
    if (response !== 0) return { ok: false, reason: 'DENIED' }
    if (checkboxChecked) {
      config.set({ terminalAllowedOrigins: [...(config.get().terminalAllowedOrigins || []), origin] })
    }
  } finally {
    asking = false
  }
  return { ok: true }
}

/**
 * 허용을 확인한 뒤 창을 열어요. mode 는 처음 보여 줄 AI 도구(tools.js) 또는 null. firstPrompt(그 도구를 처음 켤 때 보낼 말)는 main 안에서만 넘겨요.
 * open 과 화면은 보낼 수 없어요
 */
function openAllowed({ id, folder, mode: wanted, parent, firstPrompt }) {
  const mode = toolId(wanted)
  // 같은 이름의 폴더를 지우고 다시 만들면 앞 창과 이름이 겹칠 수 있어요. 앞 창은 그대로 둬요
  let key = id
  while (firstPrompt && windows.has(key)) key += '|2'
  // 터미널 창은 Orbit 테마와 상관없이 항상 다크 (사용자 결정)
  createWindow(key, folder, 'dark', mode, mode ? dockBounds(parent) : null, firstPrompt)
}

/** 메뉴 "터미널 허용 취소": 허용한 서버를 잊고 터미널 창을 모두 닫아요 */
function revoke() {
  revokes += 1
  config.set({ terminalAllowedOrigins: [] })
  for (const { win } of [...windows.values()]) {
    if (!win.isDestroyed()) win.destroy()
  }
}

const revokeCount = () => revokes
const confirm = (win, options) => showDialog(win, options)

module.exports = { open, allowOrigin, openAllowed, hasRoom, confirm, revokeCount, revoke, info, isTerminalWindow, create, installTool, write, resize, kill, killAll, setDialog }
