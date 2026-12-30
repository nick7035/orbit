import { createContext, useCallback, useContext, useSyncExternalStore } from 'react'
import { api } from './api.js'
import { getLoginUser, onAuthChange, setLoginAvatar } from './auth.js'

/**
 * 프로필 사진. 사람마다 사진 주소를 한 곳(저장소)에 모아 두고, <Avatar> 가 거기서만 읽어요.
 *   const url = useAvatarUrl(userId)   // 사진 주소 문자열 또는 null (이름 첫 글자를 보여 줘요)
 *   loadAvatars()                      // 나와 같은 팀 사람들의 사진 주소를 서버에서 받아 와요
 *   setMyAvatar(id, url)               // 내가 사진을 바꾼 직후 바로 반영
 * 프로젝트 화면 안(<TeamScope>)에서는 그 프로젝트의 사진을 먼저 보고, 없으면 위의 계정 사진을 써요.
 *   loadTeamAvatars(teamId)               // 그 프로젝트에서 보일 사진 주소를 받아 와요
 *   setMyTeamAvatar(teamId, userId, url)  // 내 프로젝트 사진을 바꾼 직후 바로 반영 (null 이면 계정 사진)
 * 서버가 준 주소라도 우리 서버 사진·기본 이미지가 아니면 버려요 (옛 GitHub 주소 등은 방문자 추적에 쓰일 수 있어요).
 */

export const AVATAR_PRESETS = [
  { key: 'cat', label: '고양이', url: '/avatars/cat.svg' },
  { key: 'dog', label: '강아지', url: '/avatars/dog.svg' },
  { key: 'bear', label: '곰', url: '/avatars/bear.svg' },
  { key: 'rabbit', label: '토끼', url: '/avatars/rabbit.svg' },
  { key: 'fox', label: '여우', url: '/avatars/fox.svg' },
  { key: 'penguin', label: '펭귄', url: '/avatars/penguin.svg' },
  { key: 'panda', label: '판다', url: '/avatars/panda.svg' },
  { key: 'koala', label: '코알라', url: '/avatars/koala.svg' },
]

const UPLOADED = /^\/api\/users\/avatars\/[0-9a-f]{32}$/
const PRESET = /^\/avatars\/(cat|dog|bear|rabbit|fox|penguin|panda|koala)\.svg$/

export const isOurAvatar = (url) => typeof url === 'string' && (UPLOADED.test(url) || PRESET.test(url))

/** 사용자 id 를 양의 정수로. 아니면 null (문자열 "7" 과 숫자 7 이 같은 사람이에요) */
export function toId(value) {
  if (typeof value !== 'number' && typeof value !== 'string') return null
  const n = Number(value)
  return Number.isInteger(n) && n > 0 ? n : null
}

const REFRESH_MS = 5 * 60 * 1000

let urls = new Map() // 사용자 id → 사진 주소
const subs = new Map() // 사용자 id → 구독 함수들 (바뀐 사람의 Avatar 만 다시 그려요)
let loadedFor = null // 마지막으로 받아 온 사람 (로그인한 id)
let lastLoadedAt = 0
let epoch = 0 // 로그아웃·계정 전환 때 올라가요. 늦게 온 옛 응답을 버리려고
let inflight = null // { gen, promise }
let trackedId = null
let mineRev = 0 // 내 사진을 직접 바꿀 때마다 올라가요
let pendingForce = false // 진행 중에 force 요청이 또 왔어요: 끝나고 한 번 더 불러요

/** 지금 프로젝트 범위의 팀 id. null 이면 계정 사진 (components/TeamScope) */
export const TeamScopeContext = createContext(null)

/** 내 프로젝트 프로필을 바꾸면 window 에 보내는 이벤트 이름. detail: { teamId } */
export const TEAM_PROFILE_EVENT = 'orbit:team-profile-changed'

const teamUrls = new Map() // 팀 id → (사용자 id → 사진 주소)
const teamStates = new Map() // 팀 id → { loadedAt, inflight, rev, again }
const openScopes = new Map() // 지금 화면에 있는 범위: 팀 id → 개수

function teamState(teamId) {
  if (!teamStates.has(teamId)) teamStates.set(teamId, { loadedAt: 0, inflight: null, rev: 0, again: false })
  return teamStates.get(teamId)
}

function notify(id) {
  subs.get(id)?.forEach((fn) => fn())
}

function replaceAll(next) {
  const prev = urls
  urls = next
  new Set([...prev.keys(), ...next.keys()]).forEach((id) => {
    if (prev.get(id) !== next.get(id)) notify(id)
  })
}

function subscribe(id, fn) {
  if (!subs.has(id)) subs.set(id, new Set())
  subs.get(id).add(fn)
  return () => {
    const set = subs.get(id)
    set?.delete(fn)
    if (set && !set.size) subs.delete(id)
  }
}

const NOTHING = () => () => {}

function shownUrl(teamId, id) {
  if (id === null) return null
  return (teamId === null ? null : teamUrls.get(teamId)?.get(id)) ?? urls.get(id) ?? null
}

export function useAvatarUrl(userId) {
  const id = toId(userId)
  const teamId = useContext(TeamScopeContext)
  const sub = useCallback((fn) => subscribe(id, fn), [id])
  // 스냅샷은 문자열이나 null 이에요 (Map 통째로 돌려주면 매번 다시 그려요)
  return useSyncExternalStore(id === null ? NOTHING : sub, () => shownUrl(teamId, id))
}

/** 지금 저장소에 있는 사진 주소 (훅을 쓸 수 없는 곳·확인용). 없으면 null */
export function peekAvatarUrl(userId) {
  const id = toId(userId)
  return id === null ? null : urls.get(id) ?? null
}

/** 내 사진 주소만 바로 바꿔요 */
export function setMyAvatar(id, url) {
  const n = toId(id)
  if (n === null) return
  mineRev += 1
  const next = new Map(urls)
  if (isOurAvatar(url)) next.set(n, url)
  else next.delete(n)
  if ((next.get(n) ?? null) !== (urls.get(n) ?? null)) {
    urls = next
    notify(n)
    forgetMineInTeams(n) // 프로젝트 사진이 없는 팀에서 옛 계정 사진이 남지 않게
  }
}

/** 계정 사진이 바뀌었어요: 팀마다 받아 둔 내 사진을 지우고 다시 받게 해요 */
function forgetMineInTeams(myId) {
  teamUrls.forEach((map) => map.delete(myId))
  teamStates.forEach((state) => {
    state.rev += 1
    state.loadedAt = 0
  })
  notify(myId)
  openScopes.forEach((_, teamId) => loadTeamAvatars(teamId))
}

/** 서버에서 받은 내 사진 주소를 저장소와 로그인 정보에 맞춰요 (내 정보 화면 등) */
export function adoptMyAvatar(id, url) {
  setMyAvatar(id, url)
  setLoginAvatar(isOurAvatar(url) ? url : null)
}

function seedMine(user) {
  if (user && 'avatarUrl' in user) setMyAvatar(user.id, user.avatarUrl)
}

function reset() {
  loadedFor = null
  lastLoadedAt = 0
  epoch += 1
  inflight = null
  pendingForce = false
  const inTeams = new Set([...teamUrls.values()].flatMap((map) => [...map.keys()]))
  teamUrls.clear()
  teamStates.clear()
  replaceAll(new Map())
  inTeams.forEach(notify)
}

/**
 * 나와 같은 팀 사람들의 사진 주소를 받아 와요. 로그인 안 했으면 아무것도 안 해요.
 * 진행 중이면 그 요청을 같이 기다리고, force 가 아니면 5분 안에 다시 부르지 않아요.
 */
export function loadAvatars({ force = false } = {}) {
  const me = getLoginUser()
  if (!me) return Promise.resolve()
  const myId = toId(me.id)
  if (myId === null) return Promise.resolve()
  if (inflight && inflight.gen === epoch) {
    if (force) pendingForce = true // 지금 요청이 끝나면 한 번 더
    return inflight.promise
  }
  if (!force && loadedFor === myId && Date.now() - lastLoadedAt < REFRESH_MS) return Promise.resolve()

  const gen = epoch
  const rev = mineRev
  const promise = api('/api/users/me/avatars')
    .then((list) => {
      if (gen !== epoch) return // 그 사이 로그아웃·계정 전환
      const next = new Map()
      for (const entry of Array.isArray(list) ? list : []) {
        const id = toId(entry?.userId)
        if (id !== null && isOurAvatar(entry.avatarUrl)) next.set(id, entry.avatarUrl)
      }
      // 요청하는 동안 내가 사진을 바꿨으면 내 것은 그대로 둬요 (방금 바꾼 것을 옛 응답이 되돌리지 않게)
      if (rev !== mineRev) {
        const mine = urls.get(myId)
        if (mine) next.set(myId, mine)
        else next.delete(myId)
      }
      replaceAll(next)
      loadedFor = myId
      lastLoadedAt = Date.now()
      // 내가 바꾸지 않았는데 서버 값이 로그인 정보와 다르면 로그인 정보를 서버에 맞춰요 (다른 기기에서 바꾼 경우)
      if (rev === mineRev && toId(getLoginUser()?.id) === myId) setLoginAvatar(next.get(myId) ?? null)
    })
    .catch(() => {
      // 못 받아도 이름 첫 글자로 보여 줘요. 다음 기회에 다시 받아요
    })
    .finally(() => {
      if (inflight?.promise === promise) inflight = null
      if (pendingForce) {
        pendingForce = false
        if (gen === epoch) loadAvatars({ force: true })
      }
    })
  inflight = { gen, promise }
  return promise
}

/**
 * 한 프로젝트에서 보일 사진 주소를 받아 와요. loadAvatars 처럼 진행 중이면 같이 기다리고,
 * force 가 아니면 5분 안에 다시 부르지 않아요.
 */
export function loadTeamAvatars(teamId, { force = false } = {}) {
  const team = toId(teamId)
  if (team === null || !getLoginUser()) return Promise.resolve()
  const state = teamState(team)
  if (state.inflight) {
    if (force) state.again = true
    return state.inflight
  }
  if (!force && state.loadedAt && Date.now() - state.loadedAt < REFRESH_MS) return Promise.resolve()

  const gen = epoch
  const rev = state.rev
  const promise = api(`/api/teams/${team}/avatars`)
    .then((list) => {
      if (gen !== epoch) return // 그 사이 로그아웃·계정 전환
      if (rev !== state.rev) {
        state.again = true // 받는 동안 내 사진이 바뀌었어요: 옛 응답은 버리고 다시 받아요
        return
      }
      const next = new Map()
      for (const entry of Array.isArray(list) ? list : []) {
        const id = toId(entry?.userId)
        if (id !== null && isOurAvatar(entry.avatarUrl)) next.set(id, entry.avatarUrl)
      }
      const prev = teamUrls.get(team) ?? new Map()
      teamUrls.set(team, next)
      state.loadedAt = Date.now()
      new Set([...prev.keys(), ...next.keys()]).forEach((id) => {
        if (prev.get(id) !== next.get(id)) notify(id)
      })
    })
    .catch(() => {
      // 못 받으면 계정 사진으로 보여 줘요. 다음 기회에 다시 받아요
    })
    .finally(() => {
      if (state.inflight === promise) state.inflight = null
      if (state.again) {
        state.again = false
        if (gen === epoch) loadTeamAvatars(team, { force: true })
      }
    })
  state.inflight = promise
  return promise
}

/** 내 프로젝트 사진만 바로 바꿔요. url 이 null 이면 프로젝트 사진 없음 (계정 사진이 보여요) */
export function setMyTeamAvatar(teamId, userId, url) {
  const team = toId(teamId)
  const id = toId(userId)
  if (team === null || id === null) return
  teamState(team).rev += 1
  const next = new Map(teamUrls.get(team))
  if (isOurAvatar(url)) next.set(id, url)
  else next.delete(id)
  teamUrls.set(team, next)
  notify(id)
}

/** 화면에 범위가 생길 때 불러요. 돌려주는 함수는 사라질 때 불러요 */
export function openTeamScope(teamId) {
  openScopes.set(teamId, (openScopes.get(teamId) ?? 0) + 1)
  loadTeamAvatars(teamId)
  return () => {
    const left = openScopes.get(teamId) - 1
    if (left > 0) openScopes.set(teamId, left)
    else openScopes.delete(teamId)
  }
}

// 로그인 상태가 바뀔 때
trackedId = toId(getLoginUser()?.id)
seedMine(getLoginUser())
onAuthChange(() => {
  const user = getLoginUser()
  if (!user) {
    if (trackedId !== null || urls.size) reset()
    trackedId = null
    return
  }
  const userId = toId(user.id)
  if (userId !== trackedId) {
    // 다른 사람으로 로그인: 앞사람의 사진을 모두 비워요
    reset()
    trackedId = userId
    seedMine(user)
    return
  }
  // 같은 사람인데 사진이 바뀜 (다른 탭에서)
  if ('avatarUrl' in user && (isOurAvatar(user.avatarUrl) ? user.avatarUrl : null) !== (urls.get(userId) ?? null)) {
    setMyAvatar(user.id, user.avatarUrl)
  }
})

if (typeof window !== 'undefined') {
  const refresh = () => {
    if (!getLoginUser()) return
    loadAvatars()
    openScopes.forEach((_, teamId) => loadTeamAvatars(teamId))
  }
  window.addEventListener('focus', refresh)
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') refresh()
  })
}
