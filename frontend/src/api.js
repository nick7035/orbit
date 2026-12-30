import { getLoginUser, logout } from './auth.js'
import { teamMessage } from './teamWording.js'

/**
 * 서버 API 호출. 주소는 항상 /api/... 로 시작해요 (개발: Vite 가, 배포: nginx 가 서버로 넘겨요)
 *
 * 서버는 { success, data, error } 형식으로 응답해요.
 * - 성공하면 data 만 돌려줘요:  const user = await api('/api/users/me')
 * - 실패하면 에러를 던져요:     e.message(화면에 보여 줄 문구), e.code('EMAIL_DUPLICATED' 등), e.status, e.fields
 */

/** 로그인했으면 출입증(JWT) 헤더. 웹소켓(realtime.js)·파일 업로드도 이걸 써요 */
export function authHeaders() {
  return bearer(getLoginUser()?.token)
}

function bearer(token) {
  return token ? { Authorization: `Bearer ${token}` } : {}
}

// 출입증이 끝났거나 이상하면 로그아웃하고 로그인 화면으로 (로그인 뒤 보던 화면으로 돌아와요).
// 보낸 출입증이 지금 것과 다르면(비밀번호를 바꿔 새로 받았거나 다른 계정으로 로그인) 예전 요청의 401 이라 무시해요
function handleExpired(status, body, sent) {
  if (status === 401 && sent && sent === getLoginUser()?.token && body?.error?.code === 'UNAUTHORIZED') {
    logout({ expired: true })
    const here = window.location.pathname + window.location.search
    window.location.assign(`/login?expired=1&redirect=${encodeURIComponent(here)}`)
  }
}

function blockedNetwork() {
  return Object.assign(new Error('허용된 인터넷 연결에서만 쓸 수 있어요. 와이파이를 확인해 주세요'), {
    code: 'NETWORK_BLOCKED',
  })
}

function toError(status, body, fallback, path) {
  // 여행 팀이면 서버 문구의 '팀장' 을 '리더' 로 보여 줘요
  return Object.assign(new Error(teamMessage(body?.error?.message || fallback, path)), {
    status,
    code: body?.error?.code,
    fields: body?.error?.fields,
  })
}

const unwrap = (body) => (body && typeof body === 'object' && 'success' in body ? body.data : body)

export async function api(path, options = {}) {
  const sent = getLoginUser()?.token
  const headers = bearer(sent)
  let res, text
  try {
    res = await fetch(path, {
      ...options,
      headers: { 'Content-Type': 'application/json', ...headers, ...options.headers },
    })
    text = await res.text()
  } catch (e) {
    if (e.name === 'AbortError') throw e
    // status 를 넣지 않아요. 상태 값이 없으면 live.js 가 다시 시도해요.
    throw Object.assign(new Error('인터넷에 연결되지 않았어요. 연결을 확인하고 다시 시도해 주세요'), {
      code: 'NETWORK_ERROR',
    })
  }

  let body = null
  try {
    if (text || res.status === 403) body = JSON.parse(text)
  } catch {
    if (res.status === 403) throw blockedNetwork()
    throw Object.assign(new Error(`서버 응답을 읽을 수 없어요 (${res.status})`), { status: res.status })
  }

  handleExpired(res.status, body, sent)
  if (!res.ok || body?.success === false) {
    throw toError(res.status, body, `서버 응답 ${res.status}`, path)
  }
  return unwrap(body)
}

// 채팅·클라우드·투표에서 쓰는 짧은 이름
export const get = (path) => api(path)
export const post = (path, body) => api(path, { method: 'POST', body: JSON.stringify(body ?? {}) })
export const put = (path, body) => api(path, { method: 'PUT', body: JSON.stringify(body ?? {}) })
export const patch = (path, body) => api(path, { method: 'PATCH', body: JSON.stringify(body ?? {}) })
export const del = (path) => api(path, { method: 'DELETE' })

/**
 * 파일 업로드 (진행률 표시용으로 XMLHttpRequest 사용).
 * @returns {{ promise: Promise<any>, abort: () => void }}
 */
export function upload(path, file, fields = {}, onProgress) {
  const xhr = new XMLHttpRequest()
  const promise = new Promise((resolve, reject) => {
    const form = new FormData()
    form.append('file', file)
    const qs = new URLSearchParams(
      Object.entries(fields).filter(([, v]) => v !== undefined && v !== null && v !== ''),
    ).toString()
    xhr.open('POST', qs ? `${path}?${qs}` : path)
    const sent = getLoginUser()?.token
    const headers = bearer(sent)
    Object.entries(headers).forEach(([k, v]) => xhr.setRequestHeader(k, v))
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable && onProgress) onProgress(e.loaded / e.total)
    }
    xhr.onload = () => {
      let body = null
      try {
        if (xhr.responseText || xhr.status === 403) body = JSON.parse(xhr.responseText)
      } catch {
        if (xhr.status === 403) return reject(blockedNetwork())
        body = null
      }
      handleExpired(xhr.status, body, sent)
      if (xhr.status >= 200 && xhr.status < 300 && body?.success !== false) resolve(unwrap(body))
      else reject(toError(xhr.status, body, `업로드 실패 (${xhr.status})`, path))
    }
    xhr.onerror = () => reject(new Error('네트워크 오류로 업로드하지 못했어요.'))
    xhr.onabort = () => reject(new Error('업로드를 취소했어요.'))
    xhr.send(form)
  })
  return { promise, abort: () => xhr.abort() }
}
