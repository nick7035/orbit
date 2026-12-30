// 예전 개발 실행(2026-11-26 ~ 12-10)은 설치한 앱과 같은 앱 ID 를 썼어요. 그때 시작 메뉴에 생긴 Electron.lnk 가 남아 있으면
// 윈도우가 그쪽 아이콘을 골라서 작업 표시줄에 Electron 으로 보여요. 그 바로가기만 지워요. (electron 없이 시험할 수 있게 나눴어요)
const fs = require('node:fs')
const path = require('node:path')

const APP_ID = 'com.orbit.desktop'

/** 지울 바로가기인지: 앱 ID 가 우리 것이고, 가리키는 파일이 electron.exe 일 때만 (다른 Electron 앱·설치한 Orbit 은 남겨요) */
function isOldShortcut({ appUserModelId, target } = {}) {
  return appUserModelId === APP_ID && path.win32.basename(String(target || '')).toLowerCase() === 'electron.exe'
}

/** 폴더 바로 아래의 바로가기를 살펴요. 파일마다 실패를 넘겨서 깨진 것 하나 때문에 멈추지 않아요 */
function cleanFolder(dir, readShortcut, files = fs) {
  let names = []
  try {
    names = files.readdirSync(dir)
  } catch {
    return
  }
  for (const name of names) {
    if (!name.toLowerCase().endsWith('.lnk')) continue
    try {
      const file = path.join(dir, name)
      if (isOldShortcut(readShortcut(file))) files.unlinkSync(file)
    } catch {
      // 읽거나 지우지 못한 것은 그대로 둬요
    }
  }
}

/** 시작 메뉴를 치워요. 실패해도 앱 켜기는 막지 않아요 */
function removeOldShortcuts(app, shell) {
  try {
    const dir = path.join(app.getPath('appData'), 'Microsoft', 'Windows', 'Start Menu', 'Programs')
    cleanFolder(dir, (file) => shell.readShortcutLink(file))
  } catch {
    // 폴더를 못 찾으면 넘어가요
  }
}

module.exports = { isOldShortcut, cleanFolder, removeOldShortcuts }
