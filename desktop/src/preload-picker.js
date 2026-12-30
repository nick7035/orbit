// 화면 공유 선택 창(pages/share-picker.html) 전용. 웹 화면에는 붙이지 않아요.
const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('orbitPicker', {
  // { theme, screens: [{ id, name, thumb }], windows: [{ id, name, thumb, icon }] }
  init: () => ipcRenderer.invoke('orbit:picker-init'),
  // 고른 항목의 id. 취소면 null
  done: (id) => ipcRenderer.invoke('orbit:picker-done', typeof id === 'string' ? id : null),
})
