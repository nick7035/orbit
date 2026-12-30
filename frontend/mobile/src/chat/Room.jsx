import { useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react'
import { Link } from 'react-router-dom'
import Attach from '../camera/Attach.jsx'
import { copyToClipboard } from '../../../src/components/ContextMenu.jsx'
import MobileText from '../shell/MobileText.jsx'
import { del, patch, post } from '../../../src/api.js'
import Avatar from '../../../src/components/Avatar.jsx'
import FileTypeIcon from '../../../src/components/FileTypeIcon.jsx'
import Icon from '../../../src/components/Icon.jsx'
import Modal from '../../../src/components/Modal.jsx'
import { canDeleteMessage, deletedText } from '../../../src/features/chat/chatRules.js'
import VoteCard from '../../../src/features/vote/VoteCard.jsx'
import CreateVoteDialog from '../../../src/features/vote/CreateVoteDialog.jsx'
import { formatBytes, formatDay, formatTime, sameDay } from '../../../src/format.js'
import { sendOnce } from '../../../src/sendOnce.js'
import { addMention, broadcast, follows, mentionQuery, movePicks, preview, showsTime, unreadCount } from '../lib/rules.js'
import useHold from '../shell/useHold.js'
import { draftKey, readDraft, sendDraft, watchDrafts, writeDraft } from './drafts.js'
import { Failure, Header, useMobile } from '../shell/navigation.jsx'
import useRoom, { useExitRoom } from './useRoom.js'

export default function Room({ roomId }) {
  const { chat } = useMobile()
  const room = chat.rooms.find(r => r.id === roomId)
  const exit = useExitRoom()
  useEffect(() => {
    if (chat.loaded && !room) exit()
  }, [chat.loaded, room, exit])
  if (!room) return chat.error ? <Failure error={chat.error} retry={chat.reload} /> : <p>방을 찾고 있어요…</p>
  return <Thread key={room.id} room={room} />
}

function Thread({ room }) {
  const { user, team, chat, sheet, close } = useMobile()
  const history = useRoom(room.id)
  const { members, messages, reads, update, bottom } = history
  const key = draftKey(user.id, room.id)
  const { reply } = useSyncExternalStore(watchDrafts, () => readDraft(key))
  const setReply = message => writeDraft(key, { reply: message })
  // 답장을 쓰는 중에 원글이 지워지면 답장을 풀어요.
  const replyGone = !!reply && messages.some(m => m.id === reply.id && m.deleted)
  useEffect(() => {
    if (replyGone) setReply(null)
  }, [replyGone])
  const shown = messages.filter(m => !chat.hidden.has(m.id))
  const added = message => {
    bottom.current = true
    update(list => broadcast(list, { event: 'MESSAGE_CREATED', message }))
    // 다시 받기에 실패한 채면 "다시 시도" 를 지우는 대신 다시 받아야 읽음이 가요.
    if (history.progress.ready) history.clearError()
    else history.refresh()
  }
  // 파일과 투표를 보냈을 때. 글은 sendDraft 가 답장까지 비워요.
  const sent = message => {
    added(message)
    setReply(null)
  }
  const selected = shown.find(m => m.id === sheet?.data)
  useEffect(() => {
    if (['message', 'edit', 'delete'].includes(sheet?.name) &&
      (!selected || (selected.deleted && sheet.name !== 'message'))) close()
  }, [selected, sheet])
  return <>
    <Header back={`/m/t/${team.id}/chat`} title={room.name} sub={members && `${members.length}명`} />
    <Failure error={history.error} retry={history.refresh} />
    <main className="m-log" ref={history.log} onScroll={history.scroll}>
      {history.more && <button className="m-plain" onClick={history.older}>{history.stuck ? '이전 대화 다시 불러오기' : '이전 대화 보기'}</button>}
      {shown.map((m, i) => <div key={m.id} id={`m-msg-${m.id}`}>
        {(!i || !sameDay(shown[i - 1].createdAt, m.createdAt)) && <div className="m-date">{formatDay(m.createdAt)}</div>}
        <Bubble m={m} next={follows(shown[i - 1], m)} timed={showsTime(m, shown[i + 1])} update={update} count={unreadCount(m, user.id, members, reads)} />
      </div>)}
    </main>
    <Composer {...{ room, draft: key, sent: added, members, handle: history.handle }} />
    {sheet?.name === 'attach' && <Attach room={room} destination={room.name}
      onUnavailable={history.handle} done={m => { sent(m); close() }} />}
    {sheet?.name === 'vote' && <CreateVoteDialog roomId={room.id} travel={team.template === 'TRAVEL'} onClose={close} onCreated={sent} />}
    {selected && <Actions key={sheet.name} m={selected} {...{ update, setReply }} />}
  </>
}

const replyTo = (m, me) => (m.sender?.id === me ? '나' : m.sender?.name ?? '알림') + '에게 답장'

function Bubble({ m, next, timed, count, update }) {
  const { user, team, open, confirm } = useMobile()
  const mine = m.sender?.id === user.id
  const hold = useHold()
  const file = m.type === 'FILE' && m.file
  const vote = !m.deleted && m.type === 'VOTE' && m.vote
  const unread = !m.deleted && count > 0
  return <div className={'m-message' + (mine ? ' m-mine' : '') + (next ? ' is-next' : '')}>
    {!mine && m.sender && !next && <Avatar user={m.sender} />}
    <div className="m-body" {...hold(() => open('message', m.id))}>
      {!mine && !next && <small>{m.sender?.name ?? '알림'}</small>}
      <div className={vote ? 'm-said is-card' : 'm-said'}>
      {m.deleted ? <div className="m-bubble is-gone">{deletedText(m, team.template === 'TRAVEL')}</div>
        : vote ? <VoteCard vote={vote} meId={user.id} myRole={team.myRole}
          confirmClose={confirm} onUpdated={vote => update(list => list.map(x => x.id === m.id ? { ...x, vote } : x))} />
        : <div className="m-bubble">
          {m.reply && <button className="m-plain m-quote" onClick={() =>
            document.getElementById(`m-msg-${m.reply.id}`)?.scrollIntoView({ block: 'center' })}>
            <b className="m-cut">{replyTo(m.reply, user.id)}</b><span className="m-cut">{preview(m.reply)}</span>
          </button>}
          {file ? file.deleted ? <s>{file.name}</s> :
            <Link className="m-file" to={`/m/t/${team.id}/files/${file.id}`}>
              <FileTypeIcon name={file.name} size={40} />
              <span><b>{file.name}</b><small>{formatBytes(file.sizeBytes)}</small></span>
            </Link>
            : <MobileText text={m.content || '웹 화면에서 볼 수 있어요'} mentions={m.mentions} />}
        </div>}
        {(timed || unread) && <time>
          {unread && <b aria-label={`안 읽은 사람 ${count}명`}>{count}</b>}{timed && <span>{formatTime(m.createdAt)}</span>}
        </time>}
      </div>
      <button className="m-plain m-msg-menu" aria-label="메시지 메뉴" aria-haspopup="dialog" onClick={() => open('message', m.id)}><Icon name="more" size={18} /></button>
    </div>
  </div>
}

function Actions({ m, update, setReply }) {
  const { user, team, chat, sheet, open, close, fail } = useMobile()
  const [value, setValue] = useState(m.content ?? '')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const locked = useRef(false)
  async function run(fn) {
    if (locked.current) return
    locked.current = true
    setBusy(true)
    try {
      await fn()
      close()
    } catch (e) {
      if (!fail(e)) setError(e.message)
    } finally {
      locked.current = false
      setBusy(false)
    }
  }
  const path = `/api/messages/${m.id}`
  const edit = !m.deleted && m.type === 'TEXT' && m.sender?.id === user.id
  const remove = !m.deleted && canDeleteMessage(m, user.id, team.myRole)
  return <Modal title="메시지" onClose={close}>
    {error && <p className="m-error">{error}</p>}
    {sheet.name === 'message' && <>
      {!m.deleted && ['TEXT', 'FILE', 'VOTE'].includes(m.type) &&
        <button className="secondary" onClick={() => { setReply(m); close() }}>답장</button>}
      {!m.deleted && m.type === 'TEXT' && m.content &&
        <button className="secondary" disabled={busy} onClick={() => run(async () => {
          if (!await copyToClipboard(m.content).catch(() => false)) throw new Error('복사할 수 없어요')
        })}>복사</button>}
      {edit && <button className="secondary" onClick={() => open('edit', m.id)}>고치기</button>}
      {remove && <button className="danger" onClick={() => open('delete', m.id)}>지우기</button>}
      <button className="secondary" onClick={() => { chat.hide(m.id); close() }}>나에게서만 지우기</button>
    </>}
    {sheet.name === 'edit' && edit && <>
      <textarea aria-label="글 고치기" value={value} onChange={e => setValue(e.target.value)} />
      <button disabled={!value.trim() || busy} onClick={() => run(async () => {
        const message = await patch(path, { content: value.trim() })
        update(list => broadcast(list, { event: 'MESSAGE_UPDATED', message }))
      })}>저장하기</button>
    </>}
    {sheet.name === 'delete' && remove && <>
      모두에게서 지울까요?
      <button className="danger" disabled={busy} onClick={() => run(async () => {
        await del(path)
        const deletedByRole = m.sender?.id === user.id ? null : team.myRole
        const message = { ...m, deleted: true, content: null, vote: null, deletedByRole }
        update(list => broadcast(list, { event: 'MESSAGE_DELETED', message }))
      })}>지우기</button>
    </>}
  </Modal>
}

function Composer({ room, draft, sent, members, handle }) {
  const { user, open } = useMobile()
  const { text, picked, reply, error, sending } = useSyncExternalStore(watchDrafts, () => readDraft(draft))
  const [query, setQuery] = useState(null)
  const input = useRef()
  const caret = useRef(null)
  useLayoutEffect(() => {
    if (caret.current == null) return
    input.current.focus()
    input.current.setSelectionRange(caret.current, caret.current)
    caret.current = null
  }, [text, query])
  // 커서 앞의 글자로 부를 사람을 찾아요. 커서를 옮기면 닫히거나 바뀌어요.
  const search = ({ value, selectionStart }) => setQuery(mentionQuery(value, selectionStart))
  // 커서 손잡이를 끌면 크롬은 selectionchange 를 입력칸에서 보내서 onSelect 로는 못 들어요.
  useEffect(() => {
    const moved = () => {
      if (document.activeElement === input.current) search(input.current)
    }
    document.addEventListener('selectionchange', moved)
    return () => document.removeEventListener('selectionchange', moved)
  }, [])
  function change(e) {
    const { value, selectionStart } = e.target
    writeDraft(draft, { text: value, picked: movePicks(picked, text, value, selectionStart) })
    search(e.target)
  }
  function mention(u) {
    const added = addMention(text, picked, u, input.current.selectionStart)
    setQuery(null)
    if (!added) return
    writeDraft(draft, { text: added.text, picked: added.picked })
    caret.current = added.caret
  }
  async function send() {
    if (!text.trim() || sending) return
    setQuery(null)
    try {
      const message = await sendDraft(draft, body => sendOnce('room:' + room.id, body,
        b => post(`/api/rooms/${room.id}/messages`, b)))
      if (message) sent(message)
    } catch (e) {
      // 안내는 입력칸 위에 떠요. 방이나 팀에서 나가야 할 때만 handle 에 넘겨요(로그인 끊김은 api 가 처리해요).
      if ([403, 404].includes(e.status) || ['NOT_TEAM_MEMBER', 'TEAM_NOT_FOUND'].includes(e.code)) handle(e)
    }
  }
  return <footer className="m-input">
    {reply && <div className="m-replying">
      <span className="m-grow"><b className="m-cut">{replyTo(reply, user.id)}</b><small className="m-cut">{preview(reply)}</small></span>
      <button className="m-plain" aria-label="답장 취소" onClick={() => writeDraft(draft, { reply: null })}><Icon name="close" size={18} /></button>
    </div>}
    {query !== null && <div className="m-mentions">{members?.filter(u => u.id !== user.id && u.name.toLowerCase().includes(query.toLowerCase()))
      .map(u => <button key={u.id} className="m-plain" onClick={() => mention(u)}>@{u.name}</button>)}</div>}
    {error && <p className="m-error" role="alert">{error}</p>}
    <div className="m-compose">
      <button className="m-plain" aria-label="파일 또는 투표 붙이기" onClick={() => open('attach')}><Icon name="plus" /></button>
      <textarea ref={input} rows={1} placeholder="메시지" aria-label="메시지 입력" value={text} onChange={change} />
      <button className="m-plain m-send" disabled={sending || !text.trim()} aria-label="보내기" onPointerDown={e => e.preventDefault()} onClick={send}><Icon name="send" /></button>
    </div>
  </footer>
}
