import { isMobilePath } from '../../paths.js'
import { WEB_ONLY } from '../../lib/webGate.js'
import { api } from '../../api.js'

/**
 * 처음 보는 카카오 → "Orbit 계정이 있어요" 를 고른 뒤, 로그인하면 그 카카오를 붙이려고 남기는 표시.
 * 카카오 정보 자체는 서버가 심은 10분짜리 쿠키에 있고, 여기에는 안내에 쓸 닉네임만 둬요.
 */
const KEY = 'orbit.kakaoLink'
const TTL_MS = 10 * 60 * 1000

export function startKakaoLink(nickname) {
  try {
    sessionStorage.setItem(KEY, JSON.stringify({ at: Date.now(), nickname }))
  } catch {
    // 저장이 막힌 브라우저에서는 로그인한 뒤 내 정보에서 연결해요
  }
}

/** 남아 있고 10분 안이면 { at, nickname }, 아니면 null (지난 것은 지워요) */
export function readKakaoLink() {
  try {
    const saved = JSON.parse(sessionStorage.getItem(KEY))
    if (saved && Date.now() - saved.at < TTL_MS) return saved
    if (saved) sessionStorage.removeItem(KEY)
  } catch {
    // 저장이 막혔거나 값이 깨진 경우
  }
  return null
}

export function pendingKakaoLink() {
  return readKakaoLink() !== null
}

export function clearKakaoLink() {
  try {
    sessionStorage.removeItem(KEY)
  } catch {
    // 저장이 막힌 브라우저
  }
}

/** 서버가 심은 카카오 쿠키를 지워요. 로그인 전에도 불러서 api() 대신 fetch 를 써요 */
export function dropPendingKakao() {
  clearKakaoLink()
  fetch('/api/auth/oauth/kakao/pending', { method: 'DELETE', credentials: 'same-origin' }).catch(() => {
    // 못 지워도 10분이면 없어져요
  })
}

/** 방금 로그인한 계정에 카카오를 붙여요. { ok: true } 또는 { ok: false, message } */
export async function finishKakaoLink() {
  clearKakaoLink()
  try {
    await api('/api/auth/oauth/kakao/pending/link', { method: 'POST' })
    return { ok: true }
  } catch (e) {
    return { ok: false, message: e.message }
  }
}

/** 연결에 성공하면 팀 가입 QR과 휴대폰 화면은 원래 주소로 돌아가요. 윈도우 웹은 /me 가 막혀 있어서 늘 원래 주소로 가요. */
export function kakaoResultPath(result, redirect, webOnly = WEB_ONLY) {
  if (result.ok && (webOnly || redirect === '/join/qr' || isMobilePath(redirect))) return redirect
  return result.ok ? '/me?kakao=connected' : `/me?kakao=error&reason=${encodeURIComponent(result.message)}`
}
