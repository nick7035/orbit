// "AI로 바로 시작" 흐름 (main 프로세스): 서버에서 시작 묶음을 받아 새 폴더에 쓰고 AI 도구 터미널을 열어요
// 웹 화면이 보내는 것은 설계도 번호와 도구 이름(tools.js 의 셋 중 하나)뿐이에요. 주소 · 경로 · 문장 · 파일 내용은 받지 않아요.
// 설계: docs/커뮤니티-AI로-바로-시작-설계.md 6-3
const { app, dialog, net } = require('electron')
const fs = require('node:fs')
const config = require('./config')
const terminal = require('./terminal')
const files = require('./launch-files')
const { TOOLS, toolId } = require('./tools')

let running = false // 앱 전체에서 한 번에 하나만

const fail = (reason) => ({ ok: false, reason })

function isDirectory(p) {
  try {
    return typeof p === 'string' && p !== '' && fs.statSync(p).isDirectory()
  } catch {
    return false
  }
}

/** 폴더를 만들 위치. 고른 곳은 다음을 위해 기억해요. 취소하면 null */
async function pickParent(win) {
  const saved = config.get().launchParent
  const { canceled, filePaths } = await dialog.showOpenDialog(win, {
    title: '폴더를 만들 위치 고르기',
    defaultPath: isDirectory(saved) ? saved : app.getPath('documents'),
    properties: ['openDirectory', 'createDirectory'],
  })
  return canceled || !filePaths[0] ? null : filePaths[0]
}

async function run({ parent, origin, recipeId, tool }) {
  // 사용자가 창을 닫았으면 더 묻지도 만들지도 않아요. 메인 창은 닫아도 없어지지 않고 트레이로 숨어요.
  // 최소화한 창도 isVisible 이 거짓이라 따로 봐요
  const gone = () => parent.isDestroyed() || (!parent.isVisible() && !parent.isMinimized())
  if (!terminal.hasRoom()) return fail('TOO_MANY')
  if (gone()) return fail('CANCELLED')
  // 아직 폴더가 없어서 허용 창에 폴더 줄은 없어요
  const allowed = await terminal.allowOrigin({ parent, origin, folder: null })
  if (!allowed.ok) return allowed
  const revoked = terminal.revokeCount()

  const base = config.serverUrl()
  const fetched = await files.fetchBundle(net.fetch, `${base}/api/community/recipes/${recipeId}/start-bundle`)
  if (fetched.reason) return fail(fetched.reason)
  const bundle = files.checkBundle(fetched.data, recipeId)
  if (!bundle) return fail('BAD_BUNDLE')

  if (gone()) return fail('CANCELLED')
  // 최소화한 창 위에는 대화상자를 띄우지 않아요
  if (parent.isMinimized()) parent.restore()
  const picked = await pickParent(parent)
  if (!picked) return fail('CANCELLED')
  let folder
  try {
    // 바로 가기 폴더를 골랐으면 진짜 위치를 보여 주고 거기에 써요
    const real = fs.realpathSync(picked)
    config.set({ launchParent: real })
    folder = files.freeFolder(real, files.safeFolderName(bundle.folderName, recipeId))
  } catch {
    folder = null
  }
  if (!folder) return fail('WRITE_FAILED')

  if (gone()) return fail('CANCELLED')
  // 매번 물어요. 다른 팝업 때문에 닫혀도 취소예요 (cancelId)
  const { response } = await terminal.confirm(parent, {
    type: 'question',
    title: 'AI로 바로 시작',
    message: `새 폴더를 만들고 ${TOOLS[tool].name} 를 켤까요?`,
    detail: files.confirmDetail(bundle, { url: `${base}/community/blueprint/${recipeId}`, folder, program: TOOLS[tool].name }),
    buttons: ['만들고 시작', '취소'],
    defaultId: 1,
    cancelId: 1,
    noLink: true,
  })
  if (response !== 0) return fail('CANCELLED')

  // ── 여기부터 창을 열 때까지 기다리는 곳이 없어요 ──
  if (gone()) return fail('CANCELLED')
  if (terminal.revokeCount() !== revoked) return fail('DENIED')
  if (!terminal.hasRoom()) return fail('TOO_MANY')
  try {
    files.writeProject(folder, bundle.files)
  } catch {
    return fail('WRITE_FAILED')
  }
  terminal.openAllowed({
    id: `${origin}|launch|${folder}`,
    folder,
    mode: tool,
    parent,
    firstPrompt: files.FIRST_PROMPT,
  })
  return { ok: true }
}

/** 반환: { ok: true } · { ok: false, reason } · 부를 수 없는 요청이면 null. tool 이 없으면 Claude (도구를 고르기 전의 웹). 폴더 경로는 알려 주지 않아요 */
async function start({ parent, origin, pageUrl, recipeId, tool = 'claude', main }) {
  if (!parent || !files.canStart({ url: pageUrl, recipeId, main }) || !toolId(tool)) return null
  if (running) return fail('BUSY')
  running = true
  try {
    return await run({ parent, origin, recipeId, tool })
  } finally {
    running = false
  }
}

module.exports = { start }
