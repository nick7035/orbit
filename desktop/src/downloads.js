// 내려받기: 받는 중·끝남을 화면(웹)에 알려 주고, 작업 표시줄 아이콘에 진행 막대를 그려요.
// 파일은 "다운로드" 폴더에 바로 저장해요 (같은 이름이 있으면 "이름 (1).확장자").
const { app, shell } = require('electron')
const fs = require('node:fs')
const path = require('node:path')
const { canOpenDirectly } = require('./safe-open')

const items = new Map() // id → { item, savePath, state }
let nextId = 1

/** 다운로드 폴더 안에서 겹치지 않는 저장 경로 */
function uniquePath(dir, name) {
  const safe = (name || '파일').replace(/[\\/:*?"<>|]/g, '_')
  const ext = path.extname(safe)
  const base = safe.slice(0, safe.length - ext.length)
  let candidate = path.join(dir, safe)
  for (let i = 1; fs.existsSync(candidate) || [...items.values()].some((d) => d.savePath === candidate && d.state === 'progressing'); i += 1) {
    candidate = path.join(dir, `${base} (${i})${ext}`)
  }
  return candidate
}

/**
 * @param {Electron.Session} ses
 * @param {() => Electron.BrowserWindow | null} getWin 알림을 받을 창
 * @param {(channel: string, fn: Function) => void} serverOnly Orbit 화면에서 온 요청만 받는 ipc 등록 함수
 */
function setupDownloads(ses, getWin, serverOnly) {
  const send = (payload) => {
    const win = getWin()
    if (win && !win.isDestroyed()) win.webContents.send('orbit:download', payload)
  }

  // 받는 중인 것 전체로 작업 표시줄 진행 막대를 그려요
  const updateTaskbar = () => {
    const win = getWin()
    if (!win || win.isDestroyed()) return
    const active = [...items.values()].filter((d) => d.state === 'progressing')
    if (!active.length) { win.setProgressBar(-1); return }
    const total = active.reduce((s, d) => s + d.item.getTotalBytes(), 0)
    const got = active.reduce((s, d) => s + d.item.getReceivedBytes(), 0)
    // 크기를 모르면 계속 도는 막대(2)
    win.setProgressBar(total > 0 ? Math.min(got / total, 1) : 2)
  }

  ses.on('will-download', (_e, item) => {
    const id = nextId++
    const savePath = uniquePath(app.getPath('downloads'), item.getFilename())
    item.setSavePath(savePath)
    const entry = { item, savePath, state: 'progressing' }
    items.set(id, entry)

    const snapshot = () => ({
      id,
      name: path.basename(savePath),
      received: item.getReceivedBytes(),
      total: item.getTotalBytes(),
      state: entry.state,
      paused: item.isPaused(),
    })

    let last = 0
    item.on('updated', (_ev, state) => {
      entry.state = state === 'interrupted' ? 'interrupted' : 'progressing'
      const now = Date.now()
      if (now - last < 150) return // 너무 자주 보내지 않아요
      last = now
      send(snapshot())
      updateTaskbar()
    })
    item.once('done', (_ev, state) => {
      entry.state = state // completed | cancelled | interrupted
      send(snapshot())
      updateTaskbar()
      const win = getWin()
      if (state === 'completed' && win && !win.isDestroyed() && !win.isFocused()) win.flashFrame(true)
    })
    send(snapshot())
    updateTaskbar()
  })

  // 화면이 보낼 수 있는 건 다운로드 번호뿐이에요. 경로는 받지 않아요
  const find = (id) => items.get(Number(id))
  serverOnly('orbit:download-show', (_e, id) => {
    const d = find(id)
    if (d && d.state === 'completed') shell.showItemInFolder(d.savePath)
  })
  serverOnly('orbit:download-open', async (_e, id) => {
    const d = find(id)
    if (!d || d.state !== 'completed') return null
    if (canOpenDirectly(d.savePath)) return shell.openPath(d.savePath)
    // 실행 파일처럼 여는 순간 프로그램이 돌 수 있는 것은 폴더에서 보여 주기만 해요 (열지는 사람이 정해요)
    shell.showItemInFolder(d.savePath)
    return null
  })
  serverOnly('orbit:download-cancel', (_e, id) => {
    const d = find(id)
    if (d && d.state === 'progressing') d.item.cancel()
  })
  // 화면에서 목록을 닫으면 잊어요
  serverOnly('orbit:download-forget', (_e, id) => {
    const d = find(id)
    if (d && d.state !== 'progressing') items.delete(Number(id))
  })
}

module.exports = { setupDownloads }
