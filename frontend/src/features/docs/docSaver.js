import { api } from '../../api.js'
import { getLoginUser, onAuthChange } from '../../auth.js'
import { holdDraft, newDraftKey, removeDraft, writeDraft } from '../../lib/docDrafts.js'
import { fitTitle, titleOf } from './docName.js'

/**
 * 문서 자동 저장. 화면(컴포넌트) 밖에 있어서 문서를 떠나도 끝까지 보내요.
 * 설계: docs/개인공간-문서-설계.md 4-3
 *
 *   await settleDoc(fileId)                              // 떠나며 보내던 저장이 있으면 끝까지 기다려요
 *   const saver = openDocSaver(await get(`/api/files/${fileId}/text`), { teamId })
 *   saver.change(() => saveMarkdown(doc, source))        // 고칠 때마다. 글은 보낼 때 만들어요
 *   saver.flush()                                        // Ctrl+S, 창을 벗어날 때
 *   saver.leave()                                        // 화면을 떠날 때
 *
 * getState().status
 *   saved · dirty(곧 저장) · saving · retrying(다시 해 볼게요)
 *   conflict   다른 곳에서 고침 → resolveMine() 또는 takeTheirs()
 *   blocked    다시 보내도 안 되는 오류. error.code 로 알아봐요 (지워졌으면 saveAsNew())
 *   resolving  위 버튼을 처리하는 중. 편집을 잠가 주세요
 *   stopped    로그아웃했거나 다른 계정이 됨
 */
const PAUSE = 2_000 // 멈춘 지
const AT_MOST = 10_000 // 계속 쓰면
const DRAFT_EVERY = 1_000
const RETRY = [2_000, 5_000, 15_000, 30_000]
const TIMEOUT = 30_000

// 글을 고치면 풀릴 수 있는 오류. 나머지(권한 없음 · 지워짐 · 휴지통)는 고쳐도 다시 보내지 않아요
const FIXED_BY_EDIT = new Set([400, 413])
const canRetry = (e) => !e.status || e.status < 400 || e.status >= 500 || e.status === 408 || e.status === 429

const savers = new Map() // fileId → 저장기

const call = (method, path, body) => api(path, {
  method, body: body && JSON.stringify(body), signal: AbortSignal.timeout(TIMEOUT),
})

function createDoc(teamId, folderId, title) {
  const create = (place) => call('POST', `/api/teams/${teamId}/documents`, { ...place, name: fitTitle(title) })
  return create(folderId == null ? { toRoot: true } : { folderId }).catch((e) => {
    if (e.status === 404 && folderId != null) return create({}) // 폴더도 지워졌어요
    throw e
  })
}

/**
 * 새 문서를 만들고 본문까지 저장해요. slot 은 도중에 실패했을 때 만들어 둔 문서를 기억해서, 다시 눌러도 또 만들지 않아요.
 * 그사이 다른 창에서 그 문서를 고치거나 지웠으면 그 글은 두고 새로 만들어요
 */
async function fillNew(slot, create, text) {
  if (slot.doc) {
    const now = await call('GET', `/api/files/${slot.doc.fileId}/text`).catch((e) => {
      if (e.status === 404) return null
      throw e
    })
    if (now && !now.reason && (now.hash === slot.hash || slot.sent.has(now.text))) slot.hash = now.hash
    else slot.doc = null
  }
  if (!slot.doc) {
    slot.doc = await create()
    slot.hash = slot.doc.hash
    slot.sent = new Set() // 보낸 글들. 답만 못 받았으면 서버에는 저장됐을 수 있어요
  }
  slot.sent.add(text)
  const res = await call('PUT', `/api/files/${slot.doc.fileId}/text`, { text, baseHash: slot.hash, newVersion: false })
  slot.hash = res.hash
  return { ...slot.doc, ...res, text }
}

const made = new Map() // 남은 글 → fillNew 의 slot
/** 문서가 없어진 "남은 글"을 새 문서로. 저장한 다음에 이 PC 의 글을 지워요 */
export async function saveDraftAsNew(draft) {
  if (!made.has(draft.key)) made.set(draft.key, {})
  const doc = await fillNew(made.get(draft.key), () => createDoc(draft.teamId, draft.folderId, titleOf(draft.name)), draft.text)
  made.delete(draft.key)
  removeDraft(draft.key)
  return doc
}

export function openDocSaver(file, { teamId }) {
  savers.get(file.fileId)?.stop({ keep: true })
  const { fileId } = file
  let { name, folderId, fixedName } = file
  const userId = getLoginUser()?.id
  const path = `/api/files/${fileId}/text`
  const key = newDraftKey(userId, fileId)
  const release = holdDraft(key)
  const listeners = new Set()

  let state = { status: 'saved', savedAt: file.savedAt ?? null, error: null, draftFailed: false }
  let hash = file.hash
  let savedText = file.text
  let rev = 0 // 고칠 때마다 1씩
  let savedRev = 0
  let latest = null // { rev, make, text }
  let running = null // 보내는 중인 요청
  let again = false // 보내는 동안 바로 저장해 달라고 했는지
  let unsure = [] // 보냈는데 답을 못 받은 글. 서버에는 저장됐을 수 있어요
  let copy = {} // 내 글을 옮겨 적는 새 문서 (fillNew 의 slot)
  let job = null // 충돌 풀기 · 되돌리기를 하는 중
  let failures = 0
  let dirtySince = 0
  let saveTimer = null
  let draftTimer = null
  let left = false

  const set = (next) => {
    state = { ...state, ...next }
    listeners.forEach((fn) => fn())
  }
  const stopped = () => state.status === 'stopped'
  const unsaved = () => rev !== savedRev

  function textNow() {
    if (latest.text === undefined) latest.text = latest.make()
    return latest.text
  }

  /** @returns {boolean} 저장 안 된 글이 이 PC 에 있는지 */
  function keepDraft() {
    clearTimeout(draftTimer)
    draftTimer = null
    if (stopped() || !unsaved()) return false
    let text = null
    try {
      text = textNow()
    } catch (e) {
      // Markdown 으로 딱 맞게 쓸 수 없는 글이에요. 모양이 조금 달라져도 글자는 다 있는 것을 둬요
      if (typeof e.text !== 'string') {
        set({ draftFailed: true })
        return false
      }
      text = e.text
    }
    const ok = writeDraft(key, { fileId, teamId, folderId, name, rev, baseHash: hash, text, at: Date.now() })
    if (ok === state.draftFailed) set({ draftFailed: !ok })
    return ok
  }

  function schedule(wait) {
    clearTimeout(saveTimer)
    saveTimer = setTimeout(send, wait)
  }
  const pace = () => schedule(Math.max(0, Math.min(PAUSE, dirtySince + AT_MOST - Date.now())))

  function saved(doneRev, text, res) {
    hash = res.hash
    savedText = text
    savedRev = doneRev
    failures = 0
    unsure = []
    removeDraft(key, doneRev)
    if (unsaved()) {
      dirtySince = Date.now()
      set({ status: 'dirty', savedAt: res.savedAt, error: null })
    } else set({ status: 'saved', savedAt: res.savedAt, error: null, draftFailed: false })
  }

  const block = (e) => set({ status: e.code === 'DOC_CHANGED' ? 'conflict' : 'blocked', error: e })

  function send() {
    clearTimeout(saveTimer)
    saveTimer = null
    if (running) {
      again = true
      return running
    }
    if (stopped() || !unsaved() || state.status === 'conflict' || state.status === 'resolving') return Promise.resolve()
    running = attempt().finally(() => {
      running = null
      if (stopped()) return
      if (state.status === 'dirty') {
        if (again || left) schedule(0)
        else pace()
      }
      again = false
      closeIfDone()
    })
    return running
  }

  async function attempt() {
    // 로그인한 사람이 바뀌었는데 아직 못 들었을 수 있어요. 남의 이름으로 보내지 않아요
    if (getLoginUser()?.id !== userId) return stop({ keep: true })
    const sending = rev
    let text
    try {
      text = textNow()
    } catch (e) {
      return block(e)
    }
    if (text === savedText && !unsure.length) return saved(sending, text, { hash, savedAt: state.savedAt })
    keepDraft()
    set({ status: 'saving' })
    try {
      const res = await put(text)
      if (!stopped()) saved(sending, text, res)
    } catch (e) {
      if (stopped()) return
      if (canRetry(e)) {
        set({ status: 'retrying', error: e })
        schedule(RETRY[Math.min(failures++, RETRY.length - 1)])
      } else block(e)
    }
  }

  async function put(text) {
    const push = async () => {
      try {
        return await call('PUT', path, { text, baseHash: hash, newVersion: false })
      } catch (e) {
        if (canRetry(e) && !unsure.includes(text)) unsure.push(text)
        throw e
      }
    }
    try {
      return await push()
    } catch (e) {
      if (e.code !== 'DOC_CHANGED' || !unsure.length) throw e
      // 답을 못 받은 내 저장이 사실은 됐던 것이면 다른 사람이 고친 게 아니에요
      const now = await call('GET', path)
      if (!unsure.includes(now.text)) throw e
      hash = now.hash
      savedText = now.text
      unsure = []
      return push()
    }
  }

  /** 고친 것을 알려요. 처리하는 중(resolving)이거나 멈췄으면 false */
  function change(make) {
    if (stopped() || state.status === 'resolving') return false
    if (!unsaved()) dirtySince = Date.now()
    rev += 1
    latest = { rev, make, text: undefined }
    draftTimer ??= setTimeout(keepDraft, DRAFT_EVERY)
    const { status, error } = state
    const stuck = status === 'conflict' || (status === 'blocked' && error.code !== 'DOC_UNSAFE' && !FIXED_BY_EDIT.has(error.status))
    if (stuck || status === 'retrying') return true // retrying 은 정해 둔 때에 가장 새 글을 보내요
    if (status !== 'saving') set({ status: 'dirty', error: null })
    if (!running) pace()
    return true
  }

  /** 지금 바로 저장해요. 끝나면 풀리는 Promise */
  async function flush() {
    await job?.catch(() => {}) // 충돌을 푸는 중이면 끝난 다음에
    if (draftTimer) keepDraft()
    if (state.status === 'blocked' || !unsaved()) return running ?? undefined
    if (!running) return send()
    again = true
    await running
    return send()
  }

  // ── 두 창에서 고쳤을 때 · 지워졌을 때 ──

  async function resolve(work, from = ['conflict', 'blocked']) {
    if (!from.includes(state.status)) throw new Error('지금은 할 수 없어요.')
    if (getLoginUser()?.id !== userId) {
      stop({ keep: true })
      throw new Error('로그인한 계정이 바뀌었어요.')
    }
    const before = { status: state.status, error: state.error }
    keepDraft()
    set({ status: 'resolving' })
    const doing = async () => work(rev, unsaved() ? textNow() : savedText)
    job = doing()
    try {
      return await job
    } catch (e) {
      if (!stopped()) set(e.code === 'DOC_CHANGED' && unsaved() ? { status: 'conflict', error: e } : before)
      throw e
    } finally {
      job = null
      closeIfDone()
    }
  }

  /** 내 글로 저장. 저쪽 글은 버전 기록에 남아요 */
  const resolveMine = () => resolve(async (sending, text) => {
    const now = await call('GET', path)
    const res = await call('PUT', path, { text, baseHash: now.hash, newVersion: true })
    if (!stopped()) saved(sending, text, res)
  })

  /** 내 글을 새 문서로 만들고 본문까지 저장해요 */
  const copyMine = (title, text) => fillNew(copy, () => createDoc(teamId, folderId, title), text)

  /** 옛 버전의 글로 되돌려요. 지금 글(그사이 다른 곳에서 고쳤으면 그 글)은 버전 기록에 남아요 */
  const restore = (text) => resolve(async () => {
    const now = await call('GET', path)
    const res = await call('PUT', path, { text, baseHash: now.hash, newVersion: true }).catch((e) => {
      if (canRetry(e)) unsure.push(text) // 답만 못 받았으면 서버에는 되돌려졌을 수 있어요
      throw e
    })
    if (!stopped()) saved(rev, text, res)
  }, ['saved'])

  /** 휴지통에서 되돌렸을 때처럼 막힌 까닭이 풀렸으면 다시 저장해요 */
  function resume() {
    if (state.status !== 'blocked') return undefined
    set({ status: unsaved() ? 'dirty' : 'saved', error: null })
    return send()
  }

  /** 저쪽 글 보기. 내 글은 "이름 (내 글).md" 로 남겨요. @returns {{ mine, theirs }} theirs 로 편집기를 바꾸세요 */
  const takeTheirs = () => resolve(async (sending, text) => {
    const mine = await copyMine(fitTitle(titleOf(name), ' (내 글)'), text)
    const theirs = await call('GET', path)
    if (!stopped()) {
      saved(sending, theirs.text, theirs)
      moved(theirs)
      copy = {}
    }
    return { mine, theirs }
  })

  /** 지워진 문서의 글을 새 문서로. 이 저장기는 끝나요. @returns 새 문서 */
  const saveAsNew = () => resolve(async (sending, text) => {
    const made = await copyMine(titleOf(name), text)
    removeDraft(key, sending)
    stop()
    return made
  })

  /** 다른 곳에서 이름이나 폴더를 바꿨을 때. 남은 글과 "(내 글)" 문서에 써요 */
  function moved(now) {
    fixedName = now.fixedName ?? fixedName
    name = now.name ?? name
    folderId = now.folderId ?? null
  }

  /** 창으로 돌아왔을 때. 내가 고친 것이 없고 다른 곳에서 글 · 이름 · 폴더가 바뀌었거나 휴지통으로 갔으면 새 글을, 아니면 null 을 줘요 */
  async function checkRemote() {
    if (state.status !== 'saved') return null
    const asked = rev
    const now = await call('GET', path)
    const same = now.fixedName === fixedName && now.hash === hash && !now.reason && now.name === name && (now.folderId ?? null) === (folderId ?? null)
    return state.status === 'saved' && rev === asked && !same ? now : null
  }

  /**
   * checkRemote 가 준 글로 편집기를 바꾸기 직전에. false 면 그사이 고친 것이 있으니 바꾸지 마세요.
   * 'moved' 면 글은 그대로고 이름이나 폴더만 바뀌었어요
   */
  function rebase(now) {
    if (state.status !== 'saved' || unsaved()) return false
    moved(now)
    if (now.hash === hash) return 'moved'
    hash = now.hash
    savedText = now.text
    set({ savedAt: now.savedAt })
    return true
  }

  // ── 떠나기 ──

  function closeIfDone() {
    if (!left || running || job || stopped()) return
    // 사람이 골라야 풀리는 상태로 떠났으면 이 PC 에 남겨요. 다시 열 때 "남은 글" 로 나와요
    if (!unsaved() || state.status === 'conflict' || state.status === 'blocked') stop({ keep: true })
  }

  /** 화면을 떠나요. 남은 글을 마저 보내고 스스로 사라져요 */
  function leave() {
    left = true
    const done = flush()
    closeIfDone()
    return done
  }

  /** 더는 보내지 않아요. keep: 저장 안 된 글을 이 PC 에 남겨요 */
  function stop({ keep = false } = {}) {
    if (stopped()) return
    if (keep) keepDraft()
    clearTimeout(saveTimer)
    clearTimeout(draftTimer)
    release()
    if (savers.get(fileId) === saver) savers.delete(fileId)
    set({ status: 'stopped' })
  }

  const saver = {
    fileId, userId, moved, change, flush, leave, stop, resolveMine, takeTheirs, saveAsNew, checkRemote, rebase, keepDraft, unsaved, restore, resume,
    /** 제목을 바꿨을 때. 남은 글과 "(내 글)" 문서의 이름에 써요 */
    rename: (next) => { name = next },
    getState: () => state,
    subscribe: (fn) => {
      listeners.add(fn)
      return () => listeners.delete(fn)
    },
    retryNow: () => { if (state.status === 'retrying') send() },
  }
  savers.set(fileId, saver)
  return saver
}

export async function flushDoc(id) {
  const saver = savers.get(id)
  await saver?.flush()
  return saver?.unsaved() ?? false
}

export function docMoved(id, file) {
  const saver = savers.get(id)
  saver?.moved(file)
  if (saver?.unsaved()) saver.keepDraft()
}

export function stopDoc(id) {
  savers.get(id)?.stop({ keep: true })
}

/** 문서를 열기 전에. 떠나며 보내던 저장이 남아 있으면 한 번 보내 보고 돌아와요 (실패한 글은 "남은 글" 로 나와요) */
export async function settleDoc(fileId) {
  const saver = savers.get(fileId)
  if (!saver) return
  await saver.leave()
  saver.stop({ keep: true })
}

/** 쓰고 있는 문서를 모두 지금 저장해 봐요. 3초까지만 기다려요 */
export const flushDocs = () => Promise.race([
  Promise.all([...savers.values()].map((saver) => saver.flush())),
  new Promise((done) => { setTimeout(done, 3_000) }),
])

/** 저장되지 않은 문서가 있는지. 이 PC 에 두지도 못한 글까지 봐요 */
export const hasUnsavedDocs = () => [...savers.values()].some((saver) => saver.unsaved())

const each = (fn) => [...savers.values()].forEach(fn)

// 직접 로그아웃한 것이 아니면 (만료 · 다른 탭에서 바뀐 계정) 글을 이 PC 에 남겨요. 직접 로그아웃한 것은 auth.js 가 지워요
onAuthChange((reason) => each((saver) => {
  if (getLoginUser()?.id !== saver.userId) saver.stop({ keep: reason !== 'logout' })
}))

if (typeof window !== 'undefined') {
  window.addEventListener('online', () => each((saver) => saver.retryNow()))
  window.addEventListener('pagehide', () => each((saver) => saver.keepDraft()))
  window.addEventListener('beforeunload', (e) => {
    if (hasUnsavedDocs()) e.preventDefault()
  })
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') each((saver) => saver.flush())
  })
}
