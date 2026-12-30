import { useSyncExternalStore } from 'react'
import { device, dropPush, syncLogin } from './pushDevice.js'
import { clearTeamJoinQr } from './components/teamJoinQrStore.js'
import { clearUserDrafts } from './lib/docDrafts.js'

/**
 * 로그인 상태. 로그인하면 서버가 준 출입증(JWT)과 내 정보를 브라우저(localStorage)에 저장해요.
 * api.js 가 요청마다 Authorization: Bearer 출입증 을 붙여 보내요.
 *
 *   const user = useLoginUser()   // { id, name, email, token, expiresAt, remember } 또는 null
 *
 * 출입증 유효기간(expiresAt)이 지나면 로그아웃된 것으로 봐요.
 */
const KEY = 'orbit.auth'
const OLD_KEY = 'orbit.devLoginUser' // 임시 로그인 때 쓰던 값. 남아 있으면 지워요
const SAVED_EMAIL_KEY = 'orbit.savedEmail' // "아이디 저장". 로그아웃해도 남겨요
const ENDED_KEY = 'orbit.authEnded' // 마지막에 왜 로그아웃됐는지. 다른 탭에 알려 줘요
const listeners = new Set()

let cached
function read() {
  if (cached === undefined) {
    try {
      localStorage.removeItem(OLD_KEY)
      const raw = localStorage.getItem(KEY)
      cached = raw ? JSON.parse(raw) : null
    } catch {
      cached = null
    }
  }
  if (cached && !(cached.token && Date.parse(cached.expiresAt) > Date.now())) {
    // 출입증이 없거나 끝났으면 로그아웃 (useSyncExternalStore 가 같은 값을 받게 저장까지 해요).
    // 직접 로그아웃할 때처럼 계정별 저장값도 지우고 (저장 못 한 문서 글은 남겨요), 로그인 화면에 "로그인 시간이 지났어요" 를 띄우게 표시해요
    clearAccountCache()
    dropPush(cached.token)
    expiredFlag = true
    markEnded('expired')
    save(null)
    queueMicrotask(() => notify('expired')) // 화면을 그리는 중일 수 있어서 알림은 조금 뒤에
  }
  return cached
}

let expiredFlag = false
/** 출입증이 저절로 끝나 로그아웃됐는지 (다시 로그인하거나 직접 로그아웃하면 지워요) */
export function wasExpired() {
  return expiredFlag
}

function save(value) {
  cached = value
  try {
    if (value) localStorage.setItem(KEY, JSON.stringify(value))
    else localStorage.removeItem(KEY)
  } catch {
    // 저장이 막힌 브라우저(사생활 보호 모드 등)에서도 이번 화면에서는 로그인 상태가 유지돼요
  }
}

/** 로그인 정보를 지우기 전에 까닭을 적어요. 다른 탭은 지워진 것만 봐서, 저장 못 한 문서 글을 남길지 이것으로 알아요 */
function markEnded(reason) {
  try {
    localStorage.setItem(ENDED_KEY, reason)
  } catch {
    // 저장이 막힌 브라우저
  }
}

function endedReason() {
  try {
    return localStorage.getItem(ENDED_KEY) === 'logout' ? 'logout' : 'expired'
  } catch {
    return 'expired'
  }
}

function notify(reason) {
  listeners.forEach((fn) => fn(reason))
}

// 다른 탭에서 로그인·로그아웃하면 이 탭도 따라가요
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (e) => {
    if (e.key !== KEY && e.key !== null) return // null: 저장소를 통째로 비운 경우
    const before = cached?.id
    cached = undefined
    // 다른 탭에서 로그아웃했거나 계정을 바꿨으면 이 탭의 팀 가입 QR 토큰도 지워요
    if (read()?.id !== before) clearTeamJoinQr()
    notify(before != null && !cached ? endedReason() : undefined)
  })
}

export function getLoginUser() {
  return read()
}

/** 로그인 응답(POST /api/auth/login 의 data)을 그대로 넘기세요. remember: "로그인 상태 유지"로 로그인했는지 */
export function saveLogin({ accessToken, expiresAt, user }, { remember = false } = {}) {
  const previousToken = device() ? read()?.token : null
  expiredFlag = false
  save({ id: user.id, name: user.displayName || user.name, email: user.email, avatarUrl: user.avatarUrl ?? null, token: accessToken, expiresAt, remember })
  syncLogin(cached, previousToken, true)
  notify()
}

/** "아이디 저장"으로 기억한 이메일. 없으면 빈 문자열 */
export function getSavedEmail() {
  try {
    return localStorage.getItem(SAVED_EMAIL_KEY) || ''
  } catch {
    return '' // 저장이 막힌 브라우저
  }
}

/** 이메일을 기억해요. null 이면 지워요 */
export function setSavedEmail(email) {
  try {
    if (email) localStorage.setItem(SAVED_EMAIL_KEY, email)
    else localStorage.removeItem(SAVED_EMAIL_KEY)
  } catch {
    // 저장이 막힌 브라우저에서는 기억하지 않고 넘어가요
  }
}

/** 내 정보를 고친 뒤 화면 위쪽 이름도 바꿔요. 서버가 준 회원 정보(UserResponse)를 넘기세요 */
export function updateLoginUser(user) {
  const current = read()
  if (!current) return
  // 지우기(null)도 반영해야 하니 avatarUrl 이 응답에 있을 때만 바꿔요
  save({
    ...current,
    name: user.displayName || user.name,
    email: user.email,
    avatarUrl: 'avatarUrl' in user ? user.avatarUrl : current.avatarUrl,
  })
  notify()
}

/** 서버에 다 올린 대시보드 배치 캐시(포스트잇·바로가기 포함)는 로그아웃할 때 지워요. 아직 못 올린 것은 남겨요 */
function clearSavedLayouts() {
  let keys = []
  try {
    keys = Object.keys(localStorage).filter((key) => key.startsWith('orbit.homeLayout.v3.'))
  } catch {
    return // 저장이 막힌 브라우저
  }
  for (const key of keys) {
    try {
      if (JSON.parse(localStorage.getItem(key))?.dirty === false) localStorage.removeItem(key)
    } catch {
      // 값이 깨졌으면 쓸 수 없으니 지워요
      try {
        localStorage.removeItem(key)
      } catch {
        // 지우지도 못하면 그대로 둬요
      }
    }
  }
}

/** 서버가 알려 준 내 사진 주소를 로그인 정보에 조용히 맞춰요 (값이 다를 때만 저장·알림) */
export function setLoginAvatar(url) {
  const current = read()
  if (!current) return
  const next = url ?? null
  if ((current.avatarUrl ?? null) === next) return
  save({ ...current, avatarUrl: next })
  notify()
}

/** 로그아웃할 때 지우는 계정별 저장값 */
function clearAccountCache() {
  clearSavedLayouts()
  clearTeamJoinQr() // 내가 띄운 팀 가입 QR 토큰
  // 마지막으로 본 팀은 계정마다 달라요. 남겨 두면 다른 계정으로 로그인했을 때 권한 없는 팀을 구독하려 해요
  try {
    localStorage.removeItem('orbit.homeDashboardTeam')
  } catch {
    // 저장이 막힌 브라우저
  }
}

/**
 * 로그아웃. expired: 서버가 출입증이 끝났다고 해서(401) 하는 로그아웃인지.
 * 직접 로그아웃할 때만 이 PC 에 둔 저장 못 한 문서 글을 지워요. 만료됐을 때는 다시 로그인해 이어 쓸 수 있게 남겨요
 */
export function logout({ expired = false } = {}) {
  const userId = read()?.id
  dropPush(read()?.token)
  clearAccountCache()
  expiredFlag = false
  markEnded(expired ? 'expired' : 'logout')
  save(null)
  notify(expired ? 'expired' : 'logout')
  // 문서 저장기가 멈춘 다음에 지워요. 먼저 지우면 다시 써 넣을 수 있어요
  if (!expired && userId != null) clearUserDrafts(userId)
}

/** 로그인 상태가 바뀔 때 알려 줘요 (화면 밖 코드용, 예: realtime.js). fn 은 'expired' · 'logout' · undefined(그 밖) 를 받아요 */
export function onAuthChange(fn) {
  return subscribe(fn)
}

function subscribe(fn) {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

// 세 번째 인자: 미리 그린 소개 페이지(HTML)는 로그인 안 한 모습이라, 이어받는 순간에는 그 값으로 맞추고 바로 실제 값으로 바꿔요
const serverUser = () => null

export function useLoginUser() {
  return useSyncExternalStore(subscribe, read, serverUser)
}

if (typeof window !== 'undefined' && device()) syncLogin(read())
