import { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { api, post } from '../../api.js'
import Avatar from '../../components/Avatar.jsx'
import Icon from '../../components/Icon.jsx'
import { ImageViewer } from '../../components/ImageViewer.jsx'
import { formatBytes, formatDay, formatTime, sameDay } from '../../format.js'
import { STATUS_LABEL } from '../presence/presence.js'
import {
  dmUrl,
  MAX_TEXT, getDraft, loadUnread, onDm, outboxOf, removeOut, retryOut, sendFiles, sendText, setDraft, setViewing,
} from './dmStore.js'

const PAGE = 50

const URL_LIFE = 5 * 60 * 60 * 1000 // 파일 주소는 6시간 동안만 열려요. 그 전에 새로 받아요
const stamp = (m) => (m.file ? { ...m, file: { ...m.file, at: Date.now() } } : m)
const isOld = (file) => Date.now() - file.at > URL_LIFE

/** id 로 합쳐요. 이미 있는 파일 주소는 그대로 둬요 (주소가 매번 새로 서명돼서 사진이 깜빡이지 않게) */
function merge(prev, incoming) {
  const byId = new Map(prev.map((m) => [m.id, m]))
  for (const m of incoming) {
    const old = byId.get(m.id)?.file
    byId.set(m.id, old?.url && m.file && !isOld(old) ? { ...m, file: { ...m.file, url: old.url, at: old.at } } : stamp(m))
  }
  return [...byId.values()].sort((a, b) => a.id - b.id)
}

/**
 * 한 사람과의 대화. 상대가 바뀌면 새로 만들어요 (key={상대 id}) — 늦게 온 응답은 사라진 화면에 가서 섞이지 않아요.
 */
export default function DmConversation({ peer, userId, focusKey, onBack, onClose, onPeerName }) {
  const peerId = peer.id
  const base = `/api/dm/with/${peerId}`
  const [info, setInfo] = useState(null)
  const [messages, setMessages] = useState([])
  const [loaded, setLoaded] = useState(false)
  const [hasOlder, setHasOlder] = useState(false)
  const [loadingOlder, setLoadingOlder] = useState(false)
  const [olderFailed, setOlderFailed] = useState(false) // 스크롤할 때마다 다시 묻지 않고, 버튼을 눌러야 다시 받아요
  const [error, setError] = useState('')
  const [notFound, setNotFound] = useState(false)
  const [peerRead, setPeerRead] = useState(0)
  const [pending, setPending] = useState(() => outboxOf(peerId))
  const [text, setText] = useState(() => getDraft(peerId))
  const [dragging, setDragging] = useState(false)
  const [fileError, setFileError] = useState(0) // 새 주소를 못 받은 파일의 메시지 id
  const [photo, setPhoto] = useState(null) // 크게 보고 있는 사진 { url, name }. 이름을 viewing 으로 하면 dmStore 의 setViewing 을 가려요

  const logRef = useRef(null)
  const inputRef = useRef(null)
  const backRef = useRef(null)
  const fileRef = useRef(null)
  const composing = useRef(false)
  const alive = useRef(true)
  const infoSeq = useRef(0)
  const messagesRef = useRef(messages)
  const loadedRef = useRef(false)
  const atBottom = useRef(true)
  const restore = useRef(null) // 앞의 메시지를 붙일 때 보던 위치
  const olderBusy = useRef(false)
  const readSent = useRef(0)
  const retried = useRef(new Set()) // 주소를 다시 받아 본 사진

  const loadInfo = useCallback(() => {
    const seq = ++infoSeq.current
    api(dmUrl(base))
      .then((d) => {
        if (!alive.current || seq !== infoSeq.current) return
        setInfo(d)
        setPeerRead((v) => Math.max(v, d.peerReadId))
      })
      .catch((e) => {
        if (!alive.current || seq !== infoSeq.current) return
        if (e.status === 404) setNotFound(true)
      })
  }, [base])

  const loadLatest = useCallback(() => {
    api(dmUrl(`${base}/messages?size=${PAGE}`))
      .then((list) => {
        if (!alive.current) return
        const prev = messagesRef.current
        // 놓친 것이 한 번에 받는 수보다 많으면 사이가 비니 최신 것으로 새로 시작해요
        const gap = loadedRef.current && list.length === PAGE && prev.length > 0 && list[0].id > prev.at(-1).id
        if (!loadedRef.current || gap) setHasOlder(list.length === PAGE)
        loadedRef.current = true
        setMessages((now) => merge(gap ? [] : now, list))
        setLoaded(true)
        setError('')
      })
      .catch((e) => {
        if (!alive.current) return
        if (e.status === 404) setNotFound(true)
        else if (!loadedRef.current) setError(e.message)
      })
  }, [base])

  const loadOlder = useCallback(() => {
    const first = messagesRef.current[0]
    if (!first || olderBusy.current) return
    olderBusy.current = true
    setLoadingOlder(true)
    setOlderFailed(false)
    api(dmUrl(`${base}/messages?before=${first.id}&size=${PAGE}`))
      .then((list) => {
        if (!alive.current) return
        const el = logRef.current
        if (el) restore.current = el.scrollHeight - el.scrollTop
        setHasOlder(list.length === PAGE)
        setMessages((now) => merge(now, list))
      })
      .catch(() => { if (alive.current) setOlderFailed(true) })
      .finally(() => {
        olderBusy.current = false
        if (alive.current) setLoadingOlder(false)
      })
  }, [base])

  // 창이 열려 있고, 이 대화이고, 탭이 보이며 포커스가 있고, 맨 아래를 볼 때만 읽음
  const markRead = useCallback(() => {
    if (!loadedRef.current || !atBottom.current || document.visibilityState !== 'visible' || !document.hasFocus()) return
    const last = messagesRef.current.findLast((m) => m.senderId === peerId)
    if (!last || last.id <= readSent.current) return
    readSent.current = last.id
    post(dmUrl(`${base}/read`), { messageId: last.id })
      .then(loadUnread)
      .catch(() => { readSent.current = 0 })
  }, [base, peerId])

  useEffect(() => {
    alive.current = true
    const offViewing = setViewing(peerId)
    const off = onDm((event) => {
      if (event.type === 'RESYNC') {
        loadInfo()
        loadLatest()
      } else if (event.type === 'MESSAGE' && event.peer.id === peerId) {
        setMessages((now) => merge(now, [event.message]))
        // 상대가 보냈으면 그 앞까지는 읽은 거예요 (이때는 READ 가 따로 오지 않아요)
        if (event.message.senderId === peerId) setPeerRead((v) => Math.max(v, event.message.id))
      } else if (event.type === 'READ' && event.peerId === peerId && event.readerId === peerId) {
        setPeerRead((v) => Math.max(v, event.messageId))
      } else if (event.type === 'SENT' && event.peerId === peerId) {
        setMessages((now) => merge(now, [event.message]))
      } else if (event.type === 'OUTBOX' && event.peerId === peerId) {
        setPending(outboxOf(peerId))
      } else if (event.type === 'STALE' && event.peerId === peerId) {
        loadInfo()
      }
    })
    setPending(outboxOf(peerId))
    loadInfo()
    loadLatest()
    window.addEventListener('focus', markRead)
    document.addEventListener('visibilitychange', markRead)
    return () => {
      alive.current = false
      off()
      offViewing()
      window.removeEventListener('focus', markRead)
      document.removeEventListener('visibilitychange', markRead)
    }
  }, [peerId, loadInfo, loadLatest, markRead])

  useLayoutEffect(() => {
    messagesRef.current = messages
    const el = logRef.current
    if (!el) return
    if (restore.current !== null) {
      el.scrollTop = el.scrollHeight - restore.current
      restore.current = null
    } else if (atBottom.current) {
      el.scrollTop = el.scrollHeight
    }
  }, [messages, pending, loaded])

  useEffect(() => { markRead() }, [messages, loaded, markRead])

  // 서버가 준 계정 이름을 창에도 알려요 (같은 사람을 프로젝트 이름으로 다시 열었을 때도)
  const accountName = info?.peer.name
  useEffect(() => {
    if (accountName && accountName !== peer.name) onPeerName?.(peerId, accountName)
  }, [accountName, peer.name, peerId, onPeerName])

  const blocked = info?.canSend === false

  useEffect(() => {
    if (blocked || notFound) backRef.current?.focus({ preventScroll: true })
    else inputRef.current?.focus({ preventScroll: true })
  }, [blocked, notFound, focusKey])

  const onScroll = (e) => {
    const el = e.currentTarget
    atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 40
    if (el.scrollTop < 80 && hasOlder && !olderFailed) loadOlder()
    if (atBottom.current) markRead()
  }

  const keepBottom = () => {
    const el = logRef.current
    if (el && atBottom.current) el.scrollTop = el.scrollHeight
  }

  // 사진 내려받기: 주소가 같은 사이트라 <a download> 로 받아요 (사진이 아닌 파일 링크와 같은 방식)
  const download = ({ url, name }) => {
    const a = document.createElement('a')
    a.href = url
    a.download = name
    a.click()
  }

  /** 이 메시지를 다시 받아 파일 주소를 새것으로 바꿔요 */
  const renew = async (id) => {
    const [found] = await api(dmUrl(`${base}/messages?before=${id + 1}&size=1`))
    if (!alive.current || found?.id !== id) return null
    const fresh = stamp(found)
    setMessages((now) => now.map((m) => (m.id === id ? fresh : m)))
    return fresh.file
  }

  // 서명한 주소가 지나 사진이 안 열리면 한 번만 새 주소를 받아요
  const reloadImage = (id) => {
    if (retried.current.has(id)) return
    retried.current.add(id)
    renew(id).catch(() => {})
  }

  // 창을 오래 열어 둬서 주소가 지났으면, 새 주소를 받아서 내려받아요
  const openFile = (e, m) => {
    if (!isOld(m.file)) return
    e.preventDefault()
    setFileError(0)
    renew(m.id).then((file) => file && download(file)).catch(() => { if (alive.current) setFileError(m.id) })
  }

  const change = (value) => {
    setText(value)
    setDraft(peerId, value)
  }

  const submit = () => {
    const value = text.trim()
    if (!value || blocked) return
    atBottom.current = true
    sendText(peerId, value)
    change('')
  }

  const attach = (files) => {
    if (blocked || !files?.length) return
    atBottom.current = true
    sendFiles(peerId, files)
  }

  const onKeyDown = (e) => {
    if (e.key !== 'Enter' || e.shiftKey) return
    if (e.nativeEvent.isComposing || composing.current || e.keyCode === 229) return
    e.preventDefault()
    submit()
  }

  const hasFiles = (e) => e.dataTransfer?.types?.includes('Files')
  const drag = {
    onDragOver: (e) => {
      if (!hasFiles(e)) return
      e.preventDefault() // 막혀 있어도 브라우저가 파일을 열며 화면을 떠나지 않게
      e.stopPropagation()
      setDragging(!blocked)
    },
    onDragLeave: (e) => !e.currentTarget.contains(e.relatedTarget) && setDragging(false),
    onDrop: (e) => {
      if (!hasFiles(e)) return
      e.preventDefault()
      e.stopPropagation()
      setDragging(false)
      attach(e.dataTransfer.files)
    },
  }

  const name = info?.peer.name ?? peer.name
  const status = info?.status ?? null
  const readId = messages.findLast((m) => m.senderId === userId && m.id <= peerRead)?.id

  return (
    <div className="dm-convo" {...drag}>
      {photo && (
        <ImageViewer url={photo.url} name={photo.name} onClose={() => setPhoto(null)}
          onDownload={() => download(photo)} />
      )}
      <header className="as-head">
        <button ref={backRef} type="button" className="as-icon-btn" onClick={onBack} title="대화 목록" aria-label="대화 목록">
          <Icon name="arrowLeft" size={17} />
        </button>
        {!notFound && <Avatar user={{ id: peerId, name }} size="sm" status={status ?? undefined} />}
        <div className="as-head-text dm-head-text">
          <strong>{notFound ? '대화' : name}</strong>
          {!notFound && status && <span>{STATUS_LABEL[status]}</span>}
        </div>
        <button type="button" className="as-icon-btn" onClick={onClose} title="닫기" aria-label="닫기">
          <Icon name="close" size={17} />
        </button>
      </header>

      {notFound ? (
        <div className="dm-empty" role="alert">
          <p>대화할 수 없는 사람이에요</p>
          <button type="button" className="btn btn-sm" onClick={onBack}>목록으로</button>
        </div>
      ) : (
        <>
          <div className="dm-log" ref={logRef} onScroll={onScroll} role="log" aria-live="polite" aria-label={`${name}님과의 대화`}
            aria-busy={!loaded || loadingOlder} tabIndex={0}>
            {hasOlder && (
              <p className="dm-older">
                {loadingOlder ? '이전 메시지 불러오는 중…' : <>
                  {olderFailed && <span role="alert">이전 메시지를 불러오지 못했어요. </span>}
                  <button type="button" className="as-link" onClick={loadOlder}>{olderFailed ? '다시 시도' : '이전 메시지 더 보기'}</button>
                </>}
              </p>
            )}
            {!loaded && !error && <p className="dm-note">불러오는 중…</p>}
            {error && (
              <p className="dm-note bad" role="alert">
                {error} <button type="button" className="as-link" onClick={() => { setError(''); loadLatest() }}>새로고침</button>
              </p>
            )}
            {loaded && !messages.length && !pending.length && <p className="dm-note">첫 메시지를 보내 보세요</p>}

            {messages.map((m, i) => {
              const prev = messages[i - 1]
              const next = messages[i + 1]
              const mine = m.senderId === userId
              const newDay = !prev || !sameDay(prev.createdAt, m.createdAt)
              const first = newDay || prev.senderId !== m.senderId
              const last = !next || next.senderId !== m.senderId || !sameDay(next.createdAt, m.createdAt)
              return (
                <Fragment key={m.id}>
                  {newDay && <div className="dm-day"><span>{formatDay(m.createdAt)}</span></div>}
                  <div className={`dm-msg${mine ? ' is-mine' : ''}${first ? ' is-first' : ''}`}>
                    <span className="sr-only">{mine ? '나' : name}: </span>
                    {m.file?.kind === 'IMAGE' && (
                      <button type="button" className="dm-photo" onClick={() => setPhoto({ url: m.file.url, name: m.file.name })}
                        aria-label={`사진 ${m.file.name} 크게 보기`}>
                        <img src={m.file.url} alt={m.file.name} onLoad={keepBottom} onError={() => reloadImage(m.id)} />
                      </button>
                    )}
                    {m.file && m.file.kind !== 'IMAGE' && (
                      <a className="dm-file" href={m.file.url} download={m.file.name} onClick={(e) => openFile(e, m)}>
                        <Icon name="file" size={18} />
                        <span><b>{m.file.name}</b><small className="num">{formatBytes(m.file.size)}</small></span>
                        <Icon name="download" size={16} />
                      </a>
                    )}
                    {fileError === m.id && <p className="dm-note bad" role="alert">파일을 받지 못했어요. 다시 눌러 주세요.</p>}
                    {m.body && <div className="dm-bubble">{m.body}</div>}
                    {last && <time className="dm-time" dateTime={m.createdAt}>{formatTime(m.createdAt)}</time>}
                    {m.id === readId && <span className="dm-read">읽음</span>}
                  </div>
                </Fragment>
              )
            })}

            {pending.map((o) => (
              <div key={`out-${o.key}`} className="dm-msg is-mine is-first">
                <div className="dm-bubble is-pending">{o.file ? o.file.name : o.text}</div>
                {o.status === 'failed' ? (
                  <div className="dm-fail" role="alert">
                    <span>{o.error}</span>
                    {!blocked && <button type="button" className="as-link" onClick={() => retryOut(peerId, o.key)}>다시 보내기</button>}
                    <button type="button" className="as-link" onClick={() => removeOut(peerId, o.key)}>삭제</button>
                  </div>
                ) : (
                  <span className="dm-time num">보내는 중{o.file ? ` ${Math.round(o.progress * 100)}%` : '…'}</span>
                )}
              </div>
            ))}
          </div>

          {blocked ? (
            <p className="dm-blocked" role="status">같은 팀이 아니어서 보낼 수 없어요. 지난 대화는 볼 수 있어요</p>
          ) : (
            <form className="as-input" onSubmit={(e) => { e.preventDefault(); submit() }}>
              <input ref={fileRef} type="file" multiple hidden onChange={(e) => { attach(e.target.files); e.target.value = '' }} />
              <button type="button" className="as-icon-btn dm-attach" onClick={() => fileRef.current?.click()}
                title="사진·파일 보내기" aria-label="사진·파일 보내기">
                <Icon name="clip" size={18} />
              </button>
              <textarea
                ref={inputRef}
                value={text}
                rows={1}
                maxLength={MAX_TEXT}
                placeholder={`${name}님에게 보내기`}
                aria-label={`${name}님에게 보낼 말`}
                onChange={(e) => change(e.target.value)}
                onKeyDown={onKeyDown}
                onCompositionStart={() => { composing.current = true }}
                onCompositionEnd={() => { composing.current = false }}
                onPaste={(e) => {
                  const files = [...(e.clipboardData?.files ?? [])]
                  if (!files.length) return
                  e.preventDefault()
                  attach(files)
                }}
              />
              <button type="submit" className="as-send" disabled={!text.trim()} aria-label="보내기" title="보내기">
                <Icon name="send" size={16} />
              </button>
            </form>
          )}
          {dragging && <div className="dm-drop" aria-hidden="true"><Icon name="upload" size={22} /> 놓으면 보내요</div>}
        </>
      )}
    </div>
  )
}
