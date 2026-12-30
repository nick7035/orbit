import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { get, post, upload } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { isComposingKey } from '../../ime.js'
import { afterReconnect } from '../../reconnect.js'
import { sendOnce } from '../../sendOnce.js'
import { formatBytes, formatTime, sameDay } from '../../format.js'
import Avatar from '../../components/Avatar.jsx'
import FileTypeIcon from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import { useUploadConfirm } from '../../components/UploadConfirm.jsx'
import FilePreview from '../cloud/FilePreview.jsx'
import './meeting-chat.css'

const MAX_UPLOAD = 2 * 1024 * 1024 * 1024 // 서버 한도 2GB
const NEAR_BOTTOM = 48 // 맨 아래에서 이만큼 안이면 "맨 아래를 보는 중"으로 봐요

/** 같은 사람이 같은 분(分) 안에 다른 사람 말 없이 이어서 보낸 메시지는 카카오톡처럼 한 묶음으로 보여요 */
function sameGroup(a, b) {
  if (!a || !b || !a.sender || !b.sender) return false
  if (String(a.sender.id) !== String(b.sender.id)) return false
  return sameDay(a.createdAt, b.createdAt) && formatTime(a.createdAt) === formatTime(b.createdAt)
}

function uploadProblem(file) {
  if (file.size === 0 && !file.type) return '폴더는 올릴 수 없어요. 파일을 골라 주세요'
  if (file.size === 0) return '빈 파일이에요'
  if (file.size > MAX_UPLOAD) return '파일이 너무 커요 (최대 2GB)'
  return null
}

function uploadErrorText(e, step) {
  const status = e?.status
  if (status === 413) return '파일이 너무 커요 (최대 2GB)'
  if (status === 401) return '로그인 시간이 지났어요. 다시 로그인해 주세요'
  if (status === 403) return '이 팀에 올릴 권한이 없어요'
  if (/네트워크/.test(e?.message ?? '')) return '네트워크가 끊겼어요. 연결을 확인하고 다시 해 보세요'
  const base = e?.message || '올리지 못했어요'
  return step === 'chat' ? `${base} (파일은 팀 클라우드에 올라갔어요)` : base
}

/** 회의 중 채팅. 회의마다 만든 채팅방(type=MEETING)을 팀 채팅과 같은 API 로 써요. 쓰던 글과 올리는 중인 파일은 MeetingRoom 이 가지고 있어요 */
export default function MeetingChat({ roomId, meId, teamId, text, setText, uploads, setUploads }) {
  const [messages, setMessages] = useState([])
  const [error, setError] = useState('')
  const [unseen, setUnseen] = useState(0) // 위로 올려 읽는 동안 새로 온 메시지 수
  const [viewFile, setViewFile] = useState(null)
  const [dropping, setDropping] = useState(false)
  const listRef = useRef(null)
  const fileRef = useRef(null)
  const atBottom = useRef(true)
  const stickNext = useRef(true) // 다음에 그릴 때 맨 아래로 내릴지 (처음 열 때·내가 보낼 때)
  const lastId = useRef(null)
  const confirmUpload = useUploadConfirm()

  useEffect(() => {
    if (!roomId) return undefined
    let alive = true
    // 받는 동안 실시간으로 먼저 온 메시지도 남겨요
    const load = () => get(`/api/rooms/${roomId}/messages?size=50`)
      .then((list) => {
        if (!alive) return
        setMessages((prev) => [...new Map([...prev, ...list].map((m) => [m.id, m])).values()].sort((a, b) => a.id - b.id))
        setError('')
      })
      .catch((e) => alive && setError(e.message))
    load()
    // 화면을 연 뒤에 연결되면(처음이든 다시든) 그사이 놓친 메시지를 받아요
    const offStatus = onStatus(afterReconnect(load))
    const off = subscribe(`/topic/rooms/${roomId}`, (e) => {
      if (e.event === 'MESSAGE_CREATED') setMessages((l) => (l.some((m) => m.id === e.message.id) ? l : [...l, e.message]))
      else if (e.event === 'MESSAGE_UPDATED') setMessages((l) => l.map((m) => (m.id === e.message.id ? e.message : m)))
      else if (e.event === 'MESSAGE_DELETED') setMessages((l) => l.map((m) => (m.id === e.message.id ? e.message : m)))
    })
    return () => { alive = false; off(); offStatus() }
  }, [roomId])

  // 새 메시지가 오면: 맨 아래를 보고 있을 때만 따라 내려가요. 위로 올려 읽는 중이면 그 자리를 그대로 두고 "새 메시지" 버튼만 보여요.
  // 오른쪽 클릭 메뉴는 스크롤이 생기면 닫히므로, 메뉴가 떠 있는 동안에는 내리지 않고 메뉴가 닫힌 뒤에 내려요.
  useLayoutEffect(() => {
    const el = listRef.current
    const last = messages[messages.length - 1]
    if (!el || !last || last.id === lastId.current) return undefined
    const fresh = lastId.current != null
    lastId.current = last.id
    const mine = last.sender && String(last.sender.id) === String(meId)
    if (!stickNext.current && !atBottom.current && !(fresh && mine)) {
      if (fresh) setUnseen((n) => n + 1)
      return undefined
    }
    stickNext.current = false
    const toBottom = () => { el.scrollTop = el.scrollHeight }
    if (!document.querySelector('.ctx-menu')) {
      toBottom()
      return undefined
    }
    const t = setInterval(() => {
      if (document.querySelector('.ctx-menu')) return
      clearInterval(t)
      toBottom()
    }, 200)
    return () => clearInterval(t)
  }, [messages, meId])

  const onScroll = () => {
    const el = listRef.current
    if (!el) return
    atBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < NEAR_BOTTOM
    if (atBottom.current && unseen) setUnseen(0)
  }

  const jumpToBottom = () => {
    const el = listRef.current
    if (el) el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
    setUnseen(0)
  }

  const added = (m) => {
    stickNext.current = true
    setMessages((l) => (l.some((x) => x.id === m.id) ? l : [...l, m]))
  }

  const send = async (e) => {
    e.preventDefault()
    const content = text.trim()
    if (!content) return
    setText('')
    setError('')
    try {
      added(await sendOnce(`room:${roomId}`, { content, mentionUserIds: [] }, (b) => post(`/api/rooms/${roomId}/messages`, b)))
    } catch (err) {
      setError(err.message)
      setText((cur) => (cur ? `${content} ${cur}` : content)) // 그사이 새로 친 글도 남겨요
    }
  }

  /** 파일: 팀 클라우드(폴더 밖)에 올린 뒤 회의 채팅에 파일 메시지로 남겨요 (팀 채팅과 같은 방식: 내용이 같은 파일은 또 올리지 않아요) */
  const startUpload = (file, key, uploaded = null) => { // uploaded: 클라우드까지는 올라간 것 (또 올리지 않아요)
    const setOne = (changes) => setUploads((all) => all.map((u) => (u.key === key ? { ...u, ...changes } : u)))
    const problem = uploadProblem(file)
    if (problem) {
      setOne({ error: problem, retryable: false })
      return
    }
    let step = 'cloud'
    const { promise, abort } = uploaded ? { promise: Promise.resolve(uploaded), abort: null }
      : upload(`/api/teams/${teamId}/files`, file, { fromChat: true }, (p) => setOne({ progress: p }))
    setOne({ progress: uploaded ? 1 : 0, error: '', abort })
    promise
      .then((res) => {
        step = 'chat'
        setOne({ uploaded: res })
        return post(`/api/rooms/${roomId}/files`, { fileId: res.file.id, newVersion: !!res.newVersion })
      })
      .then((m) => {
        setUploads((all) => all.filter((u) => u.key !== key))
        added(m)
      })
      .catch((err) => {
        if (/취소/.test(err.message ?? '')) return
        setOne({ error: uploadErrorText(err, step), progress: 0, abort: null, retryable: true })
      })
  }

  const attachFiles = async (fileList) => {
    const picked = [...(fileList ?? [])] // 이벤트가 끝나면 목록이 비어서 먼저 옮겨 둬요
    if (!picked.length) return
    if (!roomId || !teamId) {
      setError('채팅을 불러온 뒤에 파일을 올릴 수 있어요. 잠시 뒤 다시 해 보세요.')
      return
    }
    const list = await confirmUpload.ask(picked, { where: '회의 채팅', note: '팀 클라우드에도 저장돼요' })
    if (!list?.length) return
    setError('')
    for (const file of list) {
      const key = `${Date.now()}-${Math.random().toString(36).slice(2)}`
      setUploads((all) => [...all, { key, file, name: file.name, progress: 0, error: '', abort: null }])
      startUpload(file, key)
    }
  }

  const cancelUpload = (u) => {
    u.abort?.()
    setUploads((all) => all.filter((x) => x.key !== u.key))
  }

  return (
    <div className={`mt-chat ${dropping ? 'mt-cm-dropping' : ''}`}
      onDragOver={(e) => { if (e.dataTransfer.types?.includes('Files')) { e.preventDefault(); setDropping(true) } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setDropping(false) }}
      onDrop={(e) => { if (!e.dataTransfer.files?.length) return; e.preventDefault(); setDropping(false); attachFiles(e.dataTransfer.files) }}>
      <div className="mt-chat-list mt-cm-list" ref={listRef} onScroll={onScroll} role="log" aria-live="polite" aria-label="회의 중 채팅">
        {messages.length === 0 && <p className="mt-empty">아직 메시지가 없어요. 회의 중에 링크나 메모, 파일을 남겨 보세요.</p>}
        {messages.map((m, i) => {
          const mine = m.sender && String(m.sender.id) === String(meId)
          const head = !sameGroup(messages[i - 1], m) // 묶음의 첫 메시지: 프로필·이름
          const tail = !sameGroup(m, messages[i + 1]) // 묶음의 끝 메시지: 시간
          return (
            <div key={m.id} className={`mt-cm-row ${mine ? 'mine' : ''} ${head ? 'is-head' : ''}`}>
              {!mine && (
                <span className="mt-cm-avatar" aria-hidden={!head}>
                  {head && <Avatar user={m.sender} size="sm" />}
                </span>
              )}
              <div className="mt-cm-body">
                {!mine && head && <span className="mt-cm-name">{m.sender?.name ?? '알림'}</span>}
                <div className="mt-cm-line">
                  {m.deleted
                    ? <p className="mt-cm-bubble is-deleted">삭제된 메시지예요</p>
                    : m.type === 'FILE' && m.file
                      ? <FileBubble file={m.file} onOpen={setViewFile} />
                      : <p className="mt-cm-bubble">{m.content}</p>}
                  {tail && <time className="mt-cm-time" dateTime={m.createdAt}>{formatTime(m.createdAt)}</time>}
                </div>
              </div>
            </div>
          )
        })}
      </div>
      {unseen > 0 && (
        <button type="button" className="mt-cm-new" onClick={jumpToBottom}>
          새 메시지 {unseen}개 <Icon name="chevronDown" size={14} />
        </button>
      )}
      {error && <div className="error-banner" role="alert" style={{ margin: '0 12px 8px' }}>{error}</div>}
      {uploads.length > 0 && (
        <ul className="mt-cm-uploads" aria-label="올리는 중인 파일" aria-live="polite">
          {uploads.map((u) => (
            <li key={u.key} className={u.error ? 'is-error' : ''} title={u.error || u.name}>
              <Icon name={u.error ? 'alert' : 'upload'} size={13} />
              <span className="mt-cm-up-name">{u.name}</span>
              <span className="mt-cm-up-meta">{u.error ? u.error : u.progress >= 1 ? '올리는 중…' : `${Math.round((u.progress ?? 0) * 100)}%`}</span>
              {u.error && u.retryable && (
                <button type="button" className="mt-cm-up-btn" onClick={() => startUpload(u.file, u.key, u.uploaded)}>다시</button>
              )}
              <button type="button" className="mt-cm-up-btn" aria-label={u.error ? `${u.name} 알림 닫기` : `${u.name} 올리기 취소`} onClick={() => cancelUpload(u)}>
                <Icon name="close" size={11} />
              </button>
            </li>
          ))}
        </ul>
      )}
      <form className="mt-chat-form" onSubmit={send}>
        <input ref={fileRef} type="file" multiple hidden onChange={(e) => { attachFiles(e.target.files); e.target.value = '' }} />
        <button type="button" className="btn mt-cm-attach" aria-label="파일 올리기" title="파일 올리기 (끌어다 놓거나 붙여넣어도 돼요)"
          onClick={() => fileRef.current?.click()} disabled={!roomId}>
          <Icon name="clip" />
        </button>
        <input className="input" value={text} onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && isComposingKey(e)) e.preventDefault() }}
          onPaste={(e) => { const files = e.clipboardData?.files; if (files?.length) { e.preventDefault(); attachFiles(files) } }}
          placeholder="메시지 보내기" aria-label="메시지 입력" />
        <button type="submit" className="btn btn-primary" aria-label="보내기" disabled={!text.trim()}>
          <Icon name="send" />
        </button>
      </form>
      {confirmUpload.node && createPortal(confirmUpload.node, document.body)}
      {viewFile && createPortal(<FilePreview fileId={viewFile.id} previewOnly onClose={() => setViewFile(null)} />, document.body)}
    </div>
  )
}

/** 파일 말풍선: 종류 아이콘 · 이름 · 크기. 누르면 미리보기가 떠요 */
function FileBubble({ file: f, onOpen }) {
  return (
    <button type="button" className={`mt-cm-file ${f.deleted ? 'is-deleted' : ''}`} onClick={() => onOpen(f)} disabled={f.deleted}
      title={f.deleted ? '휴지통에 있는 파일이에요' : `${f.name} 미리보기`}>
      <FileTypeIcon name={f.name} size={32} />
      <span className="mt-cm-file-info">
        <b>{f.name}</b>
        <small>{f.deleted ? '휴지통으로 옮겨졌어요' : formatBytes(f.sizeBytes)}</small>
      </span>
    </button>
  )
}
