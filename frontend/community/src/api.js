/**
 * 커뮤니티에서 쓰는 서버 호출. 쓰는 요청은 Orbit 의 src/api.js 를 그대로 써요.
 */
import { authHeaders } from '../../src/api.js'
import { getLoginUser, logout } from '../../src/auth.js'
import { loginUrl, markSessionEnded } from './lib/links.js'

/** fetch 와 같고, 인터넷이 끊겼으면 Orbit 과 같은 우리말로 알려 줘요 (브라우저는 "Failed to fetch"라고 해요) */
async function reach(path, options) {
  try {
    return await fetch(path, options)
  } catch {
    throw Object.assign(new Error('인터넷에 연결되지 않았어요. 연결을 확인하고 다시 시도해 주세요'), { code: 'NETWORK_ERROR' })
  }
}

/**
 * 로그인 없이도 볼 수 있는 것을 읽어요.
 * 남아 있던 출입증이 끊겼으면(401) 로그인 화면으로 보내지 않고, 로그아웃한 뒤 출입증 없이 한 번만 다시 불러요.
 */
export async function publicGet(path) {
  const token = getLoginUser()?.token
  let res = await reach(path, { headers: authHeaders() })
  if (res.status === 401 && token) {
    // 그 사이에 새로 로그인했으면 그 로그인은 건드리지 않아요
    if (token === getLoginUser()?.token) {
      markSessionEnded() // logout() 이 화면을 다시 그리기 전에 표시해요 (위쪽 메뉴의 로그인 주소에 expired=1)
      logout({ expired: true })
    }
    res = await reach(path)
  }

  let body = null
  try {
    body = await res.json()
  } catch {
    throw Object.assign(new Error(`서버 응답을 읽을 수 없어요 (${res.status})`), { status: res.status })
  }
  if (!res.ok || body?.success === false) {
    throw Object.assign(new Error(body?.error?.message || `서버 응답 ${res.status}`), {
      status: res.status,
      code: body?.error?.code,
      fields: body?.error?.fields,
    })
  }
  return body && typeof body === 'object' && 'success' in body ? body.data : body
}

/**
 * 알림 요청. 로그인이 끊겨도 로그아웃시키거나 로그인 화면으로 보내지 않아요 (글을 쓰던 사람이 화면을 잃지 않게).
 * 그래서 getLoginUser · authHeaders 를 부르지 않고, 머리말이 넘겨준 user 의 출입증을 그대로 써요.
 * 시간이 지난 출입증이면 보내지 않고 401 로 알려요.
 */
export async function noticeRequest(user, path, method = 'GET') {
  if (!(Date.parse(user.expiresAt) > Date.now())) {
    throw Object.assign(new Error('로그인이 끊겼어요'), { status: 401 })
  }
  const res = await fetch(path, {
    method,
    headers: { Authorization: `Bearer ${user.token}` },
    // 답이 없어도 알림을 누른 사람이 오래 기다리지 않게
    signal: AbortSignal.timeout(8000),
  })
  let body = null
  try {
    body = await res.json()
  } catch {
    throw Object.assign(new Error(`서버 응답을 읽을 수 없어요 (${res.status})`), { status: res.status })
  }
  if (!res.ok || body?.success === false) {
    throw Object.assign(new Error(body?.error?.message || `서버 응답 ${res.status}`), { status: res.status })
  }
  return body.data
}

/** 로그인해야 하는 요청 앞에 불러요. 로그인 안 했으면 로그인 화면으로 보내고 에러를 던져요 */
export function needLogin() {
  if (getLoginUser()) return
  window.location.assign(loginUrl())
  throw Object.assign(new Error('로그인이 필요해요'), { status: 401 })
}
