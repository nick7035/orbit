// 터미널 작업 폴더: 사용자가 고른 폴더를 서버 주소·key 별로 기억해요 (main 프로세스)
// 화면은 폴더 경로를 직접 보낼 수 없어요
const { dialog } = require('electron')
const fs = require('node:fs')
const config = require('./config')

const MAX_KEY = 300

function validKey(key) {
  return typeof key === 'string' && key.length <= MAX_KEY && /^team-\d+\/repo-(\d+|space)\/[^\u0000-\u001f]+$/.test(key)
}

/** 같은 팀 번호라도 서버가 다르면 다른 폴더 */
const storeKey = (key) => `${config.serverUrl()}|${key}`

function isDirectory(p) {
  try {
    return typeof p === 'string' && fs.statSync(p).isDirectory()
  } catch {
    return false
  }
}

function getFolder(key) {
  if (!validKey(key)) return null
  const saved = config.get().workspaces?.[storeKey(key)]
  return isDirectory(saved) ? saved : null
}

async function pickFolder(win, key) {
  if (!validKey(key)) return null
  const { canceled, filePaths } = await dialog.showOpenDialog(win, {
    title: '작업 폴더 고르기',
    defaultPath: getFolder(key) || undefined,
    properties: ['openDirectory', 'createDirectory'],
  })
  if (canceled || !filePaths[0]) return getFolder(key)
  config.set({ workspaces: { ...config.get().workspaces, [storeKey(key)]: filePaths[0] } })
  return filePaths[0]
}

module.exports = { pickFolder, getFolder }
