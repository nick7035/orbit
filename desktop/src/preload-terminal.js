// 터미널 창(pages/terminal.html) 전용. 웹 화면에는 절대 붙이지 않아요.
const { contextBridge, ipcRenderer } = require('electron')

function listen(channel, cb) {
  const handler = (_event, ...args) => cb(...args)
  ipcRenderer.on(channel, handler)
  return () => ipcRenderer.removeListener(channel, handler)
}

contextBridge.exposeInMainWorld('orbitTerminal', {
  info: () => ipcRenderer.invoke('orbit:term-info'),
  create: (size) => ipcRenderer.invoke('orbit:term-create', size),
  installTool: (size) => ipcRenderer.invoke('orbit:term-install', size),
  write: (id, data) => ipcRenderer.invoke('orbit:term-write', id, data),
  resize: (id, cols, rows) => ipcRenderer.invoke('orbit:term-resize', id, cols, rows),
  kill: (id) => ipcRenderer.invoke('orbit:term-kill', id),
  onData: (cb) => listen('orbit:term-data', cb),
  onExit: (cb) => listen('orbit:term-exit', cb),
  onShow: (cb) => listen('orbit:term-show', cb),
})
