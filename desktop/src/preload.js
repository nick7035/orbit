// 화면(웹)에서 쓸 수 있는 데스크톱 기능. Node 기능은 열지 않고 꼭 필요한 것만 내보내요.
const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('orbitDesktop', {
  isDesktop: true,
  platform: process.platform,
  getServer: () => ipcRenderer.invoke('orbit:get-server'),
  setServer: (url) => ipcRenderer.invoke('orbit:set-server', url),
  changeServer: () => ipcRenderer.invoke('orbit:change-server'),
  retry: () => ipcRenderer.invoke('orbit:retry'),
  getTheme: () => ipcRenderer.invoke('orbit:get-theme'),
  setTheme: (theme) => ipcRenderer.invoke('orbit:set-theme', theme),
  popupMenu: (pos) => ipcRenderer.invoke('orbit:popup-menu', pos),
  // 실시간 코딩: 터미널은 별도 앱 창으로 열어요. 웹 화면은 키 입력을 보낼 수 없어요
  terminal: {
    open: ({ key, mode } = {}) => ipcRenderer.invoke('orbit:term-open', { key, mode: mode === 'claude' ? 'claude' : undefined }),
  },
  // 내려받기 진행 상황. onUpdate 는 끊는 함수를 돌려줘요
  downloads: {
    onUpdate: (cb) => {
      const fn = (_e, d) => cb(d)
      ipcRenderer.on('orbit:download', fn)
      return () => ipcRenderer.removeListener('orbit:download', fn)
    },
    show: (id) => ipcRenderer.invoke('orbit:download-show', id),
    open: (id) => ipcRenderer.invoke('orbit:download-open', id),
    cancel: (id) => ipcRenderer.invoke('orbit:download-cancel', id),
    forget: (id) => ipcRenderer.invoke('orbit:download-forget', id),
  },
  // 클라우드의 "AI로 시작". 설계도 번호와 도구 이름만 넘겨요. 누를 수 있는 화면인지는 main 이 봐요
  launch: {
    tools: ['claude', 'codex', 'agy'], // tools.js 와 같은 이름. 웹은 이 목록에 있는 것만 보여 줘요 (0.3.1 이하는 Claude 만)
    start: (recipeId, tool) => ipcRenderer.invoke('orbit:launch-start', recipeId, tool),
  },
  workspace: {
    pick: (key) => ipcRenderer.invoke('orbit:ws-pick', key),
    get: (key) => ipcRenderer.invoke('orbit:ws-get', key),
  },
})
