/**
 * 실시간 공동 편집 (Yjs) — 편집기 하나에 파일 하나.
 *
 * 서버가 파일마다 "세션"(rev)을 두고, 시작 내용(base) + 순번(seq) 붙은 변경을 쌓아요. 순번은 DB 가 매겨서
 * 팀원마다 다른 서버에 붙어 있어도 모두 같은 순서로 받아요.
 * - 모두 base 를 같은 방식(clientID 0)으로 넣어서 같은 문서에서 출발해요
 * - 동시에 쳐도 Yjs 가 양쪽 입력을 모두 살려서 합쳐요
 * - 변경은 순번대로 적용해요. 중간이 빠지면 잠깐 기다렸다가 서버에서 빠진 것만 받아요
 * - 저장은 내 변경이 순번을 받아 돌아온 뒤, 그 순번까지의 내용을 보내요
 *
 * 주고받는 방법(transport)은 아래 api·subscribe 만 써요. 나중에 전용 Yjs 서버로 바꿀 때 이 부분만 바꾸면 돼요.
 */
import * as Y from 'yjs'
import { MonacoBinding } from 'y-monaco'
import { api } from '../../api.js'
import { getLoginUser, onAuthChange } from '../../auth.js'
import { codeDrafts, newCodeDraftKey, removeDraft, unsentCode, writeDraft } from '../../lib/docDrafts.js'
import { onStatus, subscribe } from '../../realtime.js'

/** 이 화면(탭)을 구분하는 값. 내 변경이 돌아온 것인지 알 때 써요 */
export const CLIENT_ID = Math.random().toString(36).slice(2)

export function toB64(u8) {
  let s = ''
  for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000))
  return btoa(s)
}

export function fromB64(s) {
  const bin = atob(s)
  const u8 = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i)
  return u8
}

/** 서버 세션 내용으로 문서 만들기 (모두 똑같은 결과가 나와요) */
export function docFrom(snap) {
  const doc = new Y.Doc()
  const own = doc.clientID
  const text = doc.getText('t')
  doc.clientID = 0 // 시작 내용은 모두 같은 아이디로 넣어서 겹쳐도 한 번만 들어가요
  if (snap.base) doc.transact(() => text.insert(0, snap.base), 'seed')
  doc.clientID = own
  for (const u of snap.updates || []) Y.applyUpdate(doc, fromB64(u.data), 'remote')
  return { doc, text }
}

function svAhead(a, b) {
  for (const [client, clock] of a) if ((b.get(client) || 0) < clock) return true
  return false
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

const CLOSE_RETRY_MS = 3000

/** 닫는 중인(남은 변경을 저장하는 중인) 문서들. closed 가 끝나면 저장했는지(true/false) 알려 줘요 */
const closingDocs = new Set()

/**
 * 방금 닫은 파일들의 저장이 끝날 때까지 기다려요. 커밋·Pull 앞에서 불러요.
 * 하나라도 저장하지 못했으면 예외를 던져요 (저장 안 된 내용을 빼고 커밋하거나 Pull 이 덮어쓰지 않게)
 */
export async function settleClosingDocs() {
  const results = await Promise.all([...closingDocs].map((live) => live.closed))
  if (results.includes(false)) {
    throw Object.assign(new Error('방금 닫은 파일을 저장하지 못했어요. 연결되면 저절로 보내니 잠시 뒤 다시 해 주세요.'), { code: 'LIVE_UNSAVED' })
  }
}

/**
 * 다시 보내도 결과가 같은 오류인지 (권한 없음 403, 파일 없음 404, 너무 큼 413, 잘못된 요청 400 등).
 * 연결 문제(상태 없음)·서버 오류(5xx)·시간 초과(408)·너무 잦음(429)은 잠시 뒤 다시 해 봐요
 */
export function isPermanent(e) {
  const s = e?.status
  return !!s && s >= 400 && s < 500 && s !== 408 && s !== 429 && e.code !== 'LIVE_STALE'
}

export class LiveDoc {
  /**
   * @param {object} o
   * @param {number} o.docId
   * @param {import('monaco-editor').editor.IStandaloneCodeEditor} o.editor
   * @param {()=>string} [o.path]               파일 경로 (남은 코드를 알릴 때 써요)
   * @param {(state:string)=>void} [o.onState]  loading | saved | dirty | saving | error | failed(다시 해도 소용없어요)
   * @param {(msg:string)=>void} [o.onError]
   * @param {(file:object, readOnly:boolean)=>void} [o.onReady]   편집 준비 끝 (파일 정보, 보호 브랜치라 보기만 하는지)
   * @param {()=>void} [o.onGone]               파일이 지워졌어요
   * @param {(how:string)=>void} [o.onReset]    서버가 내용을 새로 바꿨어요: kept | dropped | reset
   * @param {(m:object)=>void} [o.onRemote]     다른 사람 변경 (커서 위치 표시용)
   * @param {(how:string, path:string)=>void} [o.onLeft]  닫을 때 보내지 못한 코드: kept(이 PC 에 두고 다시 보내요) | stuck(이 PC 에 뒀지만 다시 보내도 소용없어요) | lost(둘 자리가 없어요) | sent(나중에 보냈어요)
   * @param {(draft:object)=>void} [o.onDraft]  이 PC 에 남은 코드가 있는데 파일이 바뀌어서 넣지 못했어요
   * @param {()=>object} [o.selection]          내 커서 위치 {line, column}
   */
  constructor(o) {
    Object.assign(this, o)
    this.state = 'loading'
    this.outbox = []
    this.mine = new Set() // 보냈고 순번도 받았지만 아직 순서대로 돌아오지 않은 내 변경
    this.inflight = 0 // 보내는 중
    this.offline = false
    this.waiting = new Map() // 먼저 도착한 변경 (순번 → 메시지)
    this.early = [] // 처음 내용을 받기 전에 온 메시지 (받은 뒤 차례로 처리해요)
    this.queue = Promise.resolve()
    this.destroyed = false
    this.closing = false // 화면을 떠나는 중: 남은 내용만 보내고 편집기는 건드리지 않아요
    this.applying = 0
    this.onDocUpdate = this.onDocUpdate.bind(this)
    this.userId = getLoginUser()?.id
    this.drafts = new Set() // 이 PC 에 둔 내 코드. 서버에 다 저장되면 지워요
    this.unsent = this.unsent.bind(this)
    unsentCode.add(this.unsent)
    // 로그인 시간이 끝나면 다시 로그인해서 이어 쓸 수 있게 둬요 (직접 로그아웃하면 물어보고 지워요)
    this.offAuth = onAuthChange((reason) => { if (reason === 'expired' && this.unsent()) this.keepDraft(true) })
  }

  setState(s) {
    if (s === 'saved') this.dropDrafts()
    if (this.state === s) return
    this.state = s
    this.onState?.(s)
  }

  get dirty() {
    return !!this.doc && (this.outbox.length > 0 || this.inflight > 0 || this.mine.size > 0
      || this.seq > this.savedSeq || this.offline)
  }

  /** 아직 서버가 받지 못한 내 코드가 있는지 */
  unsent() {
    return !!this.doc && (this.outbox.length > 0 || !!this.sendingUpdate)
  }

  /** 보내지 못한 코드를 이 PC 에 둬요. 다음에 이 파일을 열면 다시 넣어요 (adoptDrafts). 뒀으면 true */
  keepDraft(expired = false) {
    if (!this.doc || this.userId == null || (!expired && getLoginUser()?.id !== this.userId)) return false
    const updates = [...(this.sendingUpdate ? [this.sendingUpdate] : []), ...this.outbox]
    const draft = {
      docId: this.docId, path: this.path?.(), rev: this.rev, at: Date.now(), text: this.text.toString(),
      data: updates.length ? toB64(updates.length === 1 ? updates[0] : Y.mergeUpdates(updates)) : null,
    }
    this.draftKey ??= newCodeDraftKey(this.userId, this.docId)
    this.drafts.add(this.draftKey)
    // base 는 서버 내용이 그대로인지 견줄 때 써요. 자리가 모자라면 빼고 둬요
    return writeDraft(this.draftKey, { ...draft, base: this.savedText }) || writeDraft(this.draftKey, draft)
  }

  dropDrafts() {
    this.drafts.forEach((key) => removeDraft(key))
    this.drafts.clear()
  }

  /**
   * 지난번에 보내지 못하고 이 PC 에 둔 코드를 다시 넣어요.
   * 세션(rev)이 같으면 변경만 합쳐서 남의 입력과 섞여도 안전해요. 세션이 바뀌었으면 서버 내용이 그때와 같을 때만 넣고,
   * 아니면 덮어쓰지 않고 화면에 알려요
   */
  adoptDrafts(readOnly) {
    for (const draft of codeDrafts(this.userId, this.docId)) {
      const now = this.text.toString()
      if (draft.text === now || (draft.rev === this.rev && !draft.data)) {
        this.drafts.add(draft.key) // 이미 서버가 받았어요. 저장되면 지워요
      } else if (!readOnly && draft.rev === this.rev && draft.data) {
        this.drafts.add(draft.key)
        Y.applyUpdate(this.doc, fromB64(draft.data), 'draft')
      } else if (!readOnly && draft.base != null && draft.base === now) {
        this.drafts.add(draft.key)
        this.replaceText(draft.text)
      } else {
        this.onDraft?.(draft)
      }
    }
    if (!this.dirty) this.dropDrafts()
  }

  /** 다른 사람 변경을 적용하는 중이면 true (그때는 내 커서를 보내지 않아요) */
  get applyingRemote() {
    return this.applying > 0
  }

  async start() {
    this.setState('loading')
    this.unsub = subscribe(`/topic/code/${this.docId}`, (m) => this.enqueue(() => this.receive(m)))
    // 연결이 끊겼다 붙으면 그사이 놓친 변경을 받아요.
    // onStatus 는 지금 상태로 한 번 바로 불러요: 이미 연결돼 있으면 곧 받을 처음 내용이 최신이라 건너뛰고,
    // 아직 연결 중이었으면 붙는 순간(구독이 걸리기 전 사이)을 놓치지 않게 따라잡아요
    let first = true
    this.offStatus = onStatus((s) => {
      const initial = first
      first = false
      if (s !== 'connected' || initial) return
      if (this.doc) this.enqueue(() => this.catchUp())
    })
    await this.load()
  }

  /** 처음 내용 받기. 연결 문제면 잠시 뒤 다시 받아요 */
  async load() {
    try {
      const snap = await api(`/api/code/docs/${this.docId}/live`)
      if (this.destroyed || this.closing) return
      this.build(snap)
      this.adoptDrafts(snap.readOnly)
      this.settle(snap.readOnly)
      this.onReady?.(snap.file, snap.readOnly)
      // 받는 동안 먼저 온 메시지(변경·reset·gone)를 이제 처리해요. 이미 반영된 순번은 receive 가 걸러요
      const early = this.early
      this.early = []
      for (const m of early) this.enqueue(() => this.receive(m))
    } catch (e) {
      if (this.destroyed || this.closing) return
      if (isPermanent(e)) return this.fail(e)
      this.setState('error')
      this.onError?.(e.message)
      this.retryLater(() => this.load())
    }
  }

  /** 받은 변경 중에 본문으로 저장되지 않은 것이 있으면 (고친 사람이 저장 전에 나갔어요) 내가 저장해요 */
  settle(readOnly) {
    if (!this.dirty || readOnly) return this.setState('saved')
    this.setState('dirty')
    this.scheduleSave(900)
  }

  retryLater(fn) {
    clearTimeout(this.retryTimer)
    if (this.closing || this.destroyed || this.failed) return
    this.retryTimer = setTimeout(() => this.enqueue(fn), 3000)
  }

  build(snap) {
    this.unbind()
    const model = this.editor.getModel()
    if (!model) return
    const sel = this.editor.getSelection() // 내용이 통째로 바뀌어도 커서는 그 자리 근처에 두려고
    const { doc, text } = docFrom(snap)
    this.doc = doc
    this.text = text
    this.rev = snap.rev
    this.seq = snap.seq
    this.savedSeq = snap.savedSeq
    this.outbox = []
    this.mine.clear()
    this.waiting.clear()
    this.offline = false
    this.applying++
    try {
      this.binding = new MonacoBinding(text, model, new Set([this.editor]), null)
      this.model = model
      if (sel) {
        const line = Math.min(sel.positionLineNumber, model.getLineCount())
        const column = Math.min(sel.positionColumn, model.getLineMaxColumn(line))
        this.editor.setPosition({ lineNumber: line, column })
      }
    } finally {
      this.applying--
    }
    this.undoManager = new Y.UndoManager(text, { trackedOrigins: new Set([this.binding]), captureTimeout: 400 })
    doc.on('update', this.onDocUpdate)
    this.savedText = snap.seq === snap.savedSeq ? text.toString() : null
  }

  unbind() {
    clearTimeout(this.sendTimer)
    this.unbindEditor()
    this.doc?.off('update', this.onDocUpdate)
    this.doc?.destroy()
    this.doc = null
  }

  /**
   * 편집기를 닫을 때. 부른 즉시 편집기와 떼어 놓고(그 뒤 편집기를 dispose 해도 돼요),
   * 남은 변경을 보내고 저장한 다음 정리해요.
   * 연결 문제로 못 보내면 이 PC 에 두고 연결될 때까지 뒤에서 다시 보내요. 창을 닫아도 다음에 열 때 다시 넣어요
   */
  async close() {
    if (this.closing || this.destroyed) return
    this.closing = true
    clearTimeout(this.sendTimer)
    clearTimeout(this.saveTimer)
    clearTimeout(this.gapTimer)
    clearTimeout(this.retryTimer)
    // 구독은 저장이 끝난 뒤에 끊어요. 먼저 끊으면 내 변경이 돌아오는 걸 못 받아서 저장이 매번 3초씩 기다려요
    this.onState = this.onError = this.onReady = this.onGone = this.onReset = this.onRemote = this.selection = null
    this.unbindEditor()
    // 다른 파일로 옮긴 직후 커밋·Pull 해도 이 파일 저장이 끝난 뒤에 하도록 기다릴 수 있게 둬요
    closingDocs.add(this)
    try {
      this.closed = this.finish()
      if (await this.closed) return this.dropDrafts()
      if (getLoginUser()?.id !== this.userId || this.failStatus === 404) return // 로그아웃했거나 지워진 파일이에요
      const left = this.onLeft
      left?.(!this.keepDraft() ? 'lost' : this.failed ? 'stuck' : 'kept', this.path?.())
      while (!this.failed) {
        await sleep(CLOSE_RETRY_MS)
        if (getLoginUser()?.id !== this.userId) return // 로그아웃했어요. 남의 이름으로 보내지 않아요
        this.closed = this.finish()
        if (await this.closed) {
          this.dropDrafts()
          left?.('sent', this.path?.())
          return
        }
      }
    } finally {
      closingDocs.delete(this)
      this.destroy() // 구독·상태 알림 해제도 여기서 해요
    }
  }

  /** 닫으면서 남은 것을 보내고 저장해요. 다 됐으면 true */
  async finish() {
    try {
      while (this.sending) await sleep(60)
      if (this.offline && !this.outbox.length) await this.enqueue(() => this.catchUp())
      await this.flush()
      return true
    } catch (e) {
      console.warn('[live] 닫으면서 저장하지 못했어요', e)
      return false
    }
  }

  unbindEditor() {
    // 편집기를 닫으면 y-monaco 가 스스로 정리해요 (두 번 정리하지 않게)
    if (this.binding && this.model && !this.model.isDisposed()) this.binding.destroy()
    this.undoManager?.destroy()
    this.binding = null
    this.undoManager = null
  }

  destroy() {
    this.destroyed = true
    unsentCode.delete(this.unsent)
    this.offAuth()
    clearTimeout(this.retryTimer)
    clearTimeout(this.saveTimer)
    clearTimeout(this.gapTimer)
    this.unsub?.()
    this.offStatus?.()
    this.unbind()
  }

  undo() { this.undoManager?.undo() }
  redo() { this.undoManager?.redo() }

  /** 받은 메시지는 하나씩 차례로 처리해요 */
  enqueue(fn) {
    this.queue = this.queue.then(() => (this.destroyed ? null : fn())).catch((e) => console.warn('[live]', e))
    return this.queue
  }

  // ── 내 변경 보내기 ────────────────────────────────────────

  onDocUpdate(update, origin) {
    if (origin === 'remote' || origin === 'seed') return
    this.outbox.push(update)
    this.setState('dirty')
    clearTimeout(this.sendTimer)
    this.scheduleSend(40)
    this.scheduleSave(900)
  }

  scheduleSend(ms) {
    if (this.closing || this.destroyed || this.failed) return
    this.sendTimer = setTimeout(() => this.sendOutbox(), ms)
  }

  async sendOutbox() {
    clearTimeout(this.sendTimer)
    if (this.failed) return // 다시 보내도 소용없는 오류로 멈췄어요 (파일을 다시 열면 새로 시작해요)
    if (!this.outbox.length || !this.doc || this.sending) {
      if (this.sending && this.outbox.length) this.scheduleSend(40)
      return
    }
    const merged = this.outbox.length === 1 ? this.outbox[0] : Y.mergeUpdates(this.outbox)
    this.outbox = []
    this.sendingUpdate = merged
    const rev = this.rev
    this.sending = true
    this.inflight++
    try {
      const cur = this.selection?.() || {}
      const r = await api(`/api/code/docs/${this.docId}/live`, {
        method: 'POST',
        body: JSON.stringify({ rev, data: toB64(merged), clientId: CLIENT_ID, line: cur.line, column: cur.column }),
      })
      if (rev === this.rev && r.seq > this.seq) this.mine.add(r.seq)
      this.offline = false
    } catch (e) {
      if (this.closing && (e.code === 'LIVE_STALE' || isPermanent(e))) {
        // 편집기가 없어서 다시 맞추지 못해요. 보내지 못한 것을 버리지 않고 멈춰요 (close 가 이 PC 에 둬요)
        this.outbox.unshift(merged)
        this.fail(e)
      } else if (e.code === 'LIVE_STALE') {
        this.enqueue(() => this.resync())
      } else if (e.status === 413) {
        // 한 번에 너무 큰 변경(큰 붙여넣기 등): 다시 보내도 계속 거절돼요. 이 변경은 빼고 서버 내용으로 다시 맞춰요
        this.enqueue(() => this.reload('한 번에 보내기에는 변경이 너무 커서 방금 넣은 내용을 되돌렸어요. 나눠서 붙여 넣어 주세요.'))
      } else if (isPermanent(e)) {
        if (rev === this.rev) this.outbox.unshift(merged)
        this.fail(e)
      } else {
        // 연결 문제: 다시 보낼 수 있게 되돌려 놓고 잠시 뒤 다시 보내요
        if (rev === this.rev) this.outbox.unshift(merged)
        this.offline = true
        this.setState('error')
        this.onError?.(e.message || '서버에 보내지 못했어요. 다시 시도할게요')
        this.scheduleSend(2000)
      }
    } finally {
      this.inflight--
      this.sending = false
      this.sendingUpdate = null
      if (this.outbox.length && !this.offline && !this.failed) this.scheduleSend(10)
    }
  }

  /** 서버 내용으로 처음부터 다시 맞춰요. 보내지 못한 내 변경은 버려요 (413 처럼 다시 보내도 소용없을 때) */
  async reload(message) {
    if (!this.doc || this.destroyed || this.closing) return
    try {
      const snap = await api(`/api/code/docs/${this.docId}/live`)
      if (this.destroyed || this.closing || !this.doc) return
      this.build(snap)
      this.setState('saved')
      this.onReset?.('dropped')
      this.onError?.(message)
    } catch (e) {
      if (isPermanent(e)) this.fail(e)
      else this.retryLater(() => this.reload(message))
    }
  }

  // ── 받은 메시지 ───────────────────────────────────────────

  async receive(m) {
    if (!this.doc) {
      if (!this.destroyed && !this.closing) this.early.push(m)
      return
    }
    if (m.type === 'y') {
      if (m.rev !== this.rev) return this.resync() // 모르는 세션: 서버가 새로 시작했어요
      if (m.seq <= this.seq) return // 이미 받은 것
      if (m.seq !== this.seq + 1) {
        // 앞의 것이 아직 안 왔어요: 잠깐 기다렸다가 그래도 비어 있으면 서버에서 받아요
        this.waiting.set(m.seq, m)
        clearTimeout(this.gapTimer)
        if (!this.closing) this.gapTimer = setTimeout(() => this.enqueue(() => this.catchUp()), 700)
        return
      }
      await this.applyMessage(m)
      // 기다리던 다음 것들
      while (this.waiting.has(this.seq + 1)) {
        const next = this.waiting.get(this.seq + 1)
        this.waiting.delete(this.seq + 1)
        await this.applyMessage(next)
      }
      if (!this.waiting.size) clearTimeout(this.gapTimer)
    } else if (m.type === 'saved') {
      if (m.rev !== this.rev) return
      // 저장된 내용의 변경이 아직 안 왔으면 먼저 받아요. 옛 글을 저장된 글로 기억하지 않게요
      if (m.seq > this.seq) {
        await this.catchUp()
        if (!this.doc || m.rev !== this.rev) return
      }
      this.savedSeq = Math.max(this.savedSeq, m.seq)
      if (!this.dirty) { this.savedText = this.text.toString(); this.setState('saved') }
    } else if (m.type === 'reset') {
      if (m.rev !== this.rev) return this.resync()
    } else if (m.type === 'gone') {
      this.onGone?.()
    }
  }

  async applyMessage(m) {
    if (m.big) {
      // 커서 정보만 왔어요: 내용은 서버에서 받아요
      return this.catchUp(m)
    }
    this.applyUpdate(m.seq, m.data)
    this.afterApply(m)
  }

  applyUpdate(seq, data) {
    this.applying++
    try { Y.applyUpdate(this.doc, fromB64(data), 'remote') } finally { this.applying-- }
    this.seq = seq
    this.mine.delete(seq)
  }

  afterApply(m) {
    if (m.clientId !== CLIENT_ID) {
      this.onRemote?.(m)
      this.scheduleSave(4000) // 고친 사람이 저장 못 하고 나가도 누군가 저장하게
    }
    // 보내는 중(inflight)인 내 변경이 있으면 정리하지 않아요. 아직 순번을 못 받은 변경이 정리본에 섞여요
    if (m.compact && !this.mine.size && !this.outbox.length && !this.inflight) this.compact()
    if (!this.dirty) this.setState('saved')
  }

  /** 빠진 변경을 서버에서 받아요 */
  async catchUp(trigger) {
    if (!this.doc) return
    let ups
    try {
      ups = await api(`/api/code/docs/${this.docId}/live/updates?rev=${encodeURIComponent(this.rev)}&after=${this.seq}`)
    } catch (e) {
      if (e.code === 'LIVE_STALE') return this.resync()
      if (isPermanent(e)) return this.fail(e)
      this.offline = true
      this.setState('error')
      this.retryLater(() => this.catchUp(trigger))
      return
    }
    if (!this.doc) return
    for (const u of ups) if (u.seq > this.seq) this.applyUpdate(u.seq, u.data)
    for (const k of [...this.waiting.keys()]) if (k <= this.seq) this.waiting.delete(k)
    // 따라잡은 뒤로 이어지는 기다리던 변경을 넣고, 그래도 빈 곳이 남으면 다시 기다렸다 받아요
    while (this.waiting.has(this.seq + 1)) {
      const next = this.waiting.get(this.seq + 1)
      this.waiting.delete(this.seq + 1)
      await this.applyMessage(next)
      if (!this.doc) return
    }
    clearTimeout(this.gapTimer)
    if (this.waiting.size && !this.closing) this.gapTimer = setTimeout(() => this.enqueue(() => this.catchUp()), 700)
    this.offline = false
    if (trigger) this.afterApply(trigger)
    else if (!this.dirty) this.setState('saved')
    else if (this.seq > this.savedSeq) this.scheduleSave(4000) // 놓친 사이에 고친 사람이 저장하지 못하고 나갔을 수 있어요
    if (this.outbox.length) this.sendOutbox()
  }

  // ── 저장 ──────────────────────────────────────────────────

  scheduleSave(ms) {
    clearTimeout(this.saveTimer)
    if (this.closing || this.destroyed || this.failed) return
    this.saveTimer = setTimeout(() => { this.save() }, ms)
  }

  /**
   * 지금 바로 저장 (보낸 변경이 순서대로 돌아온 걸 확인한 뒤).
   * 커밋·Pull 앞에서 불러요. 저장하지 못했으면 예외를 던져서, 저장 안 된 내용으로 커밋하거나 Pull 이 덮어쓰지 않게 해요
   */
  async flush() {
    if (!this.doc) return
    clearTimeout(this.saveTimer)
    await this.sendOutbox()
    const ok = await this.save(3000)
    if (!ok && this.doc) {
      throw Object.assign(new Error(this.failMessage || '열어 둔 파일을 아직 저장하지 못했어요. 연결을 확인하고 잠시 뒤 다시 해 주세요.'),
        { code: 'LIVE_UNSAVED' })
    }
  }

  /** 저장. 지금 내용까지 서버에 저장됐으면(저장할 게 없었어도) true, 아니면 false */
  async save(waitMs = 3000) {
    if (!this.doc || this.destroyed) return true
    if (this.failed) return false // 다시 보내도 소용없는 오류로 멈췄어요
    if (this.saving) {
      const ok = await this.saving
      if (!this.dirty) return ok
    }
    await this.sendOutbox()
    const start = Date.now()
    while ((this.inflight > 0 || this.mine.size > 0) && Date.now() - start < waitMs && !this.offline && !this.failed) {
      await sleep(60)
    }
    if (this.mine.size > 0 && !this.failed) await this.enqueue(() => this.catchUp())
    if (this.inflight > 0 || this.mine.size > 0 || this.offline || this.outbox.length || this.failed) {
      this.scheduleSave(1500)
      return false
    }
    if (this.seq <= this.savedSeq) { if (!this.dirty) this.setState('saved'); return true }
    const content = this.text.toString()
    const rev = this.rev
    const seq = this.seq
    this.setState('saving')
    this.saving = (async () => {
      try {
        await api(`/api/code/docs/${this.docId}/content`, {
          method: 'PUT', body: JSON.stringify({ rev, seq, content, clientId: CLIENT_ID }),
        })
        if (rev === this.rev) {
          this.savedSeq = Math.max(this.savedSeq, seq)
          this.savedText = content
        }
        this.setState(this.dirty ? 'dirty' : 'saved')
        return rev === this.rev
      } catch (e) {
        if (e.code === 'LIVE_STALE') {
          await this.enqueue(() => this.resync())
        } else if (isPermanent(e)) {
          this.fail(e)
        } else {
          this.setState('error')
          this.onError?.(e.message)
          this.scheduleSave(5000)
        }
        return false
      }
    })()
    try { return await this.saving } finally { this.saving = null }
  }

  /**
   * 다시 보내도 소용없는 오류(권한 없음·파일 없음·너무 큼 등): 재시도를 멈추고 알려요.
   * 보내지 못한 변경은 버리지 않고 남겨 둬요 (화면에 내용은 그대로 있어요)
   */
  fail(e) {
    if (this.failed) return
    this.failed = true
    this.failMessage = e.status === 413
      ? '한 번에 보내기에는 변경이 너무 커요. 내용을 나눠서 붙여 넣어 주세요.'
      : e.message || '이 파일을 더 고칠 수 없어요.'
    clearTimeout(this.sendTimer)
    clearTimeout(this.saveTimer)
    clearTimeout(this.retryTimer)
    // 더 쳐도 보낼 수 없으니 보기만 하게 바꿔요 (예: 편집 중에 보호 브랜치가 됐어요)
    if (!this.closing && this.binding) this.editor.updateOptions({ readOnly: true })
    this.failStatus = e.status
    this.setState('failed')
    this.onError?.(this.failMessage)
    if (e.status === 404) this.onGone?.()
  }

  async compact() {
    if (!this.doc) return
    try {
      await api(`/api/code/docs/${this.docId}/live/compact`, {
        method: 'POST',
        body: JSON.stringify({ rev: this.rev, seq: this.seq, data: toB64(Y.encodeStateAsUpdate(this.doc)) }),
      })
    } catch { /* 다음에 다시 */ }
  }

  // ── 다시 맞추기 (세션이 바뀌었거나 많이 놓쳤을 때) ──────────

  async resync() {
    if (!this.doc || this.destroyed) return
    if (this.closing) { // 편집기가 없어서 다시 맞추지 못해요. 남은 것이 있으면 close 가 이 PC 에 둬요
      if (this.dirty) this.fail(new Error('그사이 파일이 새로 바뀌었어요.'))
      return
    }
    clearTimeout(this.sendTimer)
    const hadLocalBefore = this.outbox.length > 0 || this.mine.size > 0 || this.offline || this.seq > this.savedSeq
    const savedText = this.savedText
    let snap
    try {
      snap = await api(`/api/code/docs/${this.docId}/live`)
    } catch (e) {
      if (isPermanent(e)) return this.fail(e)
      this.offline = true
      this.setState('error')
      this.onError?.(e.message)
      this.retryLater(() => this.resync())
      return
    }
    if (this.destroyed || this.closing || !this.doc) return
    if (snap.rev === this.rev) {
      // 같은 세션: 못 받은 변경을 받고, 서버에 없는 내 변경을 다시 보내요
      const server = docFrom(snap)
      this.applying++
      try { for (const u of snap.updates) Y.applyUpdate(this.doc, fromB64(u.data), 'remote') } finally { this.applying-- }
      this.seq = Math.max(this.seq, snap.seq)
      this.savedSeq = Math.max(this.savedSeq, snap.savedSeq)
      this.mine.clear()
      this.waiting.clear()
      this.offline = false
      const serverSv = Y.encodeStateVector(server.doc)
      const need = server.text.toString() !== this.text.toString()
        || svAhead(Y.decodeStateVector(Y.encodeStateVector(this.doc)), Y.decodeStateVector(serverSv))
      if (need) {
        this.outbox.push(Y.encodeStateAsUpdate(this.doc, serverSv))
        this.sendOutbox()
        this.scheduleSave(900)
      }
      server.doc.destroy()
      this.settle(snap.readOnly)
      return
    }
    // 세션이 새로 시작됐어요 (누가 GitHub 에서 불러왔거나 오래 비어 있었어요)
    // 받아 오는 동안 친 글자까지 포함해서 지금 내용을 기억해 둬요
    const localText = this.text.toString()
    const hadLocal = hadLocalBefore || this.outbox.length > 0 || localText !== savedText
    this.build(snap)
    const now = this.text.toString()
    let kept = false
    if (hadLocal && savedText != null && now === savedText && localText !== now) {
      // 서버 내용이 내가 마지막으로 저장한 그대로예요: 그 뒤에 친 내용을 다시 넣어요
      this.replaceText(localText)
      kept = true
    }
    this.settle(snap.readOnly)
    this.onReset?.(kept ? 'kept' : hadLocal && localText !== now ? 'dropped' : 'reset')
  }

  /** 앞뒤 같은 부분은 두고 가운데만 바꿔요 (평소 입력처럼 전달·되돌리기 돼요) */
  replaceText(target) {
    const model = this.editor.getModel()
    if (!model) return
    const cur = model.getValue()
    let a = 0
    while (a < cur.length && a < target.length && cur[a] === target[a]) a++
    let b = 0
    while (b < cur.length - a && b < target.length - a && cur[cur.length - 1 - b] === target[target.length - 1 - b]) b++
    const start = model.getPositionAt(a)
    const end = model.getPositionAt(cur.length - b)
    model.pushEditOperations([], [{
      range: { startLineNumber: start.lineNumber, startColumn: start.column, endLineNumber: end.lineNumber, endColumn: end.column },
      text: target.slice(a, target.length - b),
    }], () => null)
  }
}
