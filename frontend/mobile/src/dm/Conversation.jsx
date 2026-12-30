import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import Attach from '../camera/Attach.jsx'
import { copyToClipboard } from '../../../src/components/ContextMenu.jsx'
import MobileText from '../shell/MobileText.jsx'
import { get, post } from '../../../src/api.js'
import FileTypeIcon from '../../../src/components/FileTypeIcon.jsx'
import Icon from '../../../src/components/Icon.jsx'
import Modal from '../../../src/components/Modal.jsx'
import { formatBytes, formatDay, formatTime, sameDay } from '../../../src/format.js'
import {
  dmUrl, getDraft, loadUnread, MAX_TEXT, onDm, outboxOf, removeOut, retryOut,
  sendText, setDraft, setViewing,
} from '../../../src/features/dm/dmStore.js'
import { follows, mergeMessages, showsTime } from '../lib/rules.js'
import { Header, Failure, useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'
import useMessages from '../chat/useMessages.js'
import useHold from '../shell/useHold.js'

// 1:1 파일 주소는 6시간이면 만료돼서, 그 전에 대화를 처음부터 새로 불러와요.
const REFRESH_AFTER = 5 * 60 * 60 * 1000

export default function Conversation({ peerId }) {
  const { ready, dm, team, user } = useMobile()
  const back = `/m/t/${team.id}/chat`
  const [turn, setTurn] = useState(0)
  const renewAll = useCallback(() => setTurn(n => n + 1), [])
  if (peerId === user.id || !peerId || dm.ready === false) return <Missing back={back} />
  if (!ready) return <><Header back={back} title="1:1 대화" />
    {dm.failed ? <Failure error="1:1 대화를 불러오지 못했어요" retry={loadUnread} /> : <p>불러오고 있어요…</p>}
  </>
  return <Thread key={`${team.id}:${peerId}:${turn}`} {...{ peerId, back, renewAll }} />
}

function Missing({ back }) {
  return <><Header back={back} title="1:1 대화" /><p>대화할 수 없는 사람이에요</p></>
}

function Thread({ peerId, back, renewAll }) {
  const { team, user, fail, open, sheet, close, exitConversation } = useMobile()
  const url = `/api/dm/with/${peerId}`
  const [missing, setMissing] = useState(false)
  const [error, setError] = useState('')
  const [peerRead, setPeerRead] = useState(null)
  const [pending, setPending] = useState(() => outboxOf(peerId))
  const [text, setText] = useState(() => getDraft(peerId))
  const handle = useCallback(e => {
    if (fail(e)) return
    if (e.status === 404) setMissing(true)
    else setError(e.message)
  }, [fail])
  const info = useData(dmUrl(url, team.id), e => { if (e.status === 404) setMissing(true) })
  const history = useMessages(dmUrl(url + '/messages?size=50', team.id), 50, 'before', handle)
  const { messages, update, reload, bottom, pin, loaded, progress } = history
  const sync = useCallback(() => {
    setError('')
    info.reload()
    reload()
  }, [info.reload, reload])

  const [openedAt] = useState(Date.now)
  const sheetOpen = useRef(false)
  sheetOpen.current = !!sheet

  useEffect(() => {
    if (info.data) setPeerRead(n => Math.max(n, info.data.peerReadId))
  }, [info.data])
  useEffect(() => {
    const offViewing = setViewing(peerId)
    const off = onDm(e => {
      if (e.type === 'RESYNC') {
        // 시트를 열었거나 글을 쓰는 중이면 다음 번에 해요.
        const busy = sheetOpen.current || document.activeElement?.matches('input, textarea')
        return !busy && Date.now() - openedAt > REFRESH_AFTER ? renewAll() : sync()
      }
      if ((e.peer?.id ?? e.peerId) !== peerId) return
      if (e.type === 'HIDDEN') exitConversation(back)
      if (e.type === 'STALE') sync()
      if (e.type === 'OUTBOX') setPending(outboxOf(peerId))
      if (e.type === 'READ' && e.readerId === peerId) setPeerRead(n => Math.max(n, e.messageId))
      if (e.type === 'MESSAGE' || e.type === 'SENT') {
        if (e.type === 'MESSAGE') progress.created(e.message.id, !document.hidden)
        update(list => mergeMessages(list, [e.message]))
        if (e.message.senderId === peerId) setPeerRead(n => Math.max(n, e.message.id))
      }
    })
    return () => { off(); offViewing() }
  }, [peerId, sync, update, back, exitConversation, progress, openedAt, renewAll])
  useLayoutEffect(pin, [pending, pin])

  const sent = useRef(0)
  const last = messages.findLast(m => m.senderId === peerId)?.id
  const mark = useCallback(() => {
    if (!loaded || !last || last <= sent.current || !bottom.current || document.hidden || !document.hasFocus()) return
    sent.current = last
    post(dmUrl(url + '/read', team.id), { messageId: last }).then(loadUnread).catch(() => {
      if (sent.current === last) sent.current = 0
    })
  }, [url, team.id, last, bottom, loaded])
  useEffect(() => {
    mark()
    window.addEventListener('focus', mark)
    document.addEventListener('visibilitychange', mark)
    return () => {
      window.removeEventListener('focus', mark)
      document.removeEventListener('visibilitychange', mark)
    }
  }, [mark])

  const retried = useRef(new Set())
  async function renew(id) {
    if (retried.current.has(id)) return
    retried.current.add(id)
    try {
      const [fresh] = await get(dmUrl(`${url}/messages?before=${id + 1}&size=1`, team.id))
      if (fresh?.id === id) update(list => list.map(m => m.id === id ? fresh : m))
    } catch (e) { setError(e.message) }
  }
  const change = value => {
    setText(value)
    setDraft(peerId, value)
  }
  const canSend = info.data?.canSend
  function send() {
    if (!text.trim() || !canSend) return
    bottom.current = true
    sendText(peerId, text.trim())
    change('')
  }

  const hold = useHold()
  const copied = sheet?.name === 'copy' && messages.find(m => m.id === sheet.data)
  const photo = sheet?.name === 'photo' && messages.find(m => m.id === sheet.data)
  useEffect(() => {
    if ((sheet?.name === 'photo' && !photo) || (sheet?.name === 'copy' && !copied)) close()
  }, [sheet, photo, copied, close])
  if (missing) return <Missing back={back} />
  return <>
    <Header title={info.data?.peer.name ?? '1:1 대화'} back={back} />
    <Failure error={info.error || error} retry={sync} />
    <main className="m-log" ref={history.log} onScroll={() => { history.scroll(); mark() }}>
      {history.more && <button className="m-plain" onClick={history.older}>{history.stuck ? '이전 대화 다시 불러오기' : '이전 대화 보기'}</button>}
      {messages.map((m, i) => {
        const mine = m.senderId === user.id
        const file = m.file
        const unread = mine && peerRead !== null && m.id > peerRead
        const timed = showsTime(m, messages[i + 1])
        return <div key={m.id}>
          {(!i || !sameDay(messages[i - 1].createdAt, m.createdAt)) && <div className="m-date">{formatDay(m.createdAt)}</div>}
          <div className={'m-message is-direct' + (mine ? ' m-mine' : '') + (follows(messages[i - 1], m) ? ' is-next' : '')}>
            <div className="m-body" {...(m.body ? hold(() => open('copy', m.id)) : {})}>
              <div className="m-said">
                <div className={file?.kind === 'IMAGE' && !m.body ? 'm-bubble is-photo' : 'm-bubble'}>
                  {file?.kind === 'IMAGE' && <button className="m-plain" onClick={() => open('photo', m.id)}>
                    <img className="m-photo" src={file.url} alt={file.name} onLoad={pin} onError={() => renew(m.id)} />
                  </button>}
                  {file && file.kind !== 'IMAGE' && <div className="m-pair">
                    <a className="m-file" href={file.url} target="_blank" rel="noopener noreferrer">
                      <FileTypeIcon name={file.name} size={40} />
                      <span><b>{file.name}</b><small>{formatBytes(file.size)}</small></span>
                    </a>
                    <a className="m-get" href={file.url} download={file.name} aria-label={file.name + ' 받기'}><Icon name="download" size={20} /></a>
                  </div>}
                  {m.body && <MobileText text={m.body} />}
                </div>
                {(timed || unread) && <time>
                  {unread && <b aria-label="아직 안 읽었어요">1</b>}{timed && <span>{formatTime(m.createdAt)}</span>}
                </time>}
              </div>
              {m.body && <button className="m-plain m-msg-menu" aria-label="메시지 메뉴" aria-haspopup="dialog" onClick={() => open('copy', m.id)}><Icon name="more" size={18} /></button>}
            </div>
          </div>
        </div>
      })}
      {pending.filter(o => !o.file).map(o => <div key={o.key} className="m-message is-direct m-mine">
        <div className="m-body">
          <div className="m-bubble m-text">{o.text}</div>
          {o.status === 'failed' ? <>
            <small>{o.error}</small>
            <button className="secondary" disabled={!canSend} onClick={() => retryOut(peerId, o.key)}>다시 보내기</button>
            <button className="m-plain" onClick={() => removeOut(peerId, o.key)}>지우기</button>
          </> : <small>보내고 있어요…</small>}
        </div>
      </div>)}
    </main>
    <footer className="m-input">
      {canSend === false ? <p>지금은 같은 팀이 아니라 보낼 수 없어요</p> :
        <div className="m-compose">
          <button className="m-plain" disabled={!canSend} aria-label="붙이기" onClick={() => open('attach')}><Icon name="plus" /></button>
          <textarea rows={1} placeholder="메시지" aria-label="메시지 입력" value={text} maxLength={MAX_TEXT} onChange={e => change(e.target.value)} />
          <button className="m-plain m-send" aria-label="보내기" disabled={!canSend || !text.trim()} onPointerDown={e => e.preventDefault()} onClick={send}>
            <Icon name="send" />
          </button>
        </div>}
    </footer>
    {sheet?.name === 'attach' && <Attach peerId={peerId} disabled={!canSend}
      destination={'1:1 · ' + info.data?.peer.name} done={() => {
        bottom.current = true
        pin()
        setError('')
        close()
      }} />}
    {copied && <Copy text={copied.body} />}
    {photo && <Modal title={photo.file.name} onClose={close}>
      <img className="m-photo" src={photo.file.url} alt={photo.file.name} onError={() => renew(photo.id)} />
      <a className="button secondary" href={photo.file.url} download={photo.file.name}>받기 · {formatBytes(photo.file.size)}</a>
    </Modal>}
  </>
}

function Copy({ text }) {
  const { close } = useMobile()
  const [error, setError] = useState('')
  async function copy() {
    if (await copyToClipboard(text).catch(() => false)) close()
    else setError('복사할 수 없어요')
  }
  return <Modal title="메시지" onClose={close}>
    {error && <p className="m-error">{error}</p>}
    <button className="secondary" onClick={copy}>복사</button>
  </Modal>
}
