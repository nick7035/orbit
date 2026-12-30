// 개발 실행(npm start, 7번 파일)에서 쓰는 Electron 을 Orbit 처럼 꾸며요. 설치 파일을 만들 때는 쓰지 않아요 (electron-builder 가 따로 해요).
//
// 알림을 한 번이라도 띄우면 Electron 이 시작 메뉴에 electron.exe 바로가기를 스스로 만들어요. 그러면
//  - 작업 표시줄이 그 바로가기의 아이콘(Electron 기본 아이콘)을 써서 Orbit 아이콘이 사라졌고,
//  - 앱이 꺼진 뒤 남은 알림을 누르면 윈도우가 electron.exe 만 켜서 Electron 안내창이 떴어요.
// 그래서 electron.exe 에 Orbit 아이콘을 넣고, 아무 값 없이 켜져도 Orbit 이 열리게 해 둬요.
const fs = require('node:fs')
const path = require('node:path')

const ROOT = path.join(__dirname, '..')

/** electron.exe 가 스스로 찾는 폴더(resources/app)에 Orbit 을 가리키는 파일을 둬요 */
function linkApp(dist, pkg) {
  const dir = path.join(dist, 'resources', 'app')
  const main = path.relative(dir, path.join(ROOT, pkg.main)).split(path.sep).join('/')
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({ name: pkg.name, productName: pkg.productName, version: pkg.version, main: 'index.js' }, null, 2))
  fs.writeFileSync(path.join(dir, 'index.js'), `require(${JSON.stringify(main)})\n`)
}

/** electron.exe 의 아이콘과 이름. 이름은 설치한 앱의 바로가기(Orbit)를 덮지 않게 다르게 써요 */
function brandExe(dist) {
  const exe = path.join(dist, 'electron.exe')
  const icon = path.join(ROOT, 'build', 'icon.ico')
  const mark = path.join(dist, 'orbit-dev.json')
  const want = JSON.stringify({ electron: require('electron/package.json').version, icon: fs.statSync(icon).size, v: 1 })
  if (fs.existsSync(mark) && fs.readFileSync(mark, 'utf8') === want) return
  const ResEdit = require('resedit')
  const file = ResEdit.NtExecutable.from(fs.readFileSync(exe), { ignoreCert: true })
  const res = ResEdit.NtExecutableResource.from(file)
  const icons = ResEdit.Data.IconFile.from(fs.readFileSync(icon)).icons.map((i) => i.data)
  for (const g of ResEdit.Resource.IconGroupEntry.fromEntries(res.entries)) {
    ResEdit.Resource.IconGroupEntry.replaceIconsForResource(res.entries, g.id, g.lang, icons)
  }
  for (const v of ResEdit.Resource.VersionInfo.fromEntries(res.entries)) {
    for (const lang of v.getAllLanguagesForStringValues()) v.setStringValues(lang, { ProductName: 'Orbit 개발', FileDescription: 'Orbit 개발' })
    v.outputToResourceEntries(res.entries)
  }
  res.outputResource(file)
  // 다 만든 다음에 바꿔 넣어요 (쓰다 멈춰도 electron.exe 가 깨지지 않게)
  fs.writeFileSync(exe + '.tmp', Buffer.from(file.generate()))
  fs.renameSync(exe + '.tmp', exe)
  fs.writeFileSync(mark, want)
}

try {
  if (process.platform === 'win32') {
    // Electron 45는 처음 불러올 때 실행 파일을 받아요. 아이콘을 넣기 전에 받아 둬요.
    const dist = path.dirname(require('electron'))
    linkApp(dist, require('../package.json'))
    brandExe(dist)
  }
} catch (e) {
  // 꾸미지 못해도 앱은 켜요 (이미 켜져 있으면 electron.exe 를 바꿀 수 없어요)
  console.warn('[Orbit] 개발용 아이콘을 넣지 못했어요. 켜져 있는 Orbit 을 끄고 다시 켜 주세요:', e.message)
}
