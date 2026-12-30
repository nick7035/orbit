const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { isInstalled, copyIcon, pointShortcuts, keepShortcutIcons } = require('../src/app-icon')

const EXE = 'C:\\Programs\\Orbit\\Orbit.exe'

/** 임시 폴더. 시험이 끝나면 지워요 */
function temp(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-icon-'))
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }))
  return dir
}

test('설치한 윈도우 앱에서만 해요', () => {
  const app = { isPackaged: true }
  assert.equal(isInstalled({ app, platform: 'win32', env: {} }), true)
  assert.equal(isInstalled({ app, platform: 'darwin', env: {} }), false)
  assert.equal(isInstalled({ app: { isPackaged: false }, platform: 'win32', env: {} }), false)
  assert.equal(isInstalled({ app, platform: 'win32', env: { PORTABLE_EXECUTABLE_FILE: 'x' } }), false)
  assert.equal(isInstalled({ app, platform: 'win32', env: { PORTABLE_EXECUTABLE_DIR: 'x' } }), false)
})

test('아이콘을 내용 이름으로 복사하고, 같은 크기면 다시 쓰지 않아요', (t) => {
  const dir = temp(t)
  const source = path.join(dir, 'icon.ico')
  fs.writeFileSync(source, 'ICON')
  const out = path.join(dir, 'data')

  const target = copyIcon(source, out)
  assert.match(path.basename(target), /^icon-[0-9a-f]{8}\.ico$/)
  assert.equal(fs.readFileSync(target, 'utf8'), 'ICON')
  fs.writeFileSync(target, 'KEEP') // 크기가 같으면 그대로
  assert.equal(copyIcon(source, out), target)
  assert.equal(fs.readFileSync(target, 'utf8'), 'KEEP')
  fs.writeFileSync(target, '') // 쓰다 만 파일은 다시 만들어요
  copyIcon(source, out)
  assert.equal(fs.readFileSync(target, 'utf8'), 'ICON')
  assert.deepEqual(fs.readdirSync(out), [path.basename(target)])
})

test('이름 바꾸기에 실패하면 임시 파일을 지워요', (t) => {
  const dir = temp(t)
  const source = path.join(dir, 'icon.ico')
  fs.writeFileSync(source, 'ICON')
  const files = { ...fs, renameSync: () => { throw new Error('EPERM') } }
  assert.throws(() => copyIcon(source, path.join(dir, 'data'), files), /EPERM/)
  assert.deepEqual(fs.readdirSync(path.join(dir, 'data')), [])
})

test('지금 exe 를 가리키고 아이콘이 다른 바로가기만 고쳐요', () => {
  const icon = 'C:\\data\\icon-1.ico'
  const links = {
    'Orbit.lnk': { target: EXE, icon: EXE, iconIndex: 0 },
    '내가 바꾼 이름.LNK': { target: EXE.toUpperCase(), icon: '' },
    'done.lnk': { target: EXE, icon: icon.toUpperCase(), iconIndex: 0 },
    'other.lnk': { target: 'C:\\other\\Orbit.exe', icon: '' },
    'locked.lnk': { target: EXE, icon: '' },
  }
  const written = []
  const shell = {
    readShortcutLink: (file) => {
      const link = links[path.basename(file)]
      if (!link) throw new Error('깨진 바로가기')
      return link
    },
    writeShortcutLink: (file, operation, options) => {
      if (path.basename(file) === 'locked.lnk') throw new Error('EPERM')
      written.push([path.basename(file), operation, options])
    },
  }
  pointShortcuts('menu', EXE, icon, shell, { readdirSync: () => ['broken.lnk', 'memo.txt', ...Object.keys(links)] })
  assert.deepEqual(written, [
    ['Orbit.lnk', 'update', { target: EXE, icon, iconIndex: 0 }],
    ['내가 바꾼 이름.LNK', 'update', { target: EXE.toUpperCase(), icon, iconIndex: 0 }],
  ])
})

test('시작 메뉴 · 바탕화면 · 작업 표시줄을 보고, 실패해도 오류를 내지 않아요', (t) => {
  const dir = temp(t)
  const source = path.join(dir, 'icon.ico')
  fs.writeFileSync(source, 'ICON')
  const paths = { userData: path.join(dir, 'data'), appData: path.join(dir, 'roaming'), desktop: path.join(dir, 'desk') }
  const pinned = path.join(paths.appData, 'Microsoft', 'Internet Explorer', 'Quick Launch', 'User Pinned', 'TaskBar')
  const places = [path.join(paths.appData, 'Microsoft', 'Windows', 'Start Menu', 'Programs'), paths.desktop, pinned]
  for (const place of places) {
    fs.mkdirSync(place, { recursive: true })
    fs.writeFileSync(path.join(place, 'Orbit.lnk'), '')
  }
  const written = []
  const shell = {
    readShortcutLink: () => ({ target: EXE, icon: '' }),
    writeShortcutLink: (file) => written.push(path.dirname(file)),
  }
  const app = { isPackaged: true, getPath: (name) => paths[name] }
  keepShortcutIcons({ app, shell, platform: 'win32', env: {}, exe: EXE, source })
  assert.deepEqual(written, places)

  assert.doesNotThrow(() => keepShortcutIcons({ app, shell, platform: 'win32', env: {}, exe: EXE, source: path.join(dir, '없음') }))
  const broken = { isPackaged: true, getPath: () => { throw new Error('없음') } }
  assert.doesNotThrow(() => keepShortcutIcons({ app: broken, shell, platform: 'win32', env: {}, exe: EXE, source }))
})
