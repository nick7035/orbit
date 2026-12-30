import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { getLoginUser } from '../../auth.js'
import { fromV1, mergeSticky, normalize, presetLayout, stableStringify } from './dashboardLayout.js'

/**
 * 대시보드 배치 저장. 서버(팀원마다)에 저장하고, 브라우저(localStorage)에는 캐시를 둬요.
 * 캐시: orbit.homeLayout.v3.{userId}.{teamId} = { layout, version, dirty, sticky }
 *   dirty: 아직 서버에 못 올린 것이 있어요. sticky: 그중 고친 메모·체크리스트 [id, 고치기 전 cfg] (그사이 서버가 바뀌어도 합치게)
 * 서버 DB 에 칸이 없으면(available=false) 브라우저에만 저장해요.
 */

const DEBOUNCE_MS = 800
const KEEPALIVE_LIMIT = 60_000

const keyV3 = (userId, teamId) => `orbit.homeLayout.v3.${userId}.${teamId}`
const keyV2 = (userId, teamId) => `orbit.homeLayout.v2.${userId ?? 'guest'}.${teamId ?? 'none'}`
const keyV1 = (userId) => `orbit.homeLayout.v1.${userId ?? 'guest'}`

function read(key) {
  try {
    return JSON.parse(localStorage.getItem(key) || 'null')
  } catch {
    return null // 저장값이 깨졌거나 저장이 막힌 브라우저
  }
}

/** 처음 보여 줄 배치. 여기서는 아무것도 저장하지 않아요 */
function load(userId, teamId) {
  const cached = userId && teamId ? read(keyV3(userId, teamId)) : null
  const v3 = normalize(cached?.layout)
  if (v3) {
    const sticky = cached.dirty && Array.isArray(cached.sticky) ? cached.sticky.filter((e) => Array.isArray(e) && typeof e[0] === 'string') : []
    return { layout: v3, source: cached.dirty ? 'v3-dirty' : 'v3-clean', version: cached.version ?? 0, sticky }
  }
  const v2 = normalize(read(keyV2(userId, teamId)))
  if (v2) return { layout: v2, source: 'v2', version: 0 }
  // v1 은 팀 구분이 없는 옛 값이라 화면 처음 모습으로만 써요 (서버에 올리지 않아요)
  const v1 = fromV1(read(keyV1(userId)))
  if (v1?.widgets.length) return { layout: v1, source: 'v1', version: 0 }
  return { layout: presetLayout('balanced'), source: 'default', version: 0 }
}

function createSession(userId, teamId, first) {
  // 처음 화면을 그릴 때 읽은 값이 같은 사용자·팀 것이면 다시 읽지 않아요 (위젯 id 가 달라지지 않게)
  const start = first && first.userId === userId && first.teamId === teamId ? first.start : load(userId, teamId)
  return {
    userId,
    teamId,
    path: `/api/teams/${teamId}/dashboard-layout`,
    token: getLoginUser()?.token,
    layout: start.layout,
    source: start.source,
    version: start.version,
    available: null, // 서버 답을 받기 전
    dirty: start.source === 'v3-dirty',
    edited: false, // 이번에 직접 고쳤는지
    dirtySticky: new Map(start.sticky ?? []), // 고친 메모·체크리스트 id → 고치기 전 cfg
    loading: false,
    inFlight: false,
    pending: false,
    retriedConflict: false,
    timer: null,
    closed: false, // 다른 팀·사용자로 넘어갔으면 화면은 건드리지 않아요
  }
}

const FAILED = { message: '저장 안 됨', canRetry: true }

const noteCfg = (layout, id) =>
  layout.widgets.find((w) => w.id === id && (w.type === 'sticky' || w.type === 'checklist'))?.cfg ?? null

/** 서버에 올라간 포스트잇·체크리스트는 충돌 때 합칠 목록에서 빼요. 그 뒤로 또 고쳤으면 올린 것을 "고치기 전"으로 둬요 */
function forgetSentSticky(s, sent) {
  for (const id of [...s.dirtySticky.keys()]) {
    const before = noteCfg(sent, id)
    const now = noteCfg(s.layout, id)
    if (!before) continue
    if (now && stableStringify(before) === stableStringify(now)) s.dirtySticky.delete(id)
    else s.dirtySticky.set(id, before)
  }
}

function writeCache(s) {
  if (!s.userId || !s.teamId) return
  try {
    // 로그아웃한 뒤에 늦게 끝난 저장이 캐시를 다시 만들지 않게 해요. 못 올린 것(dirty)은 남겨서 다음 로그인 때 보내요
    if (getLoginUser()?.id !== s.userId && !s.dirty) {
      localStorage.removeItem(keyV3(s.userId, s.teamId))
      return
    }
    localStorage.setItem(keyV3(s.userId, s.teamId), JSON.stringify({
      layout: s.layout, version: s.version, dirty: s.dirty, ...(s.dirty && s.dirtySticky.size ? { sticky: [...s.dirtySticky] } : {}),
    }))
  } catch {
    // 저장이 막힌 브라우저에서도 이번 화면에서는 바뀐 배치가 보여요
  }
}

/** 그 사용자로 로그인해 있으면 api(), 로그아웃·전환한 뒤라면 그때의 출입증으로 */
async function putLayout(s, body) {
  const user = getLoginUser()
  if (user?.id === s.userId) return api(s.path, { method: 'PUT', body })
  if (!s.token) throw new Error('save failed') // 출입증이 없으면 보낼 수 없어요
  const res = await fetch(s.path, {
    method: 'PUT', body, headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${s.token}` },
  })
  let json = null
  try {
    json = await res.json()
  } catch {
    // 서버 답이 JSON 이 아니면 아래에서 실패로 처리해요
  }
  if (!res.ok || !json?.success) {
    throw Object.assign(new Error(json?.error?.message || 'save failed'), { status: res.status })
  }
  return json.data
}

/** 서버 배치에 내가 고친 메모만 합쳐서 받아요. 합친 것이 있으면 (다시 올려야 하면) true */
function takeServer(s, server, version) {
  const result = mergeSticky(server, s.layout, s.dirtySticky)
  s.version = version
  s.layout = result.layout
  s.dirty = result.merged
  s.dirtySticky = result.edits
  return result.merged
}

export function useDashboardLayout(userId, teamId) {
  const firstRef = useRef(null)
  const [layout, setLayout] = useState(() => {
    const start = load(userId, teamId)
    firstRef.current = { userId, teamId, start }
    return start.layout
  })
  // false | { message, canRetry }
  const [saveFailed, setSaveFailed] = useState(false)
  const [notice, setNotice] = useState('')
  const sessionRef = useRef(null)

  const show = useCallback((s) => {
    if (!s.closed) setLayout(s.layout)
  }, [])
  const fail = useCallback((s, failed) => {
    if (!s.closed) setSaveFailed(failed)
  }, [])

  const push = useCallback(async function send(s) {
    clearTimeout(s.timer)
    s.timer = null
    if (!s.dirty || s.available !== true) return
    if (s.inFlight) {
      s.pending = true
      return
    }
    s.inFlight = true
    const sent = s.layout
    let retryNow = false
    try {
      const data = await putLayout(s, JSON.stringify({ version: s.version, layout: sent }))
      // 같은 내용을 두 번 보냈을 때(keepalive 뒤 되돌아오기 등) 서버 것이 내가 보낸 것과 같으면 충돌이 아니에요
      const server = data.conflict ? normalize(data.layout) : null
      const same = !!server && stableStringify(server) === stableStringify(sent)
      if (!data.available) {
        s.available = false
      } else if (data.conflict && !same) {
        let merged = true
        if (server) merged = takeServer(s, server, data.version)
        else s.version = data.version // 서버 배치가 없어졌으면 내 것을 그대로 다시 올려요
        writeCache(s)
        show(s)
        if (server && !s.closed) setNotice('다른 창에서 바꾼 배치를 불러왔어요')
        if (merged) {
          // 한 번은 바로, 또 부딪히면 조금 뒤에
          if (s.retriedConflict) s.timer = setTimeout(() => send(s), DEBOUNCE_MS)
          else retryNow = true
          s.retriedConflict = true
        }
      } else {
        s.version = data.version
        s.retriedConflict = false
        if (s.layout === sent) {
          s.dirty = false
          s.dirtySticky.clear()
        } else {
          forgetSentSticky(s, sent)
          if (same) retryNow = true // 보내는 사이 또 고쳤어요
        }
        writeCache(s)
      }
      fail(s, false)
    } catch (e) {
      s.pending = false
      // 서버가 내용을 거절하면(400) 다시 보내도 같아요. 다음에 고칠 때 다시 보내요. 캐시에는 남아 있어요
      fail(s, e?.status === 400 ? { message: e.message, canRetry: false } : FAILED)
    } finally {
      s.inFlight = false
    }
    if (retryNow || s.pending) {
      s.pending = false
      send(s)
    }
  }, [show, fail])

  const pull = useCallback(async (s) => {
    if (!s.userId || !s.teamId || s.loading) return
    s.loading = true
    try {
      const data = await api(s.path)
      if (s.closed) return
      s.available = !!data.available
      fail(s, false)
      if (!s.available) {
        if (s.edited) writeCache(s)
        return
      }
      const server = normalize(data.layout)
      // 지난번에 못 올린 것이 있고 서버가 그 뒤로 안 바뀌었으면 내 것을 올려요
      const unsent = s.source === 'v3-dirty' && s.version === data.version
      // 내가 고친 것이 있으면 갖고 있던 version 으로 올려서, 그 사이 서버가 바뀌었으면 충돌로 받아요
      const keep = s.edited || unsent
      if (server && !keep) {
        // 못 올린 것이 있는데 그사이 다른 기기에서 배치를 바꿨으면, 서버 배치를 받고 내가 적은 메모는 합쳐서 다시 올려요
        const merged = takeServer(s, server, data.version)
        writeCache(s)
        show(s)
        if (merged) {
          setNotice('다른 기기에서 바꾼 배치에 여기서 적은 메모를 합쳤어요')
          push(s)
        }
      } else if (keep || s.source === 'v3-dirty' || s.source === 'v2') {
        if (!keep) s.version = data.version // 서버에 배치가 없고 올릴 것은 옛 값뿐이에요
        s.dirty = true
        writeCache(s)
        push(s)
      }
    } catch {
      if (s.dirty) fail(s, FAILED)
    } finally {
      s.loading = false
    }
  }, [show, fail, push])

  useEffect(() => {
    const s = createSession(userId, teamId, firstRef.current)
    firstRef.current = null
    sessionRef.current = s
    setLayout(s.layout)
    setSaveFailed(false)
    setNotice('')
    pull(s)

    const onHidden = () => {
      if (document.visibilityState !== 'hidden') return
      if (s.inFlight) s.pending = true
      else if (s.timer) push(s)
    }
    const onPageHide = () => {
      if (!s.dirty || s.available !== true) return
      const body = JSON.stringify({ version: s.version, layout: s.layout })
      if (new TextEncoder().encode(body).length >= KEEPALIVE_LIMIT) return // 캐시에 남겨 두고 다음에 보내요
      clearTimeout(s.timer)
      s.timer = null
      fetch(s.path, {
        method: 'PUT', keepalive: true, body,
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${getLoginUser()?.token ?? s.token}` },
      }).catch(() => {})
    }
    // 뒤로 가기 캐시에서 되돌아오면 서버 version 을 다시 맞춰요 (keepalive 로 이미 저장됐을 수 있어요)
    const onShow = (e) => {
      if (e.persisted) pull(s)
    }
    document.addEventListener('visibilitychange', onHidden)
    window.addEventListener('pageshow', onShow)
    window.addEventListener('pagehide', onPageHide)
    return () => {
      document.removeEventListener('visibilitychange', onHidden)
      window.removeEventListener('pagehide', onPageHide)
      window.removeEventListener('pageshow', onShow)
      s.closed = true
      // 아직 안 보낸 것은 지금 보내요
      if (s.timer) push(s)
    }
  }, [userId, teamId, pull, push])

  /** fn(지금 배치) → 새 배치. stickyId: 글을 고친 포스트잇 id 하나나 배열 (다른 창과 부딪히면 이것만 옮겨 담아요) */
  const update = useCallback((fn, stickyId) => {
    const s = sessionRef.current
    if (!s) return
    const next = normalize(typeof fn === 'function' ? fn(s.layout) : fn)
    if (!next) return
    // 고치기 전 내용을 한 번만 적어 둬요. 다른 창과 부딪히면 무엇을 고쳤는지 알아야 합칠 수 있어요
    for (const id of [stickyId].flat()) if (id && !s.dirtySticky.has(id)) s.dirtySticky.set(id, noteCfg(s.layout, id))
    s.layout = next
    s.dirty = true
    s.edited = true
    s.token = getLoginUser()?.token ?? s.token
    writeCache(s)
    setLayout(next)
    clearTimeout(s.timer)
    s.timer = setTimeout(() => {
      s.timer = null
      if (s.available === null) pull(s)
      else push(s)
    }, DEBOUNCE_MS)
  }, [pull, push])

  const retry = useCallback(() => {
    const s = sessionRef.current
    if (!s) return
    if (s.available === null) pull(s)
    else push(s)
  }, [pull, push])

  const clearNotice = useCallback(() => setNotice(''), [])

  return { layout, setLayout: update, saveFailed, retry, notice, clearNotice }
}
