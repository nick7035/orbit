// 업데이트할 때 설치 프로그램이 설치 폴더의 파일을 모두 옮겼다가 다시 깔아요. 그 사이 윈도우가 바로가기 아이콘을 읽으면
// 빈 종이가 되고, 그것을 기억해요. 그래서 아이콘을 설치 폴더 밖(userData)에 두고 바로가기가 그것을 가리키게 해요.
// (electron 없이 시험할 수 있게 인자로 받아요)
const fs = require('node:fs')
const path = require('node:path')
const crypto = require('node:crypto')

const SOURCE = path.join(__dirname, '..', 'build', 'icon.ico')

/** 설치한 윈도우 앱에서만. 무설치(portable) 판은 실행할 때마다 자리가 달라서 건드리지 않아요 */
function isInstalled({ app, platform = process.platform, env = process.env }) {
  return platform === 'win32' && app.isPackaged && !env.PORTABLE_EXECUTABLE_FILE && !env.PORTABLE_EXECUTABLE_DIR
}

/** userData/icon-<내용 해시 8자>.ico. 크기가 같은 파일이 있으면 그대로 써요 */
function copyIcon(source, dir, files = fs, pid = process.pid) {
  const bytes = files.readFileSync(source)
  const target = path.join(dir, `icon-${crypto.createHash('sha256').update(bytes).digest('hex').slice(0, 8)}.ico`)
  try {
    if (files.statSync(target).size === bytes.length) return target
  } catch {
    // 아직 없어요
  }
  files.mkdirSync(dir, { recursive: true })
  const temp = `${target}.${pid}.tmp`
  try {
    files.writeFileSync(temp, bytes)
    files.renameSync(temp, target)
  } catch (error) {
    try { files.unlinkSync(temp) } catch { /* 만들어지지 않았어요 */ }
    throw error
  }
  return target
}

const same = (a, b) => String(a || '').toLowerCase() === String(b || '').toLowerCase()

/** 폴더 바로 아래에서, 지금 실행 중인 exe 를 가리키는 바로가기의 아이콘만 바꿔요 (이름을 바꾼 것도) */
function pointShortcuts(dir, exe, icon, shell, files = fs) {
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
      const link = shell.readShortcutLink(file)
      if (!same(link.target, exe) || (same(link.icon, icon) && !link.iconIndex)) continue
      shell.writeShortcutLink(file, 'update', { target: link.target, icon, iconIndex: 0 })
    } catch {
      // 읽거나 쓰지 못한 것은 그대로 둬요
    }
  }
}

/** 시작 메뉴 · 바탕화면 · 작업 표시줄 고정. 실패해도 앱 켜기는 막지 않아요 */
function keepShortcutIcons({ app, shell, platform, env, files = fs, exe = process.execPath, source = SOURCE }) {
  try {
    if (!isInstalled({ app, platform, env })) return
    const icon = copyIcon(source, app.getPath('userData'), files)
    const roaming = () => app.getPath('appData')
    const places = [
      () => path.join(roaming(), 'Microsoft', 'Windows', 'Start Menu', 'Programs'),
      () => app.getPath('desktop'),
      () => path.join(roaming(), 'Microsoft', 'Internet Explorer', 'Quick Launch', 'User Pinned', 'TaskBar'),
    ]
    for (const place of places) {
      try {
        pointShortcuts(place(), exe, icon, shell, files)
      } catch {
        // 폴더를 못 찾으면 다음 곳을 봐요
      }
    }
  } catch {
    // 아이콘을 못 만들면 바로가기는 그대로 둬요
  }
}

module.exports = { isInstalled, copyIcon, pointShortcuts, keepShortcutIcons }
