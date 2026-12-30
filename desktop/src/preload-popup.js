// Orbit 모양 팝업(pages/popup.html) 전용. 웹 화면에는 붙이지 않아요.
const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('orbitUi', {
  // { kind: 'menu', theme, items, x, y } | { kind: 'message', theme, title, message, detail, buttons, defaultId, cancelId }
  init: () => ipcRenderer.invoke('orbit:ui-init'),
  // 메뉴는 고른 항목 id(문자열), 알림창은 누른 버튼 번호. 닫기는 null
  done: (value) => ipcRenderer.invoke('orbit:ui-done', typeof value === 'string' || Number.isInteger(value) ? value : null),
})
