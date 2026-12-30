/**
 * 아직 서버에 저장되지 않은 문서 글을 이 PC(localStorage)에 둬요.
 * 키가 회원 · 파일 · 쓰는 곳마다 달라서, 두 창이 같은 문서를 열어도 서로의 글을 지우지 않아요.
 * 글을 쓰는 동안에는 같은 이름의 잠금(Web Locks)을 쥐고 있어요. 창이 꺼지면 브라우저가 풀어 줘서,
 * 잠금이 없는 글이 "남은 글" 이에요. auth.js 가 불러 쓰니 여기서 auth.js 를 부르지 마세요.
 */
const PREFIX = 'orbit.docDraft.v1.'
const CODE_PREFIX = 'orbit.codeDraft.v1.' // 실시간 코딩에서 보내지 못한 코드
const held = new Set() // 이 창에서 쓰고 있는 키
const freed = new Set() // 이 창에서 놓은 키. 브라우저의 잠금은 조금 뒤에 풀려요

const newKey = (prefix, userId, id) =>
  `${prefix}${userId}.${id}.${Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => b.toString(16).padStart(2, '0')).join('')}`
export const newDraftKey = (userId, fileId) => newKey(PREFIX, userId, fileId)
export const newCodeDraftKey = (userId, docId) => newKey(CODE_PREFIX, userId, docId)

/** @returns {boolean} 뒀는지. 자리가 모자라거나 저장이 막힌 브라우저면 false */
export function writeDraft(key, draft) {
  try {
    localStorage.setItem(key, JSON.stringify(draft))
    return true
  } catch {
    return false
  }
}

export function readDraft(key) {
  try {
    return JSON.parse(localStorage.getItem(key))
  } catch {
    return null
  }
}

/** upTo 를 주면 그 번호까지의 글일 때만 지워요. 보내는 동안 더 쓴 글은 남아요 */
export function removeDraft(key, upTo = Infinity) {
  const draft = readDraft(key)
  if (draft && draft.rev > upTo) return
  try {
    localStorage.removeItem(key)
  } catch {
    // 저장이 막힌 브라우저
  }
}

function draftKeys(prefix) {
  try {
    return Object.keys(localStorage).filter((key) => key.startsWith(prefix))
  } catch {
    return []
  }
}

/** 그 회원의 저장 안 된 글이 이 PC 에 있는지 (로그아웃하기 전에 물어볼 때) */
export const hasDrafts = (userId) => userDraftKeys(userId).length > 0
const userDraftKeys = (userId) => [...draftKeys(`${PREFIX}${userId}.`), ...draftKeys(`${CODE_PREFIX}${userId}.`)]

/** 누구의 글이든 이 PC 에 남아 있는지 (로그인하지 않았을 때) */
export const hasAnyDraft = () => draftKeys(PREFIX).length > 0 || draftKeys(CODE_PREFIX).length > 0

/** 그 코드 파일에서 보내지 못하고 남은 코드. 오래된 것부터 (여러 번 남았으면 그 순서대로 넣어요) */
export const codeDrafts = (userId, docId) => draftKeys(`${CODE_PREFIX}${userId}.${docId}.`)
  .map((key) => ({ key, ...readDraft(key) }))
  .filter((draft) => draft.docId)
  .sort((a, b) => a.at - b.at)

/** 이 창에서 아직 보내지 못한 코드가 있는지 물어볼 함수들. 편집기(live.js)가 커서 로그아웃 창이 직접 부르지 않게 여기 둬요 */
export const unsentCode = new Set()

/** 직접 로그아웃할 때. 다른 회원의 글은 건드리지 않아요 */
export function clearUserDrafts(userId) {
  userDraftKeys(userId).forEach((key) => removeDraft(key))
}

/** 이 글을 쓰고 있다고 알려요. 돌려받은 함수를 부르면 풀려요 */
export function holdDraft(key) {
  held.add(key)
  let free
  const until = new Promise((resolve) => { free = resolve })
  // https 가 아니면 navigator.locks 가 없어요. 그때는 이 창의 것만 가려요
  globalThis.navigator?.locks?.request(key, () => until)?.catch(() => {})
  return () => {
    held.delete(key)
    freed.add(key)
    free()
  }
}

/** 쓰던 창이 없어진 글. 최근 것부터. fileId 를 빼면 그 회원의 모든 문서 */
export async function leftoverDrafts(userId, fileId) {
  let locked = []
  try {
    locked = (await globalThis.navigator?.locks?.query())?.held.map((lock) => lock.name) ?? []
  } catch {
    // 물어보지 못하면 이 창의 것만 빼요
  }
  return draftKeys(fileId === undefined ? `${PREFIX}${userId}.` : `${PREFIX}${userId}.${fileId}.`)
    .filter((key) => !held.has(key) && (freed.has(key) || !locked.includes(key)))
    .map((key) => ({ key, ...readDraft(key) }))
    .filter((draft) => draft.fileId)
    .sort((a, b) => b.at - a.at)
}
