// 첫 문장이 실제로 몇 번 가는지: electron · node-pty · where 를 가짜로 끼우고 terminal.js 를 그대로 써요.
// 아무것도 실행하지 않고, 라이브러리 설치 없이 돌아요
const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const Module = require('node:module')
const childProcess = require('node:child_process')

// 홈 · 설치 위치를 빈 임시 폴더로. 이 PC 에 깔린 Claude 를 찾지 않아요
const work = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-term-'))
const made = (name) => {
  const dir = path.join(work, name)
  fs.mkdirSync(dir)
  return dir
}
const home = made('home')
Object.assign(process.env, { HOME: home, USERPROFILE: home, APPDATA: home, LOCALAPPDATA: home })
const bin = made('bin')
const exeOf = (command) => path.join(bin, `${command}.exe`)
for (const command of ['claude', 'codex', 'agy']) fs.writeFileSync(exeOf(command), '')
const claudeExe = exeOf('claude')
test.after(() => fs.rmSync(work, { recursive: true, force: true })) // 시험이 만든 임시 폴더만

let installed = true
childProcess.execFile = (_file, [command], _options, done) =>
  setImmediate(() => (installed ? done(null, `${exeOf(command)}\r\n`) : done(new Error('not found'), '')))

const opened = []
class BrowserWindow {
  constructor() {
    const handlers = {}
    const on = (name, fn) => (handlers[name] ||= []).push(fn)
    const emit = (name) => (handlers[name] || []).forEach((fn) => fn({}))
    this.destroyed = false
    this.webContents = { on, once: on, send() {}, setWindowOpenHandler() {}, isDestroyed: () => this.destroyed }
    this.on = on
    this.once = on
    this.destroy = () => {
      this.destroyed = true
      emit('destroyed')
      emit('closed')
    }
    opened.push(this)
  }
  isDestroyed() { return this.destroyed }
  removeMenu() {}
  setMenuBarVisibility() {}
  loadFile() {}
  focus() {}
}

const spawned = []
let spawnError = false
const pty = {
  spawn(file, args, options) {
    if (spawnError) {
      spawnError = false
      throw new Error('spawn 실패')
    }
    const proc = { file, args, cwd: options.cwd, onData() {}, onExit(cb) { this.exit = (exitCode) => cb({ exitCode }) }, write() {}, resize() {}, kill() {} }
    spawned.push(proc)
    return proc
  },
}

const userData = made('userData')
const fakes = { electron: { app: { getPath: () => userData }, BrowserWindow, dialog: {}, screen: {} }, 'node-pty': pty }
const load = Module._load
Module._load = function (request, ...rest) {
  return Object.hasOwn(fakes, request) ? fakes[request] : load.call(this, request, ...rest)
}
const terminal = require('../src/terminal')
terminal.setDialog(async () => ({ response: 0, checkboxChecked: false }))

const PROMPT = '첫 문장'
let count = 0
/** 새 폴더 창 하나 (앞 시험의 창은 닫아요) */
function launchWindow(mode = 'claude') {
  terminal.revoke()
  installed = true
  const folder = made(`project-${++count}`)
  terminal.openAllowed({ id: `s|launch|${folder}`, folder, mode, firstPrompt: PROMPT })
  return { wc: opened.at(-1).webContents, folder }
}
async function run(wc, kind = 'ai') {
  const id = await terminal.create(wc, { cols: 80, rows: 24, kind })
  return { id, proc: spawned.at(-1) }
}
const sent = (proc) => proc.args.includes(PROMPT)

test('처음 켤 때 한 번만', async () => {
  const { wc, folder } = launchWindow()
  const shell = await run(wc, 'powershell')
  assert.equal(sent(shell.proc), false)
  const first = await run(wc)
  assert.deepEqual([first.proc.file, first.proc.args, first.proc.cwd], [claudeExe, [PROMPT], folder])
  assert.deepEqual((await run(wc)).proc.args, [])
})

test('코드 1 로 스스로 끝나면 다시 켤 때 한 번 더, 0 이면 아니에요', async () => {
  const { wc } = launchWindow()
  ;(await run(wc)).proc.exit(1)
  const again = await run(wc)
  assert.equal(sent(again.proc), true)
  again.proc.exit(0)
  assert.equal(sent((await run(wc)).proc), false)
})

test('글을 입력한 뒤에는 코드 1 이어도 안 보내요', async () => {
  const { wc } = launchWindow()
  const picked = await run(wc)
  terminal.write(wc, picked.id, '\x1b[B')
  terminal.write(wc, picked.id, '\r')
  picked.proc.exit(1)
  const typed = await run(wc)
  assert.equal(sent(typed.proc), true, '고르기만 한 것은 입력이 아니에요')
  terminal.write(wc, typed.id, 'hello')
  typed.proc.exit(1)
  assert.equal(sent((await run(wc)).proc), false)
})

test('우리가 끈 뒤에는 안 보내요', async () => {
  const { wc } = launchWindow()
  const first = await run(wc)
  terminal.kill(wc, first.id)
  first.proc.exit(1) // 끈 뒤에 늦게 온 종료
  assert.equal(sent((await run(wc)).proc), false)
})

test('켜다가 실패하면 남아 있어요', async () => {
  const { wc } = launchWindow()
  spawnError = true
  await assert.rejects(run(wc), /spawn 실패/)
  assert.equal(sent((await run(wc)).proc), true)
})

test('Claude 가 없으면 남아 있고, 설치 스크립트에는 안 넣어요', async () => {
  const { wc } = launchWindow()
  installed = false
  const before = spawned.length
  assert.equal((await run(wc)).id, 'TOOL_MISSING')
  assert.equal(spawned.length, before)
  assert.ok(Number.isInteger(await terminal.installTool(wc, { cols: 80, rows: 24 })))
  assert.equal(spawned.at(-1).args.join(' ').includes(PROMPT), false)
  spawned.at(-1).exit(1)
  installed = true
  assert.equal(sent((await run(wc)).proc), true)
})

test('새 폴더 창은 폴더가 없어지면 켜지 않아요', async () => {
  const { wc, folder } = launchWindow()
  fs.rmdirSync(folder)
  const before = spawned.length
  assert.equal((await run(wc)).id, null)
  assert.equal((await run(wc, 'powershell')).id, null)
  assert.equal(spawned.length, before)
})

test('일반 창: open 은 firstPrompt 를 받지 않고, 폴더가 없어지면 홈 폴더', async () => {
  terminal.revoke()
  const folder = made('team')
  assert.deepEqual(await terminal.open({ origin: 'https://o.example', key: 'k', folder, mode: 'claude', firstPrompt: PROMPT }), { ok: true })
  const { webContents: wc } = opened.at(-1)
  assert.deepEqual((await run(wc)).proc.args, [])
  fs.rmdirSync(folder)
  assert.equal((await run(wc)).proc.cwd, os.homedir())
})

test('Codex · agy: 고른 도구로 켜고, 도구에 맞게 첫 문장을 넘겨요', async () => {
  for (const [tool, args, name] of [['codex', [PROMPT], 'Codex'], ['agy', ['-i', PROMPT], 'Antigravity (agy)']]) {
    const { wc, folder } = launchWindow(tool)
    assert.deepEqual([terminal.info(wc).tab, terminal.info(wc).tool.name], ['ai', name])
    const first = await run(wc)
    assert.deepEqual([first.proc.file, first.proc.args, first.proc.cwd], [exeOf(tool), args, folder])
    // 믿는지 묻는 창에서 거절하면 코드 0 으로 끝나요. 다시 켜면 첫 문장이 또 들어가요
    first.proc.exit(0)
    const again = await run(wc)
    assert.deepEqual(again.proc.args, args)
    terminal.write(wc, again.id, 'hello')
    again.proc.exit(0)
    assert.deepEqual((await run(wc)).proc.args, [])
  }
})

test('모르는 도구 이름으로는 AI 를 바로 켜지 않아요', () => {
  for (const mode of ['cmd', '__proto__', 'constructor', ['codex'], null]) {
    const { wc } = launchWindow(mode)
    assert.deepEqual([terminal.info(wc).tab, terminal.info(wc).tool.short], ['powershell', 'Claude'])
  }
})

test('설치: 고른 도구의 공식 명령만', async () => {
  const { TOOLS } = require('../src/tools')
  for (const tool of Object.keys(TOOLS)) {
    const { wc } = launchWindow(tool)
    installed = false
    assert.ok(Number.isInteger(await terminal.installTool(wc, { cols: 80, rows: 24 })))
    assert.equal(spawned.at(-1).args.at(-1), TOOLS[tool].install.script)
  }
})

test('웹에 알려 주는 도구 목록은 tools.js 와 같아요', () => {
  let shown
  fakes.electron.contextBridge = { exposeInMainWorld: (_name, api) => { shown = api } }
  require('../src/preload')
  assert.deepEqual(shown.launch.tools, Object.keys(require('../src/tools').TOOLS))
})
