import { useRef, useState } from 'react'
import { api } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { formatTime, relativeTime } from './taskCommon.js'
import { useUnsaved } from '../../unsaved.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'

const EMOJIS = ['👍', '❤️', '🎉', '😄', '👀', '✅']

/**
 * 본문에서 "@이름" 으로 부른 팀원 id. 긴 이름부터 맞추고, 맞춘 부분은 지워서
 * "@김민수" 가 "@김민" 이라는 팀원까지 부르지 않게 해요
 */
function mentionIdsOf(body, members, myId) {
  const ids = new Set()
  let rest = body
  ;[...members].sort((a, b) => b.name.length - a.name.length).forEach((m) => {
    const tag = `@${m.name}`
    if (!m.name || !rest.includes(tag)) return
    rest = rest.split(tag).join(' ')
    if (String(m.userId) !== String(myId)) ids.add(m.userId)
  })
  return [...ids]
}

/** "@이름" 부분을 강조해서 보여 줘요 */
function CommentBody({ body, mentions }) {
  if (!mentions?.length) return <p className="tdp-comment-body">{body}</p>
  const names = mentions.map((m) => `@${m.name}`).sort((a, b) => b.length - a.length)
  const parts = []
  let rest = body
  while (rest) {
    let best = -1
    let hit = null
    for (const n of names) {
      const i = rest.indexOf(n)
      if (i >= 0 && (best < 0 || i < best)) {
        best = i
        hit = n
      }
    }
    if (best < 0) {
      parts.push(rest)
      break
    }
    if (best > 0) parts.push(rest.slice(0, best))
    parts.push(<span key={parts.length} className="tdp-mention">{hit}</span>)
    rest = rest.slice(best + hit.length)
  }
  return <p className="tdp-comment-body">{parts}</p>
}

/**
 * 댓글 쓰기 칸. "@" 를 치면 팀원 목록이 떠서 고를 수 있어요.
 * 보낼 때 본문의 "@이름" 으로 부른 사람을 찾아 멘션 알림을 보내요
 */
export function CommentComposer({ members, meId, initial = '', submitLabel = '댓글 달기', onSubmit, onCancel, autoFocus }) {
  const [body, setBody] = useState(initial)
  const [busy, setBusy] = useState(false)
  const [query, setQuery] = useState(null) // "@" 뒤에 친 글자 (없으면 목록 안 보임)
  const ref = useRef(null)
  useUnsaved(body.trim() !== initial.trim())

  const onChange = (e) => {
    setBody(e.target.value)
    const before = e.target.value.slice(0, e.target.selectionStart)
    const m = before.match(/@([^\s@]*)$/)
    setQuery(m ? m[1] : null)
  }

  const pick = (member) => {
    const el = ref.current
    const caret = el.selectionStart
    const before = body.slice(0, caret).replace(/@([^\s@]*)$/, `@${member.name} `)
    const next = before + body.slice(caret)
    setBody(next)
    setQuery(null)
    requestAnimationFrame(() => {
      el.focus()
      el.setSelectionRange(before.length, before.length)
    })
  }

  const candidates = query === null ? [] : members
    .filter((m) => String(m.userId) !== String(meId) && m.name.includes(query))
    .slice(0, 6)

  const submit = async (e) => {
    e?.preventDefault()
    if (!body.trim() || busy) return
    setBusy(true)
    const ok = await onSubmit({ body: body.trim(), mentionUserIds: mentionIdsOf(body, members, meId) })
    setBusy(false)
    if (ok && !onCancel) setBody('')
  }

  return (
    <form className="tdp-composer" onSubmit={submit}>
      <label className="sr-only" htmlFor="comment-body">댓글</label>
      <textarea
        id="comment-body"
        ref={ref}
        rows={2}
        maxLength={5000}
        value={body}
        autoFocus={autoFocus}
        onChange={onChange}
        onKeyDown={(e) => {
          // 한글을 조합하는 중의 Enter 는 글자를 끝내는 것이라 고르기·보내기로 받지 않아요
          if (e.nativeEvent.isComposing || e.keyCode === 229) return
          if (candidates.length && (e.key === 'Enter' || e.key === 'Tab')) {
            e.preventDefault()
            pick(candidates[0])
          } else if (e.key === 'Escape' && query !== null) {
            // 이름 목록만 닫아요. 상세 창까지 닫히지 않게
            e.preventDefault()
            e.stopPropagation()
            setQuery(null)
          } else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
            submit()
          }
        }}
        placeholder="댓글 입력, @로 팀원 부르기"
      />
      {candidates.length > 0 && (
        <ul className="tdp-mention-list" role="listbox" aria-label="부를 팀원">
          {candidates.map((m) => (
            <li key={m.userId}>
              <button type="button" onMouseDown={(e) => { e.preventDefault(); pick(m) }}>
                <span className="tb-assignee"><Avatar user={{ id: m.userId, name: m.name }} size="sm" /></span> {m.name}
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="row tdp-composer-actions">
        {onCancel && <button type="button" className="btn btn-secondary btn-sm" onClick={onCancel}>취소</button>}
        <button type="submit" className="btn btn-primary btn-sm" disabled={busy || !body.trim()}>
          {busy ? '보내는 중…' : submitLabel}
        </button>
      </div>
    </form>
  )
}

/** 댓글 하나: 본문, 반응, 고치기·지우기 */
export function CommentItem({ teamId, taskId, comment, me, members, onComments }) {
  const [editing, setEditing] = useState(false)
  const [picking, setPicking] = useState(false)
  const [error, setError] = useState('')
  const dialog = useAsk()
  const base = `/api/teams/${teamId}/tasks/${taskId}/comments/${comment.id}`
  const mine = String(comment.authorId) === String(me.userId)

  // 반응을 빠르게 여러 번 누르면 응답 순서가 바뀔 수 있어요. 마지막 요청의 응답만 써요
  const seq = useRef(0)
  const run = async (request) => {
    const mine = ++seq.current
    setError('')
    try {
      const list = await request()
      if (mine === seq.current) onComments(list)
      return true
    } catch (e) {
      if (mine === seq.current) setError(e.message)
      return false
    }
  }

  const removeComment = async () => {
    const ok = await dialog.confirm({
      title: '댓글을 지울까요?',
      confirmText: '삭제',
      danger: true,
    })
    if (ok) run(() => api(base, { method: 'DELETE' }))
  }
  const react = (emoji) => run(() => api(`${base}/reactions`, { method: 'POST', body: JSON.stringify({ emoji }) }))

  if (comment.deleted) {
    return (
      <div className="tdp-comment is-deleted">
        <span className="muted small">삭제된 댓글이에요 · {relativeTime(comment.createdAt)}</span>
      </div>
    )
  }

  return (
    <div className="tdp-comment" ref={menuScope(() => ({
      title: `${comment.authorName ?? '알 수 없음'}의 댓글`,
      items: [
        mine && !editing && { key: 'cm-edit', label: '댓글 수정', icon: 'edit', onSelect: () => setEditing(true) },
        ...EMOJIS.slice(0, 3).map((emoji) => ({ key: `cm-${emoji}`, label: `${emoji} 반응`, icon: 'smile', onSelect: () => react(emoji) })),
        { key: 'cm-more', label: '다른 반응 고르기', icon: 'more', onSelect: () => setPicking(true) },
        { divider: true },
        (mine || me.canManage) && !editing && { key: 'cm-del', label: '댓글 삭제', icon: 'trash', danger: true, onSelect: removeComment },
      ],
    }))}>
      <div className="tdp-comment-head">
        <strong>{comment.authorName ?? '알 수 없음'}</strong>
        <time className="muted small" dateTime={comment.createdAt} title={formatTime(comment.createdAt)}>
          {relativeTime(comment.createdAt)}{comment.updatedAt ? ' · 수정됨' : ''}
        </time>
        <span className="grow" />
        {mine && !editing && (
          <button type="button" className="link-button small" onClick={() => setEditing(true)}>수정</button>
        )}
        {(mine || me.canManage) && !editing && (
          <button
            type="button"
            className="link-button small bad"
            onClick={removeComment}
          >
            삭제
          </button>
        )}
      </div>
      {editing ? (
        <CommentComposer
          members={members}
          meId={me.userId}
          initial={comment.body}
          submitLabel="저장"
          autoFocus
          onCancel={() => setEditing(false)}
          onSubmit={async (payload) => {
            const ok = await run(() => api(base, { method: 'PATCH', body: JSON.stringify(payload) }))
            if (ok) setEditing(false)
            return ok
          }}
        />
      ) : (
        <CommentBody body={comment.body} mentions={comment.mentions} />
      )}
      <div className="tdp-reactions">
        {comment.reactions.map((r) => (
          <button
            key={r.emoji}
            type="button"
            className={`tdp-reaction${r.mine ? ' is-mine' : ''}`}
            title={r.names.join(', ')}
            onClick={() => run(() => api(`${base}/reactions`, { method: 'POST', body: JSON.stringify({ emoji: r.emoji }) }))}
          >
            {r.emoji} <span className="num">{r.count}</span>
          </button>
        ))}
        <span className="tdp-react-add">
          <button type="button" className="tdp-reaction is-add" aria-label="반응 달기" title="반응 달기" onClick={() => setPicking((v) => !v)}>
            <Icon name="smile" size={13} />
          </button>
          {picking && (
            <span className="tdp-emoji-pop" role="menu">
              {EMOJIS.map((e) => (
                <button
                  key={e}
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    setPicking(false)
                    run(() => api(`${base}/reactions`, { method: 'POST', body: JSON.stringify({ emoji: e }) }))
                  }}
                >
                  {e}
                </button>
              ))}
            </span>
          )}
        </span>
      </div>
      {error && <p className="hint bad">{error}</p>}
      {dialog.node}
    </div>
  )
}

/** 새 댓글 쓰기 → 바뀐 댓글 목록을 onComments 로 넘겨요. 실패하면 onError 로 문구를 넘겨요 */
export function commentPoster(teamId, taskId, onComments, onError) {
  return async (payload) => {
    try {
      onComments(await api(`/api/teams/${teamId}/tasks/${taskId}/comments`, {
        method: 'POST',
        body: JSON.stringify(payload),
      }))
      onError('')
      return true
    } catch (e) {
      onError(e.message)
      return false
    }
  }
}
