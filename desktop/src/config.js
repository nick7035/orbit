// 앱 설정 (서버 주소, 창 크기, 창을 닫으면 숨길지 끌지) — %APPDATA%\Orbit\config.json 에 저장해요
const { app } = require('electron')
const fs = require('node:fs')
const path = require('node:path')

let cache = null

function file() {
  return path.join(app.getPath('userData'), 'config.json')
}

function get() {
  if (cache) return cache
  try {
    cache = JSON.parse(fs.readFileSync(file(), 'utf8'))
  } catch {
    cache = {}
  }
  return cache
}

function set(patch) {
  cache = { ...get(), ...patch }
  try {
    fs.mkdirSync(path.dirname(file()), { recursive: true })
    fs.writeFileSync(file(), JSON.stringify(cache, null, 2))
  } catch (e) {
    console.error('설정을 저장하지 못했어요', e)
  }
}

/** "192.168.0.108:5173" → "http://192.168.0.108:5173" (경로·끝 / 는 빼요). 잘못되면 null */
function normalizeUrl(raw) {
  let s = String(raw || '').trim()
  if (!s) return null
  if (!/^[a-z]+:\/\//i.test(s)) s = 'http://' + s
  try {
    const u = new URL(s)
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null
    if (!u.hostname) return null
    return u.origin
  } catch {
    return null
  }
}

/** 설치한 앱의 기본 서버 주소 (package.json 의 orbit.defaultServerUrl, 예: https://orbitstation.co.kr) */
function defaultServerUrl() {
  try {
    return normalizeUrl(require('../package.json').orbit?.defaultServerUrl)
  } catch {
    return null
  }
}

/**
 * 설치한 앱은 서버 주소가 기본 서버로 정해져 있어요. 바꾸는 메뉴가 없고, 예전에 저장한 주소(localhost 등)도 쓰지 않아요.
 * 주소를 잘못 적어(https 없이·www) 까만 창에 멈추는 일을 막아요. 개발 실행(npm start)만 주소를 바꿀 수 있어요
 */
function serverFixed() {
  return app.isPackaged && !!defaultServerUrl()
}

/**
 * 서버 주소: 설치한 앱은 기본 서버 주소.
 * 개발 실행은 환경 변수 ORBIT_URL 이 있으면 그걸(잠깐 다른 서버로 켜기), 없으면 저장된 값, 둘 다 없으면 주소를 물어봐요
 */
function serverUrl() {
  if (serverFixed()) return defaultServerUrl()
  return normalizeUrl(process.env.ORBIT_URL) || get().serverUrl || null
}

module.exports = { get, set, normalizeUrl, serverUrl, serverFixed, defaultServerUrl }
