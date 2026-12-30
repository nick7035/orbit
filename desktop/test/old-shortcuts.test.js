const test = require('node:test')
const assert = require('node:assert/strict')
const path = require('node:path')
const { isOldShortcut, cleanFolder, removeOldShortcuts } = require('../src/old-shortcuts')

const ID = 'com.orbit.desktop'
const ELECTRON = 'C:\\dev\\orbit\\desktop\\node_modules\\electron\\dist\\electron.exe'

test('앱 ID 와 electron.exe 가 둘 다 맞는 바로가기만 고른다', () => {
  assert.equal(isOldShortcut({ appUserModelId: ID, target: ELECTRON }), true)
  assert.equal(isOldShortcut({ appUserModelId: ID, target: 'C:\\x\\Electron.EXE' }), true)
  assert.equal(isOldShortcut({ appUserModelId: ID, target: 'C:\\Programs\\Orbit\\Orbit.exe' }), false)
  assert.equal(isOldShortcut({ appUserModelId: 'com.other.app', target: ELECTRON }), false)
  assert.equal(isOldShortcut({ target: ELECTRON }), false)
  assert.equal(isOldShortcut({ appUserModelId: ID }), false)
})

test('깨진 바로가기와 못 지우는 파일은 넘어가고 나머지를 지운다', () => {
  const links = {
    'Orbit.lnk': { appUserModelId: ID, target: 'C:\\Orbit\\Orbit.exe' },
    'locked.lnk': { appUserModelId: ID, target: ELECTRON },
    'Electron.LNK': { appUserModelId: ID, target: ELECTRON },
  }
  const removed = []
  cleanFolder('menu', (file) => {
    const info = links[path.basename(file)]
    if (!info) throw new Error('깨진 바로가기')
    return info
  }, {
    readdirSync: () => ['broken.lnk', 'memo.txt', ...Object.keys(links)],
    unlinkSync: (file) => {
      if (path.basename(file) === 'locked.lnk') throw new Error('EPERM')
      removed.push(path.basename(file))
    },
  })
  assert.deepEqual(removed, ['Electron.LNK'])
})

test('폴더를 못 찾거나 없어도 오류를 내지 않는다', () => {
  assert.doesNotThrow(() => removeOldShortcuts({ getPath: () => { throw new Error('없음') } }, {}))
  assert.doesNotThrow(() => removeOldShortcuts({ getPath: () => path.join(__dirname, '없는-폴더') }, {}))
})
