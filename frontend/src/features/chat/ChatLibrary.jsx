import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { get } from '../../api.js'
import { formatBytes, kstParts } from '../../format.js'
import FileTypeIcon from '../../components/FileTypeIcon.jsx'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import './chat-library.css'

const TABS = [
  { key: 'media', label: '사진/동영상' },
  { key: 'file', label: '파일' },
  { key: 'link', label: '링크' },
]
const EMPTY = {
  media: '아직 올린 사진이나 동영상이 없어요.',
  file: '아직 올린 파일이 없어요.',
  link: '아직 올린 링크가 없어요.',
}
const SHOW_STEP = 60 // 한 번에 그리는 개수. 내리면 이어서 보여 줘요
const MAX_THUMB = 15 * 1024 * 1024 // 이보다 큰 사진은 원본을 받지 않고 아이콘으로

const isImage = (f) => (f.mimeType ?? '').startsWith('image/')
const isVideo = (f) => (f.mimeType ?? '').startsWith('video/')
const dayLabel = (iso) => {
  const p = kstParts(iso)
  return `${p.y}. ${p.m}. ${p.d}`
}

/**
 * 채팅방 모아보기: 방에 올라온 사진/동영상 · 파일 · 링크를 날짜별로.
 * @param room 지금 방 { id, name }
 * @param onOpenFile(file) 미리보기, onShowInCloud() 팀 클라우드로 가기 (클라우드가 없는 팀이면 undefined)
 * @param onJump(roomId, messageId) 그 메시지가 있는 대화로 가기
 */
export default function ChatLibrary({ teamId, room, onOpenFile, onShowInCloud, onJump, onClose }) {
  const [tab, setTab] = useState('media')
  const [data, setData] = useState(null)
  const [teamLinks, setTeamLinks] = useState(null) // 링크 전체 보기 (팀의 모든 채팅방)
  const [allLinks, setAllLinks] = useState(false)
  const [error, setError] = useState('')
  const [searching, setSearching] = useState(false)
  const [q, setQ] = useState('')
  const [count, setCount] = useState(SHOW_STEP)
  const bodyRef = useRef(null)

  useEffect(() => {
    let alive = true
    get(`/api/rooms/${room.id}/shared`).then((d) => { if (alive) setData(d) }).catch((e) => { if (alive) setError(e.message) })
    return () => { alive = false }
  }, [room.id])

  useEffect(() => {
    setCount(SHOW_STEP)
    if (bodyRef.current) bodyRef.current.scrollTop = 0
  }, [tab, q, allLinks])

  const showAllLinks = async () => {
    setError('')
    try {
      if (!teamLinks) setTeamLinks(await get(`/api/teams/${teamId}/shared-links`))
      setAllLinks(true)
    } catch (e) {
      setError(e.message)
    }
  }

  const items = useMemo(() => {
    if (!data) return []
    const term = q.trim().toLowerCase()
    const has = (...texts) => !term || texts.some((t) => (t ?? '').toLowerCase().includes(term))
    if (tab === 'link') {
      return ((allLinks && teamLinks) || data.links).filter((l) => has(l.url, l.sender?.name, allLinks ? l.roomName : ''))
    }
    return data.files.filter((x) => (isImage(x.file) || isVideo(x.file)) === (tab === 'media') && has(x.file.name, x.sender?.name))
  }, [data, teamLinks, allLinks, tab, q])

  const days = useMemo(() => {
    const out = []
    for (const it of items.slice(0, count)) {
      const label = dayLabel(it.createdAt)
      if (out.at(-1)?.label !== label) out.push({ label, items: [] })
      out.at(-1).items.push(it)
    }
    return out
  }, [items, count])

  const onTabKey = (e) => {
    const step = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0
    if (!step) return
    const next = TABS[(TABS.findIndex((t) => t.key === tab) + step + TABS.length) % TABS.length].key
    setTab(next)
    e.currentTarget.querySelector(`[data-tab="${next}"]`)?.focus()
  }

  const footer = tab === 'link' ? (
    <button type="button" className="btn btn-secondary lib-all" onClick={allLinks ? () => setAllLinks(false) : showAllLinks} disabled={!data}>
      {allLinks ? '이 채팅방 링크만 보기' : '링크 전체 보기'}
    </button>
  ) : onShowInCloud && (
    <button type="button" className="btn btn-secondary lib-all" onClick={onShowInCloud}>
      <Icon name="cloud" size={15} /> 팀 클라우드에서 전체 보기
    </button>
  )

  return (
    <Modal title={tab === 'link' && allLinks ? '모든 채팅방의 링크' : room.name} onClose={onClose} width={680} footer={footer || undefined}>
      <div className="lib">
        <div className="lib-top">
          <div className="lib-tabs" role="tablist" aria-label="모아보기" onKeyDown={onTabKey}>
            {TABS.map((t) => (
              <button key={t.key} type="button" role="tab" data-tab={t.key} aria-selected={tab === t.key} tabIndex={tab === t.key ? 0 : -1}
                className="lib-tab" onClick={() => setTab(t.key)}>{t.label}</button>
            ))}
          </div>
          <button type="button" className="icon-btn" aria-label={searching ? '검색 닫기' : '모아보기 검색'} aria-expanded={searching}
            onClick={() => { setSearching(!searching); setQ('') }}>
            <Icon name={searching ? 'close' : 'search'} size={17} />
          </button>
        </div>
        {searching && (
          <input className="lib-search" autoFocus value={q} onChange={(e) => setQ(e.target.value)} aria-label="모아보기 검색"
            placeholder={tab === 'link' ? '주소나 보낸 사람으로 찾기' : '파일 이름이나 보낸 사람으로 찾기'} />
        )}
        <div className="lib-body" ref={bodyRef} role="tabpanel" aria-label={TABS.find((t) => t.key === tab).label} tabIndex={0}>
          {error && <p className="error-banner" role="alert">{error}</p>}
          {!data && !error && <p className="lib-empty muted">불러오는 중…</p>}
          {data && items.length > 0 && <p className="lib-count num">{items.length.toLocaleString()}개</p>}
          {data && !items.length && <p className="lib-empty muted">{q.trim() ? '찾는 것이 없어요.' : EMPTY[tab]}</p>}
          {days.map((d) => (
            <section key={d.label}>
              <h3 className="lib-day num">{d.label}</h3>
              <div className={`lib-grid is-${tab}`}>
                {d.items.map((it) => (tab === 'link'
                  ? <LinkCard key={`${it.messageId}-${it.index}`} link={it} showRoom={allLinks} onJump={onJump} />
                  : tab === 'media'
                    ? <MediaTile key={it.messageId} item={it} onOpen={onOpenFile} />
                    : <FileRow key={it.messageId} item={it} onOpen={onOpenFile} onJump={() => onJump(room.id, it.messageId)} />))}
              </div>
            </section>
          ))}
          {items.length > count && <Sentinel key={`${tab}-${count}`} onSeen={() => setCount((n) => n + SHOW_STEP)} />}
        </div>
      </div>
    </Modal>
  )
}

/** 화면에 보이면 한 번 불러요 */
function useSeen(margin = '200px') {
  const ref = useRef(null)
  const [seen, setSeen] = useState(false)
  useEffect(() => {
    if (seen || !ref.current) return undefined
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) setSeen(true) },
      { root: ref.current.closest('.lib-body'), rootMargin: margin })
    io.observe(ref.current)
    return () => io.disconnect()
  }, [seen, margin])
  return [ref, seen]
}

function Sentinel({ onSeen }) {
  const [ref, seen] = useSeen('500px')
  const cb = useRef(onSeen)
  cb.current = onSeen
  useEffect(() => { if (seen) cb.current() }, [seen])
  return <div ref={ref} style={{ height: 1 }} aria-hidden="true" />
}

/** 사진·동영상 한 칸. 보일 때만 내용 주소를 받아요 */
function MediaTile({ item, onOpen }) {
  const f = item.file
  const video = isVideo(f)
  const [ref, seen] = useSeen()
  const [url, setUrl] = useState(null)
  const wanted = seen && (video || f.sizeBytes <= MAX_THUMB)
  useEffect(() => {
    if (!wanted) return undefined
    let alive = true
    get(`/api/files/${f.id}/links`).then((l) => { if (alive) setUrl(l.previewUrl) }).catch(() => {})
    return () => { alive = false }
  }, [wanted, f.id])
  return (
    <button type="button" ref={ref} className="lib-media" onClick={() => onOpen(f)} aria-label={`${f.name} 미리보기`} title={f.name}>
      {!url ? <FileTypeIcon name={f.name} size={44} />
        : video ? <video src={`${url}#t=0.1`} preload="metadata" muted playsInline tabIndex={-1} onError={() => setUrl(null)} />
          : <img src={url} alt="" decoding="async" onError={() => setUrl(null)} />}
      {video && <span className="lib-play" aria-hidden="true"><Icon name="play" size={16} /></span>}
    </button>
  )
}

function FileRow({ item, onOpen, onJump }) {
  const f = item.file
  return (
    <div className="lib-file">
      <button type="button" className="lib-file-main" onClick={() => onOpen(f)} title={`${f.name} 미리보기`}>
        <FileTypeIcon name={f.name} size={36} />
        <span className="lib-file-text">
          <b>{f.name}</b>
          <small className="num">{[formatBytes(f.sizeBytes), item.sender?.name].filter(Boolean).join(' · ')}</small>
        </span>
      </button>
      <JumpButton onClick={onJump} />
    </div>
  )
}

function JumpButton({ onClick }) {
  return (
    <button type="button" className="icon-btn lib-jump" onClick={onClick} aria-label="대화에서 보기" title="대화에서 보기">
      <Icon name="chat" size={15} />
    </button>
  )
}

/** 링크 카드. 제목·설명·그림은 보일 때 서버가 읽어 주고, 못 읽으면 주소와 첫 글자로 보여 줘요 */
function LinkCard({ link, showRoom, onJump }) {
  const navigate = useNavigate()
  const [ref, seen] = useSeen()
  const [info, setInfo] = useState(null)
  const [badImage, setBadImage] = useState(false)
  useEffect(() => {
    if (!seen) return undefined
    let alive = true
    get(`/api/messages/${link.messageId}/links/${link.index}/preview`).then((p) => { if (alive) setInfo(p) }).catch(() => {})
    return () => { alive = false }
  }, [seen, link.messageId, link.index])

  let host = link.url
  let inside = null
  try {
    const u = new URL(link.url)
    host = u.hostname
    if (u.origin === window.location.origin) inside = `${u.pathname}${u.search}${u.hash}`
  } catch { /* 이상한 주소는 그대로 보여 줘요 */ }
  const name = host.replace(/^www\./, '')
  return (
    <article className="lib-link" ref={ref}>
      <a href={link.url} target="_blank" rel="noopener noreferrer" title={link.url}
        onClick={(e) => {
          // 우리 앱 주소는 새 탭 대신 이 창에서 (채팅 속 링크와 같아요)
          if (inside && !e.ctrlKey && !e.metaKey && !e.shiftKey && e.button === 0) {
            e.preventDefault()
            navigate(inside)
          }
        }}>
        <span className="lib-link-pic">
          {info?.imageUrl && !badImage
            ? <img src={info.imageUrl} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer" onError={() => setBadImage(true)} />
            : <span aria-hidden="true">{(name[0] ?? '?').toUpperCase()}</span>}
        </span>
        <span className="lib-link-text">
          <b>{info?.title || name}</b>
          {info?.description && <span className="lib-link-desc">{info.description}</span>}
          <small>{info?.title ? name : link.url.replace(/^https?:\/\//, '')}</small>
        </span>
      </a>
      <div className="lib-link-foot">
        <small>{[showRoom ? link.roomName : null, link.sender?.name].filter(Boolean).join(' · ')}</small>
        <JumpButton onClick={() => onJump(link.roomId, link.messageId)} />
      </div>
    </article>
  )
}
