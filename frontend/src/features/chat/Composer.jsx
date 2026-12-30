import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import Avatar from '../../components/Avatar.jsx'
import { useTypingNotifier } from './typing.js'
import { isComposingKey } from '../../ime.js'

/**
 * 메시지 입력창. @ 를 치면 팀원 목록이 떠요.
 * Enter 보내기, Shift+Enter 줄바꿈.
 * onSend({ content, mentionUserIds }) 는 Promise 를 돌려줘요 (실패하면 입력 내용을 그대로 둬요)
 * 쓰던 글은 방마다 따로 둬요: drafts = { [roomId]: { text, picked } } 를 부르는 쪽이 들고 있어요
 */
const EMPTY_DRAFT = { text: '', picked: [] }

export default function Composer({ roomId, drafts, setDrafts, members, meId, disabled, onSend, onCreateVote, roomName, privateRoom = false, uploads = [], onAttach, onCancelUpload, onRetryUpload, mention, replyTo = null, onCancelReply }) {
  const fileRef = useRef(null)
  const { text, picked } = drafts[roomId] ?? EMPTY_DRAFT // picked: 고른 멘션 [{id, name}]
  const setDraft = (rid, change) => setDrafts((all) => {
    const cur = all[rid] ?? EMPTY_DRAFT
    return { ...all, [rid]: { ...cur, ...change(cur) } }
  })
  const setText = (v) => setDraft(roomId, (d) => ({ text: typeof v === 'function' ? v(d.text) : v }))
  const setPicked = (fn) => setDraft(roomId, (d) => ({ picked: fn(d.picked) }))

  // 다른 화면에서 사람을 우클릭 → "팀 대화에서 @부르기" (mention: { name, key })
  const appliedMention = useRef(null)
  useEffect(() => {
    if (!mention?.name || !roomId) return // 방이 정해진 뒤에 넣어요
    const applied = appliedMention.current
    // 넣은 뒤 다른 방으로 옮겼으면 그 방에는 붙이지 않아요
    if (applied?.key === mention.key && applied.room !== roomId) return
    if (applied?.key !== mention.key) {
      appliedMention.current = { key: mention.key, room: roomId }
      setText((t) => (t.includes(`@${mention.name} `) ? t : `${t && !t.endsWith(' ') ? `${t} ` : t}@${mention.name} `))
      requestAnimationFrame(() => {
        const el = ref.current
        if (!el) return
        el.focus()
        el.setSelectionRange(el.value.length, el.value.length)
      })
    }
    // 팀원 목록이 늦게 오면 그때 멘션으로 이어요
    const m = members.find((u) => u.name === mention.name)
    if (m) setPicked((p) => (p.some((x) => x.id === m.id) ? p : [...p, { id: m.id, name: m.name }]))
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mention?.key, members.length, roomId])
  const [query, setQuery] = useState(null) // @ 뒤에 친 글자. null 이면 자동완성 닫힘
  const [active, setActive] = useState(0)
  const [sendingRooms, setSendingRooms] = useState(() => new Set())
  const sending = sendingRooms.has(roomId)
  useEffect(() => { setQuery(null) }, [roomId])
  const ref = useRef(null)
  const caret = useRef(null) // 멘션을 넣은 뒤 커서를 둘 위치 (화면이 바뀐 직후에 적용)
  const notifyTyping = useTypingNotifier(disabled ? null : roomId) // 방 사람들에게 "입력 중" 알리기

  useLayoutEffect(() => {
    if (caret.current != null && ref.current) {
      ref.current.focus()
      ref.current.setSelectionRange(caret.current, caret.current)
      caret.current = null
    }
  }, [text])

  const candidates = useMemo(() => {
    if (query == null) return []
    const q = query.toLowerCase()
    return members.filter((m) => String(m.id) !== String(meId) && m.name.toLowerCase().includes(q)).slice(0, 6)
  }, [query, members, meId])

  const updateQuery = (value, pos) => {
    const before = value.slice(0, pos)
    const m = before.match(/(^|\s)@([^\s@]{0,20})$/)
    setQuery(m ? m[2] : null)
    setActive(0)
  }

  const insertMention = (user) => {
    const el = ref.current
    const pos = el.selectionStart
    const before = text.slice(0, pos).replace(/@([^\s@]{0,20})$/, `@${user.name} `)
    const next = before + text.slice(pos)
    setText(next)
    setPicked((p) => (p.some((x) => x.id === user.id) ? p : [...p, user]))
    setQuery(null)
    caret.current = before.length
  }

  const send = async () => {
    const content = text.trim()
    if (!content || sending) return
    // 글에 아직 남아 있는 멘션만 보내요 (지웠으면 빼요)
    const mentionUserIds = picked.filter((u) => content.includes(`@${u.name}`)).map((u) => u.id)
    const rid = roomId
    const sentText = text
    const mark = (on) => setSendingRooms((s) => {
      const n = new Set(s)
      if (on) n.add(rid)
      else n.delete(rid)
      return n
    })
    mark(true)
    notifyTyping('') // 보냈으니 "입력 중"은 바로 꺼요
    try {
      await onSend({ content, mentionUserIds })
      // 보낸 글만 지워요. 보내는 동안 이어서 친 글은 남겨요
      setDraft(rid, (d) => {
        if (d.text === sentText) return EMPTY_DRAFT
        return d.text.startsWith(sentText) ? { text: d.text.slice(sentText.length).replace(/^\s+/, '') } : {}
      })
    } catch {
      // 실패 이유는 부르는 쪽이 보여 줘요. 글은 그대로 둬요
    } finally {
      mark(false)
      ref.current?.focus()
    }
  }

  const onKeyDown = (e) => {
    if (isComposingKey(e)) return // 한글 조합 중의 키는 입력기에 맡겨요
    if (candidates.length) {
      if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => (a + 1) % candidates.length); return }
      if (e.key === 'ArrowUp') { e.preventDefault(); setActive((a) => (a - 1 + candidates.length) % candidates.length); return }
      // 후보가 줄어 active 가 끝을 넘었을 수 있어요
      if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); insertMention(candidates[Math.min(active, candidates.length - 1)]); return }
      if (e.key === 'Escape') { setQuery(null); return }
    }
    if (e.key === 'Escape' && replyTo) { e.preventDefault(); onCancelReply?.(); return }
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      send()
    }
  }

  return (
    <div className="composer-wrap">
      {candidates.length > 0 && (
        <ul className="mention-pop" role="listbox" aria-label="멘션할 팀원">
          {candidates.map((u, i) => (
            <li key={u.id} role="option" aria-selected={i === active}>
              <button type="button" className={i === active ? 'on' : ''}
                onMouseDown={(e) => { e.preventDefault(); insertMention(u) }}>
                <Avatar user={u} size="sm" /> {u.name}
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="composer">
        {uploads.length > 0 && (
          <ul className="composer-uploads" aria-label="올리는 중인 파일" aria-live="polite">
            {uploads.map((u) => (
              <li key={u.key} className={`up-pill${u.error ? ' is-error' : ''}`} title={u.error || u.name}>
                <span className="up-ring" style={{ '--p': `${Math.round((u.progress ?? 0) * 360)}deg` }} aria-hidden="true">
                  <Icon name={u.error ? 'alert' : u.progress >= 1 ? 'check' : 'upload'} size={12} />
                </span>
                <span className="up-name">{u.name}</span>
                <span className="up-meta num">{u.error ? `실패 · ${u.error}` : u.progress >= 1 ? '올리는 중…' : `${Math.round((u.progress ?? 0) * 100)}%`}</span>
                {u.error && u.retryable && u.file && onRetryUpload && (
                  <button type="button" className="up-retry" onClick={() => onRetryUpload(u)}>다시</button>
                )}
                <button type="button" className="up-cancel" aria-label={u.error ? `${u.name} 실패 알림 닫기` : `${u.name} 올리기 취소`}
                  onClick={() => onCancelUpload?.(u)}>
                  <Icon name="close" size={11} />
                </button>
              </li>
            ))}
          </ul>
        )}
        {replyTo && (
          <div className="composer-reply" role="status">
            <Icon name="reply" size={14} />
            <span className="composer-reply-body">
              <b>{replyTo.sender?.name ?? '알림'}에게 답장</b>
              <span className="composer-reply-text">{replyTo.type === 'FILE' ? `파일 · ${replyTo.file?.name ?? replyTo.content ?? ''}` : replyTo.type === 'VOTE' ? `투표 · ${replyTo.vote?.title ?? replyTo.content ?? ''}` : replyTo.content}</span>
            </span>
            <button type="button" className="icon-btn" aria-label="답장 취소" title="답장 취소 (Esc)" onClick={onCancelReply}>
              <Icon name="close" size={13} />
            </button>
          </div>
        )}
        <label htmlFor="chat-input" className="sr-only">메시지 입력</label>
        <textarea id="chat-input" ref={ref} rows={1} value={text} disabled={disabled}
          placeholder={`${roomName ? `${roomName}에 ` : ''}메시지 보내기 · @ 로 ${privateRoom ? '멤버' : '팀원'} 부르기`}
          onChange={(e) => { setText(e.target.value); updateQuery(e.target.value, e.target.selectionStart); notifyTyping(e.target.value) }}
          onClick={(e) => updateQuery(text, e.target.selectionStart)}
          onKeyDown={onKeyDown}
          onPaste={(e) => {
            const files = e.clipboardData?.files
            if (files?.length && onAttach) { e.preventDefault(); onAttach(files) }
          }} />
        <div className="composer-bar">
          <input ref={fileRef} type="file" multiple hidden onChange={(e) => { onAttach?.(e.target.files); e.target.value = '' }} />
          <button type="button" className="btn btn-ghost composer-attach" onClick={() => fileRef.current?.click()} disabled={disabled || !onAttach}
            title="파일 올리기 (끌어다 놓거나 붙여넣어도 돼요)">
            <Icon name="clip" /> 파일
          </button>
          <button type="button" className="btn btn-ghost" onClick={onCreateVote} disabled={disabled}>
            <Icon name="vote" /> 투표
          </button>
          <span style={{ flex: 1 }} />
          <span className="muted composer-hint">Enter 보내기 · Shift+Enter 줄바꿈</span>
          <button type="button" className="btn btn-dark composer-send" aria-label="보내기" onClick={send}
            disabled={disabled || sending || !text.trim()}>
            <Icon name="send" />
          </button>
        </div>
      </div>
    </div>
  )
}
