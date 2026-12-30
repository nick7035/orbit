/**
 * 쓰던 글 임시 저장 (이 브라우저에만). 회원마다, 글마다, 쓰는 창마다 따로 둬요 (탭 두 개가 서로 덮지 않게). 자리는 두 개예요.
 *   saved: "임시저장" 버튼 · 나갈 때 "임시저장하고 나가기"로 저장한 것
 *   auto : 쓰는 동안 몰래 저장하는 것. 탭이 닫히거나 출입증이 끝나 갑자기 로그인 화면으로 가도 남게요.
 *          정상으로 나가면(임시저장 · 저장 안 함 · 올리기) 지워요
 * 올리면 그 창의 것을, 직접 로그아웃하면 모두 지워요.
 * 창 번호(id)가 없는 열쇠는 창마다 나누기 전에 저장한 것이에요. 그대로 불러올 수 있어요.
 *   draft = { form, images, contestPick, contestBefore, baseUpdatedAt, savedAt }
 *     contestBefore: 저장할 때 참가 중인 콘테스트 번호 또는 null
 *     images: [{ token, url, at }]  at: 사진을 올린 때(ms). 서버는 글에 안 붙은 사진을 하루 뒤 지워요. 올린 글의 사진은 null
 *     url: 서버 주소, 작은 사진(data:) 또는 null
 *     baseUpdatedAt: 고치기에서 불러온 글의 updatedAt (새 글은 null)
 */
const prefix = (userId) => `orbit.community.draft.${userId}.`
const keyOf = (userId, recipeId, id, kind) => prefix(userId) + (recipeId ?? 'new') + (id ? `.${id}` : '') + (kind === 'auto' ? '.auto' : '')
const LOCK = 'orbit.community.draft.'

/** 쓰는 창 하나의 번호. 새로고침해도 새 번호예요 (앞의 것은 닫힌 창의 글로 남아서 다시 물어요) */
export const newDraftId = () => `t${globalThis.crypto?.randomUUID?.() ?? Math.random().toString(36).slice(2)}`

/** 이 창이 쓰는 중이라고 알려요. 탭이 닫히거나 멈춰도 브라우저가 풀어 줘요. 돌려준 함수를 부르면 풀려요 */
export function holdDraft(id) {
  let release
  const done = new Promise((resolve) => { release = resolve })
  globalThis.navigator?.locks?.request(LOCK + id, () => done).catch(() => {})
  return release
}

/** 지금 열려 있는 창들의 번호. 알 수 없는 브라우저면 빈 목록 */
export async function liveDrafts() {
  try {
    const { held } = await navigator.locks.query()
    return new Set(held.filter(({ name }) => name.startsWith(LOCK)).map(({ name }) => name.slice(LOCK.length)))
  } catch {
    return new Set()
  }
}

function read(key) {
  try {
    const draft = JSON.parse(localStorage.getItem(key))
    return draft?.form ? draft : null
  } catch {
    return null // 저장이 막혔거나 값이 깨졌으면 없는 것으로 봐요
  }
}

/** 저장했으면 true. 저장이 막혔거나 자리가 없으면 false */
export function writeDraft(userId, recipeId, id, draft, kind = 'saved') {
  try {
    const key = keyOf(userId, recipeId, id, kind)
    try {
      localStorage.setItem(key, JSON.stringify(draft))
    } catch {
      // 저장에 실패하면 미리보기만 빼고 다시 저장해요
      const images = draft.images?.map((p) => p.url?.startsWith('data:') ? { ...p, url: null } : p)
      localStorage.setItem(key, JSON.stringify({ ...draft, images }))
    }
    return true
  } catch {
    return false
  }
}

export function removeDraft(userId, recipeId, id, kind = 'saved') {
  try {
    localStorage.removeItem(keyOf(userId, recipeId, id, kind))
  } catch {
    // 저장이 막힌 브라우저에는 지울 것도 없어요
  }
}

/**
 * 닫힌 창이 남긴 것 중 가장 최근 것 { ...draft, id, kind }. 없으면 null.
 * 지금 다른 창에서 쓰고 있는 것(live)은 빼요. 예전에 저장한 것(savedAt 없음)은 가장 오래된 것으로 봐요
 */
export function latestDraft(userId, recipeId, live = new Set()) {
  const start = prefix(userId) + (recipeId ?? 'new')
  let best = null
  try {
    for (const key of Object.keys(localStorage)) {
      const [, id = '', auto] = (key.startsWith(start) && /^(?:\.(t[\w-]+))?(\.auto)?$/.exec(key.slice(start.length))) || [null]
      if (!key.startsWith(start) || key !== keyOf(userId, recipeId, id, auto && 'auto') || live.has(id)) continue
      const draft = read(key)
      if (!draft) continue
      const gap = (draft.savedAt ?? 0) - (best?.savedAt ?? 0)
      if (!best || gap > 0 || (gap === 0 && !auto)) best = { ...draft, id, kind: auto ? 'auto' : 'saved' }
    }
  } catch {
    // 저장이 막힌 브라우저에는 남은 것도 없어요
  }
  return best
}

/** 불러온 글의 두 자리를 이 창의 것으로 옮겨요. 그 사이 다른 창이 가져갔으면 false */
export function takeDraft(userId, recipeId, from, to) {
  let moved = false
  for (const kind of ['saved', 'auto']) {
    const draft = read(keyOf(userId, recipeId, from, kind))
    if (!draft || !writeDraft(userId, recipeId, to, draft, kind)) continue
    removeDraft(userId, recipeId, from, kind)
    moved = true
  }
  return moved
}

export function clearDrafts(userId) {
  try {
    Object.keys(localStorage)
      .filter((key) => key.startsWith(prefix(userId)))
      .forEach((key) => localStorage.removeItem(key))
  } catch {
    // 저장이 막힌 브라우저에는 지울 것도 없어요
  }
}
