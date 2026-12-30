import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { get, post, upload } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import { avatarColors, formatDay, formatFull, formatTime, sameDay } from '../../../format.js'
import { onStatus, subscribe } from '../../../realtime.js'
import { askReport, ReportButton, reportItem } from '../report/ReportDialog.jsx'
import Icon from '../../../components/Icon.jsx'
import Modal from '../../../components/Modal.jsx'
import { useInfinite } from '../common/infinite.jsx'
import { QUOTE_STATUS } from '../common/codes.js'
import { keep, recall } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { isStudioPath, workerMessages } from '../common/studioPaths.js'
import { ErrorBanner, Money, StatusBadge } from '../common/parts.jsx'
import QuoteFormModal from '../common/QuoteFormModal.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { menuScope, mergeRefs } from '../../../components/AppContextMenu.jsx'
import MessageSkeleton from '../../../components/MessageSkeleton.jsx'

/**
 * 마켓 메시지 (/messages?thread=ID, 작업자 메뉴에서 열면 ?as=worker 도 붙어요): 왼쪽 대화방 목록, 오른쪽 대화 + 견적.
 * 새 메시지는 웹소켓(/user/queue/market)으로 바로 보여요.
 * 대화방 목록은 아래로 스크롤하면, 대화는 위로 스크롤하면 더 불러와요.
 */
const THREAD_PAGE = 30
const MESSAGE_PAGE = 50

/** id 가 겹치면 앞(새 것)을 남기고 합쳐요 */
function mergeById(first, rest) {
  const seen = new Set(first.map((x) => x.id))
  return [...first, ...rest.filter((x) => !seen.has(x.id))]
}

/** 연결이 끊겼다 다시 붙었을 때 fn (그사이 놓친 것 받기) */
function onReconnect(fn) {
  let was = null
  return onStatus((s) => {
    if (s !== 'connected') { if (was === 'connected') was = 'lost'; return }
    if (was === 'lost') fn()
    was = 'connected'
  })
}

/* ── 대화방을 옮길 때 부드럽게 ─────────────────────────── */

const lessMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches

/** 떠나는 방의 마지막 모습을 그 자리에 잠깐 겹쳐 두고 서서히 지워요 (빈 화면이 번쩍이지 않게). 보기만 하는 복사본이에요 */
function leaveGhost(el, scrollTop) {
  const box = el?.parentElement
  if (!box || !el.animate || lessMotion()) return
  const a = el.getBoundingClientRect()
  const b = box.getBoundingClientRect()
  const ghost = el.cloneNode(true)
  ghost.classList.add('is-ghost')
  ghost.setAttribute('aria-hidden', 'true')
  ghost.inert = true
  Object.assign(ghost.style, { left: `${a.left - b.left}px`, top: `${a.top - b.top}px`, width: `${a.width}px`, height: `${a.height}px` })
  box.querySelectorAll(':scope > .is-ghost').forEach((g) => g.remove()) // 빠르게 옮겨 다녀도 한 장만
  box.appendChild(ghost)
  const body = ghost.querySelector('.mk-chat-body')
  if (body) body.scrollTop = scrollTop
  const anim = ghost.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 220, easing: 'ease-out', fill: 'forwards' })
  anim.onfinish = () => ghost.remove()
  setTimeout(() => ghost.remove(), 500) // 창이 뒤에 있어 움직임이 멈춰도 남지 않게
}

/** 새로 연 방의 대화가 살짝 떠오르며 나타나요 */
function riseIn(el) {
  if (!el?.animate || lessMotion()) return
  el.animate([{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { duration: 280, easing: 'cubic-bezier(.2, .7, .2, 1)' })
}

export default function MessagesPage() {
  const user = useLoginUser()
  const [params, setParams] = useSearchParams()
  const threadId = Number(params.get('thread')) || null
  const [threads, setThreads] = useState(() => recall('threads'))
  const old = useRef(threads !== null) // 아까 본 목록이면 합치지 않고 통째로 바꿔요 (그사이 나간 방이 남지 않게)
  const [nextPage, setNextPage] = useState(1)
  const [hasMore, setHasMore] = useState(false)
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreFailed, setMoreFailed] = useState(false)
  const [error, setError] = useState('')

  // 첫 묶음을 새로 받아 위에 합쳐요 (이미 더 불러온 아래쪽은 그대로)
  // 방금 나간 방: 나가기 전에 보낸 목록 요청이 늦게 와도 다시 끼지 않게 (id → 나간 시각)
  const leftAt = useRef(new Map())
  const fresh = (list, started) => list.filter((t) => !(leftAt.current.get(t.id) >= started))
  const loadThreads = useCallback(() => {
    const started = Date.now()
    get(`/api/market/threads?page=0&size=${THREAD_PAGE}`)
      .then((all) => {
        const list = fresh(all, started)
        const swap = old.current
        old.current = false
        setThreads((prev) => (prev && !swap ? mergeById(list, prev) : list))
        keep('threads', list)
        setHasMore((more) => (more || list.length === THREAD_PAGE))
      })
      .catch((e) => setError(e.message))
  }, [])
  useEffect(loadThreads, [loadThreads])

  const loadMore = () => {
    if (loadingMore || !hasMore) return
    setLoadingMore(true)
    const started = Date.now()
    get(`/api/market/threads?page=${nextPage}&size=${THREAD_PAGE}`)
      .then((all) => {
        setThreads((prev) => mergeById(prev ?? [], fresh(all, started)))
        setHasMore(all.length === THREAD_PAGE)
        setNextPage((p) => p + 1)
      })
      .catch((e) => {
        // 실패하면 자동으로 다시 부르지 않아요 (보이는 자리라 바로 또 불러 요청이 끝없이 쌓여요)
        setError(e.message)
        setMoreFailed(true)
      })
      .finally(() => setLoadingMore(false))
  }
  const retryMore = () => {
    setError('')
    setMoreFailed(false)
  }
  const sentinel = useInfinite(loadMore, hasMore && !loadingMore && !moreFailed)

  // 다른 방에 새 메시지가 오면 목록(안 읽은 개수·순서)을 새로 불러요
  useEffect(() => subscribe('/user/queue/market', (ev) => {
    if (ev.type === 'MESSAGE' || ev.type === 'READ') loadThreads()
  }), [loadThreads])

  useEffect(() => onReconnect(loadThreads), [loadThreads])

  // 나간 방은 이미 받아 둔 목록에서도 바로 빼요 (합치기는 있던 것을 남기니까)
  const removeFromList = useCallback((id) => {
    leftAt.current.set(id, Date.now())
    setThreads((prev) => prev && prev.filter((t) => t.id !== id))
  }, [])

  const open = (id) => setParams(params.get('as') === 'worker' ? { as: 'worker', thread: String(id) } : { thread: String(id) })
  const goTo = useNavigate()
  const [tints, setTint] = useThreadTints()
  const current = threads?.find((t) => t.id === threadId)
  const [query, setQuery] = useState('')
  const [onlyUnread, setOnlyUnread] = useState(false)
  const q = query.trim().toLowerCase()
  const shown = threads?.filter((t) => (!onlyUnread || t.unread > 0)
    && (!q || [t.counterpart, t.requestTitle, t.serviceTitle, t.contractTitle, t.lastBody].some((v) => v?.toLowerCase().includes(q))))
  const unreadCount = threads?.filter((t) => t.unread > 0).length ?? 0
  const groups = groupThreads(shown)
  /** 대화 한 줄. inGroup: 상품 이름이 위에 따로 있으면 사람 이름만, 혼자면 상품 이름을 앞세워요 */
  const row = (t, title, inGroup) => (
    <button key={t.id} type="button" onClick={() => open(t.id)} aria-current={t.id === threadId ? 'true' : undefined}
      ref={menuScope(() => ({
        title: t.counterpart,
        items: [
          { key: 'th-open', label: '대화 열기', icon: 'chat', onSelect: () => open(t.id) },
          t.requestId && { key: 'th-req', label: '의뢰 보기', icon: 'file', onSelect: () => goTo(`/market/requests/${t.requestId}`, { state: { mine: t.myRole === 'CLIENT' } }) },
          t.contractId && { key: 'th-con', label: '외주 진행 보기', icon: 'eye', onSelect: () => goTo(`/contracts/${t.contractId}`) },
        ],
      }))}
      className={`mk-thread${t.id === threadId ? ' is-on' : ''}${tints[t.id] ? ' has-tint' : ''}`}
      style={tints[t.id] ? { '--thread-tint': tints[t.id] } : undefined}>
      <span className="mk-thread-main">
        <span className="mk-thread-top">
          <strong className="mk-thread-name">{inGroup || !title ? t.counterpart : title}</strong>
          {t.contractId && <span className={`mk-ctx-tag${t.contractStatus === 'COMPLETED' ? '' : ' is-work'}`}>{t.contractStatus === 'COMPLETED' ? '외주 완료' : '외주'}</span>}
          <span className="mk-thread-time">{listTime(t.lastAt)}</span>
        </span>
        <span className="mk-thread-bottom">
          <span className="mk-thread-last">
            {!inGroup && title && <><b>{t.counterpart}</b> · </>}
            {t.lastBody || '아직 메시지가 없어요'}
          </span>
          {t.unread > 0 && t.id !== threadId && <span className="mk-unread num">{t.unread > 99 ? '99+' : t.unread}</span>}
        </span>
      </span>
    </button>
  )

  return (
    <MarketShell flush>
      <ErrorBanner error={error} />
      <div className={`mk-msg-layout${threadId ? ' has-open' : ''}`}>
        <aside className="mk-inbox">
          <div className="mk-inbox-head">
            <h1>채팅</h1>
            <div className="mk-inbox-search">
              <Icon name="search" size={15} />
              <input className="mk-bare" type="search" value={query} maxLength={50} placeholder="이름·제목·내용 검색" aria-label="대화방 검색"
                onChange={(e) => setQuery(e.target.value)} />
            </div>
            <div className="mk-inbox-tabs" role="tablist" aria-label="대화방 거르기">
              <button type="button" role="tab" aria-selected={!onlyUnread} onClick={() => setOnlyUnread(false)}>전체</button>
              <button type="button" role="tab" aria-selected={onlyUnread} onClick={() => setOnlyUnread(true)}>
                안 읽음{unreadCount > 0 && <span className="num"> {unreadCount}</span>}
              </button>
            </div>
          </div>
        <div className="mk-threads">
          {threads?.length === 0 && (
            <div className="mk-inbox-empty"><Icon name="chat" size={22} /><p>아직 대화가 없어요</p><small>궁금한 서비스나 의뢰가 있으면 편하게 물어보세요.</small></div>
          )}
          {threads?.length > 0 && shown.length === 0 && (
            <div className="mk-inbox-empty"><p>{onlyUnread && !q ? '안 읽은 대화가 없어요' : '찾는 대화가 없어요'}</p></div>
          )}
          {groups.map((g) => (g.threads.length === 1 ? row(g.threads[0], g.title, false) : (
            <section key={g.key} className="mk-tgroup" aria-label={g.title}>
              <h2><span className="mk-tgroup-title">{g.title}</span><span className="num">대화 {g.threads.length}개</span></h2>
              {g.threads.map((t) => row(t, g.title, true))}
            </section>
          )))}
          {hasMore && (moreFailed
            ? <div className="mk-more muted small"><button type="button" className="btn btn-ghost btn-sm" onClick={retryMore}>다시 불러오기</button></div>
            : <div ref={sentinel} className="mk-more muted small">{loadingMore ? '더 불러오는 중…' : ''}</div>)}
        </div>
        </aside>
        {threadId ? (
          <Conversation key={threadId} threadId={threadId} preview={current} me={user?.id} onChanged={loadThreads} onLeft={removeFromList} tint={tints[threadId]}
            tools={current && (
              <ThreadTintPicker name={current.counterpart} value={tints[current.id] ?? ''}
                onChange={(color) => setTint(current.id, color)} />
            )} />
        ) : (
          <div className="mk-chat"><div className="mk-chat-empty"><span className="mk-chat-empty-icon"><Icon name="chat" size={26} /></span><p>누구와 이야기할까요?</p><small>왼쪽에서 대화를 고르면 여기에 열려요</small></div></div>
        )}
      </div>
    </MarketShell>
  )
}

/** 대화방 위쪽에 보여 주는 외주의 지금 상태 */
const CONTRACT_NOW = { PENDING_PAYMENT: '결제 전', IN_PROGRESS: '외주 진행 중', COMPLETED: '외주 완료', CANCELLED: '외주 취소됨', DISPUTED: '관리자가 확인 중' }

/** 이 상태의 외주가 걸린 대화방은 지우기 전에 한 번 더 물어봐요 */
const WORKING = ['IN_PROGRESS', 'DISPUTED']

/** 대화방을 상품별로 묶어요. 순서는 받은 그대로 (최근에 이야기한 상품이 위로).
    프로필에서 바로 한 문의는 상품이 없으니 묶지 않고 사람 이름으로 보여요 */
function groupThreads(threads) {
  const groups = new Map()
  for (const t of threads ?? []) {
    const [key, title] = t.serviceId ? [`service-${t.serviceId}`, t.serviceTitle]
      : t.requestId ? [`request-${t.requestId}`, t.requestTitle]
        : t.contractId ? [`contract-${t.contractId}`, t.contractTitle] : [`thread-${t.id}`, null]
    if (!groups.has(key)) groups.set(key, { key, title, threads: [] })
    groups.get(key).threads.push(t)
  }
  return [...groups.values()]
}

/** 목록 시각: 오늘이면 시각, 아니면 날짜 */
function listTime(iso) {
  if (!iso) return ''
  if (sameDay(iso, new Date())) return formatTime(iso)
  const d = new Date(iso)
  return d.getFullYear() === new Date().getFullYear() ? formatDay(iso).replace(/\s*\(.+\)$/, '') : formatFull(iso).split(' ').slice(0, 3).join(' ')
}

/** 이름 첫 글자 아바타 */
function Avatar({ name, id, size = 40 }) {
  const [bg, fg] = avatarColors(id)
  return (
    <span className="mk-avatar" aria-hidden="true" style={{ width: size, height: size, background: bg, color: fg, fontSize: size * 0.4 }}>
      {(name ?? '?').trim().charAt(0) || '?'}
    </span>
  )
}

/* ── 대화방마다 색 고르기 ───────────────────────────────── */

const TINT_KEY = 'orbit.market.threadTints'
const TINTS = [
  { value: '', label: '기본' },
  { value: '#3b82f6', label: '파랑' },
  { value: '#22c55e', label: '초록' },
  { value: '#eab308', label: '노랑' },
  { value: '#f97316', label: '주황' },
  { value: '#ec4899', label: '분홍' },
  { value: '#8b5cf6', label: '보라' },
]
const isColor = (v) => /^#[0-9a-f]{6}$/i.test(v ?? '')

/** 말풍선에 쓰는 색: 고른 색에 흰색을 25% 섞어 살짝 연하게 */
const soften = (color) => `#${[1, 3, 5].map((i) => {
  const v = parseInt(color.slice(i, i + 2), 16)
  return Math.round(v + (255 - v) * 0.25).toString(16).padStart(2, '0')
}).join('')}`

/** 고른 색 위에서 더 잘 읽히는 글자색 (흰색·검정 중 명암비가 큰 쪽) */
function inkOn(color) {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const v = parseInt(color.slice(i, i + 2), 16) / 255
    return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4
  })
  const lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
  return 1.05 / (lum + 0.05) >= (lum + 0.05) / 0.05 ? '#fff' : '#000'
}

/** 대화방마다 고른 색 { [대화방 id]: '#rrggbb' }. 이 브라우저에 남겨서 다음에 와도 그대로예요 */
function readTints() {
  try {
    const raw = JSON.parse(localStorage.getItem(TINT_KEY) ?? '{}')
    return Object.fromEntries(Object.entries(raw ?? {}).filter(([, v]) => isColor(v)))
  } catch {
    return {}
  }
}

function useThreadTints() {
  const [tints, setTints] = useState(readTints)
  const change = useCallback((threadId, color) => {
    setTints((prev) => {
      const next = { ...prev }
      if (isColor(color)) next[threadId] = color
      else delete next[threadId]
      try {
        localStorage.setItem(TINT_KEY, JSON.stringify(next))
      } catch {
        // 저장이 막혀 있어도 지금 화면에서는 바뀌어요
      }
      return next
    })
  }, [])
  return [tints, change]
}

/** 지금 연 대화방의 색을 골라요. 대화 머리(대화방 삭제 옆)에 놓여요 (develop 은 왼쪽 메뉴 아래 #ws-topbar-slot 에 그려요) */
function ThreadTintPicker({ name, value, onChange }) {
  const custom = value && !TINTS.some((t) => t.value === value)
  return (
    <div className="mk-tint" role="radiogroup" aria-label={`${name} 대화방 색`} title="대화방 색">
      <span className="mk-tint-label">'{name}' 대화방 색</span>
      {TINTS.map((t) => (
        <button key={t.value || 'none'} type="button" role="radio" aria-checked={value === t.value}
          className={`mk-tint-swatch${t.value ? '' : ' is-none'}${value === t.value ? ' is-on' : ''}`}
          style={t.value ? { '--sw': t.value } : undefined}
          title={t.label} aria-label={t.label} onClick={() => onChange(t.value)} />
      ))}
      <label className={`mk-tint-swatch is-custom${custom ? ' is-on' : ''}`} title="직접 고르기"
        style={custom ? { '--sw': value } : undefined}>
        <input type="color" value={value || '#3b82f6'} aria-label="색 직접 고르기"
          onChange={(e) => onChange(e.target.value)} />
      </label>
    </div>
  )
}

/* ── 사진·영상 보내기 ─────────────────────────────────── */

const IMAGE_TYPES = ['image/png', 'image/jpeg', 'image/gif', 'image/webp']
const VIDEO_TYPES = ['video/mp4', 'video/webm', 'video/quicktime']
const MAX_IMAGE = 10 * 1024 * 1024
const MAX_VIDEO = 50 * 1024 * 1024

/** 보내기 전에 화면에서 먼저 걸러요 (서버도 파일 앞부분으로 다시 확인해요) */
const EXT_TYPES = { png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp',
  mp4: 'video/mp4', webm: 'video/webm', mov: 'video/quicktime' }
/** 브라우저가 종류를 비워 주면(Windows 의 .mov 등) 확장자로 봐요 */
const typeOf = (f) => f.type || EXT_TYPES[f.name.split('.').pop()?.toLowerCase()] || ''

function checkFile(f) {
  const type = typeOf(f)
  const video = VIDEO_TYPES.includes(type)
  if (!video && !IMAGE_TYPES.includes(type)) return `${f.name}: 사진(PNG·JPG·GIF·WEBP)이나 영상(MP4·WEBM·MOV)만 보낼 수 있어요`
  if (f.size > (video ? MAX_VIDEO : MAX_IMAGE)) return `${f.name}: ${video ? '영상은 50MB' : '사진은 10MB'} 까지 보낼 수 있어요`
  return null
}

/** 메시지에 붙은 사진·영상. 사진은 누르면 새 창에서 크게 보여요 */
function MessageMedia({ file, onLoad }) {
  // 주소가 새로 오면(서명 갱신) 다시 시도해요
  const [brokenUrl, setBrokenUrl] = useState(null)
  const broken = brokenUrl === file.url
  const setBroken = () => setBrokenUrl(file.url)
  if (broken) return <div className="mk-media-broken muted small">파일을 열 수 없어요. 화면을 새로 고쳐 주세요.</div>
  if (file.kind === 'VIDEO') {
    return (
      <video className="mk-media" src={file.url} controls preload="metadata" onLoadedMetadata={onLoad}
        onError={() => setBroken(true)} aria-label={file.name} />
    )
  }
  return (
    <a className="mk-media-link" href={file.url} target="_blank" rel="noreferrer" title={`${file.name} 크게 보기`}>
      <img className="mk-media" src={file.url} alt={file.name} loading="lazy" onLoad={onLoad} onError={() => setBroken(true)} />
    </a>
  )
}

/** 견적을 보낼 때 남는 알림 메시지 ("📄 견적을 보냈어요: 제목 · 금액 · 기간") */
const QUOTE_NOTE = '📄 견적을 보냈어요'

/**
 * 견적마다 그 견적을 보낸 메시지를 찾아요 (견적 카드를 그 메시지 바로 밑에 붙이려고).
 * 견적과 알림 메시지는 같은 순간에 만들어져서, 제목이 같고 견적보다 늦지 않은 첫 알림 메시지를 짝으로 봐요.
 * 짝이 없는 견적(예: 아직 안 불러온 옛 메시지)은 위쪽에 따로 보여요.
 */
function matchQuotes(quotes, messages) {
  const byMessage = new Map()
  const used = new Set()
  const notes = messages.filter((m) => m.body?.startsWith(QUOTE_NOTE))
  for (const q of [...quotes].sort((a, b) => a.id - b.id)) {
    const at = new Date(q.createdAt).getTime() - 5000
    const note = notes.find((m) => !used.has(m.id) && m.body.includes(q.title) && new Date(m.createdAt).getTime() >= at)
    if (note) {
      used.add(note.id)
      byMessage.set(note.id, q)
    }
  }
  const placed = new Set([...byMessage.values()].map((q) => q.id))
  return { byMessage, loose: quotes.filter((q) => !placed.has(q.id)) }
}

/** @param preview 목록에 있던 이 방 정보. 상세를 받기 전에도 이름·의뢰 제목이 바로 보여요 */
function Conversation({ threadId, preview, me, onChanged, onLeft, tools, tint }) {
  const navigate = useNavigate()
  const location = useLocation()
  const listUrl = isStudioPath(location.pathname, location.search) ? workerMessages() : '/messages' // 보던 메뉴(마켓·작업자)에 머물러요
  const [params, setParams] = useSearchParams()
  const [detail, setDetail] = useState(null)
  const [messages, setMessages] = useState([])
  // 첫 메시지들을 다 불러왔는지. 그전에는 "먼저 인사를 건네 보세요"를 보이지 않아요
  const [loaded, setLoaded] = useState(false)
  const [text, setText] = useState('')
  const [error, setError] = useState('')
  const [quoting, setQuoting] = useState(false) // true 또는 미리 채울 견적 초안
  const [hasOlder, setHasOlder] = useState(false)
  const [loadingOlder, setLoadingOlder] = useState(false)
  const [leaving, setLeaving] = useState(false)
  const [sending, setSending] = useState(null) // 올리는 중: { name, progress }
  const alive = useRef(true)
  const uploading = useRef(null) // 지금 올리는 파일의 abort
  const olderBusy = useRef(false)
  useEffect(() => {
    alive.current = true
    // 다른 방으로 옮기거나 화면을 떠나면 올리던 파일을 멈춰요 (남은 파일이 이전 방으로 가지 않게)
    return () => {
      alive.current = false
      uploading.current?.abort()
    }
  }, [])
  const bodyRef = useRef(null)
  const chatRef = useRef(null)
  const shown = useRef(false) // 대화가 화면에 나온 뒤에만 겹쳐 지워요 (불러오는 중에 옮기면 겹칠 것이 없어요)
  useLayoutEffect(() => {
    const el = chatRef.current
    const body = bodyRef.current
    return () => { if (shown.current) leaveGhost(el, body?.scrollTop ?? 0) }
  }, [])
  const fileRef = useRef(null)
  const textRef = useRef(null)
  // 글이 길어지면 입력칸이 5줄까지 늘어나고, 보내면 다시 한 줄로
  useLayoutEffect(() => {
    const el = textRef.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 132)}px`
  }, [text])
  const keep = useRef(null) // 앞의 메시지를 붙이기 전 스크롤 위치
  const lastId = useRef(null)
  const stick = useRef(true) // 맨 아래(마지막 메시지)를 보는 중인지. 방을 열면 늘 맨 아래부터예요
  const lastTop = useRef(0)

  const loadDetail = useCallback(() => (
    get(`/api/market/threads/${threadId}`).then(setDetail).catch((e) => setError(e.message))
  ), [threadId])

  const markRead = useCallback(() => {
    post(`/api/market/threads/${threadId}/read`).then((r) => r.updated > 0 && onChanged()).catch(() => {})
  }, [threadId, onChanged])

  useEffect(() => {
    loadDetail()
    get(`/api/market/threads/${threadId}/messages?size=${MESSAGE_PAGE}`)
      .then((list) => {
        if (!alive.current) return // 그사이 다른 방으로 옮겼으면 이 방을 읽음으로 하지 않아요
        setMessages(list)
        setHasOlder(list.length === MESSAGE_PAGE)
        setLoaded(true)
        markRead()
      })
      .catch((e) => {
        setError(e.message)
        setLoaded(true) // 뼈대가 계속 돌지 않게
      })
  }, [threadId, loadDetail, markRead])

  // 다 불러오면 대화가 살짝 떠올라요 (툭 바뀌지 않게). 그려지기 전에 시작해야 번쩍이지 않아요
  useLayoutEffect(() => {
    if (!loaded) return
    shown.current = true
    riseIn(bodyRef.current)
  }, [loaded])

  // 내가 의뢰인 쪽인지 (팀 대화방에서는 같은 팀원 메시지도 내 쪽이에요)
  const clientSide = useRef(null)
  const t = detail?.thread ?? preview
  clientSide.current = t ? t.myRole === 'CLIENT' : null
  const fromMySide = (m) => (clientSide.current == null ? m.senderId === me : m.fromClient === clientSide.current)

  // 이 방의 새 메시지
  useEffect(() => subscribe('/user/queue/market', (ev) => {
    if (ev.threadId !== threadId) return
    if (ev.type === 'MESSAGE') {
      setMessages((prev) => (prev.some((m) => m.id === ev.message.id) ? prev : [...prev, ev.message]))
      if (!fromMySide(ev.message)) markRead()
    }
    if (ev.type === 'QUOTE') loadDetail()
    if (ev.type === 'READ') {
      // 상대가 읽었으면 내 메시지의 읽음 표시를 새로
      // (최근 100개만 받아서 이미 있는 메시지의 읽음만 바꿔요. 위로 더 불러온 건 그대로)
      get(`/api/market/threads/${threadId}/messages?size=100`).then((fresh) => {
        const byId = new Map(fresh.map((m) => [m.id, m]))
        setMessages((prev) => prev.map((m) => byId.get(m.id) ?? m))
      }).catch(() => {})
    }
  }), [threadId, me, markRead, loadDetail])

  useEffect(() => onReconnect(() => {
    loadDetail()
    get(`/api/market/threads/${threadId}/messages?size=100`).then((fresh) => {
      setMessages((prev) => [...new Map([...prev, ...fresh].map((m) => [m.id, m])).values()].sort((a, b) => a.id - b.id))
      markRead()
    }).catch(() => {})
  }), [threadId, loadDetail, markRead])

  /** 위로 스크롤하면 더 앞의 메시지 */
  const loadOlder = () => {
    if (olderBusy.current || !hasOlder || messages.length === 0) return
    olderBusy.current = true // 스크롤 이벤트가 몰려도 한 번만
    const el = bodyRef.current
    setLoadingOlder(true)
    get(`/api/market/threads/${threadId}/messages?before=${messages[0].id}&size=${MESSAGE_PAGE}`)
      .then((list) => {
        if (el) keep.current = { height: el.scrollHeight, top: el.scrollTop }
        setMessages((prev) => [...list.filter((m) => !prev.some((p) => p.id === m.id)), ...prev])
        setHasOlder(list.length === MESSAGE_PAGE)
      })
      .catch((e) => setError(e.message))
      .finally(() => {
        olderBusy.current = false
        setLoadingOlder(false)
      })
  }

  useLayoutEffect(() => {
    const el = bodyRef.current
    if (!el) return
    if (keep.current) {
      // 앞에 붙인 만큼 내려서 보던 자리를 그대로
      el.scrollTop = el.scrollHeight - keep.current.height + keep.current.top
      keep.current = null
      return
    }
    const last = messages.at(-1)?.id ?? null
    if (last !== lastId.current) { // 새 메시지가 왔을 때만 맨 아래로
      stick.current = true
      el.scrollTop = el.scrollHeight
    }
    lastId.current = last
  }, [messages])

  // 견적 카드·사진·영상이 늦게 그려져 높이가 바뀌어도, 맨 아래를 보던 중이면 맨 아래에 붙어 있어요
  const stickToBottom = useCallback(() => {
    const el = bodyRef.current
    if (el && stick.current && !keep.current) el.scrollTop = el.scrollHeight
  }, [])
  useLayoutEffect(stickToBottom, [detail, stickToBottom]) // 견적은 메시지보다 늦게 와요. 화면에 그려지기 전에 바로 맞춰요
  useEffect(() => {
    const el = bodyRef.current
    if (!el || typeof ResizeObserver === 'undefined') return undefined
    const ro = new ResizeObserver(stickToBottom)
    ro.observe(el)
    Array.from(el.children).forEach((c) => ro.observe(c))
    return () => ro.disconnect()
  }, [messages, loaded, stickToBottom])

  const onScroll = (e) => {
    const el = e.currentTarget
    // 위로 올렸을 때만 떼요 (아래에 내용이 늘어 멀어진 것은 스크롤한 게 아니에요)
    if (el.scrollHeight - el.scrollTop - el.clientHeight < 80) stick.current = true
    else if (el.scrollTop < lastTop.current) stick.current = false
    lastTop.current = el.scrollTop
    if (el.scrollTop < 80) loadOlder()
  }

  /** 사진·영상 보내기: 고른 순서대로 하나씩 올려요 */
  const sendFiles = async (list) => {
    const files = [...(list ?? [])]
    if (!files.length || sending || uploading.current) return
    setError('')
    const bad = files.map(checkFile).find(Boolean)
    if (bad) {
      setError(bad)
      return
    }
    try {
      for (const f of files) {
        if (!alive.current) return
        setSending({ name: f.name, progress: 0 })
        // 종류가 비어 온 파일(.mov 등)은 확장자로 정한 종류를 붙여 보내요
        const typed = f.type ? f : new File([f], f.name, { type: typeOf(f) })
        const job = upload(`/api/market/threads/${threadId}/files`, typed, {},
          (p) => alive.current && setSending({ name: f.name, progress: p }))
        uploading.current = job
        const m = await job.promise
        if (!alive.current) return
        setMessages((prev) => (prev.some((x) => x.id === m.id) ? prev : [...prev, m]))
      }
      onChanged()
    } catch (err) {
      if (alive.current) setError(err.message)
    } finally {
      uploading.current = null
      if (alive.current) setSending(null)
    }
  }

  const posting = useRef(false) // 보내는 중에 또 누르면 같은 말이 두 번 가요
  const send = async (e) => {
    e?.preventDefault()
    const sentText = text
    const body = sentText.trim()
    if (!body || posting.current) return
    posting.current = true
    setError('')
    try {
      const m = await post(`/api/market/threads/${threadId}/messages`, { body })
      setMessages((prev) => (prev.some((x) => x.id === m.id) ? prev : [...prev, m]))
      // 보내는 동안 새로 친 글은 남겨요
      setText((cur) => (cur.startsWith(sentText) ? cur.slice(sentText.length) : cur))
      onChanged()
    } catch (err) {
      setError(err.message)
    } finally {
      posting.current = false
    }
  }

  /** 대화방 삭제(나가기): 내 목록에서만 숨겨요. 상대가 새 메시지를 보내면 다시 보여요 */
  const removeThread = async () => {
    setLeaving(false)
    try {
      await post(`/api/market/threads/${threadId}/hide`)
      onLeft(threadId)
      onChanged()
      navigate(listUrl, { replace: true })
    } catch (err) {
      setError(err.message)
    }
  }

  // 나의 스튜디오에서 "견적 보내기" 로 들어오면 (?quote=1) 견적 창을 바로 열어요 (AI 초안이 있으면 채워서)
  const autoQuote = useRef(false)
  useEffect(() => {
    if (!detail || autoQuote.current || params.get('quote') !== '1') return
    autoQuote.current = true
    const next = new URLSearchParams(params)
    next.delete('quote')
    setParams(next, { replace: true, state: null })
    const th = detail.thread
    if (th.myRole === 'CLIENT' || th.contractId || th.requestId) return
    if (detail.quotes.some((q) => q.status === 'SENT')) {
      setError('이미 보낸 견적이 의뢰인의 답을 기다리고 있어요. 아래 대화에서 확인해 주세요.')
      return
    }
    setQuoting(location.state?.quoteDraft ?? true)
  }, [detail, params, setParams, location.state])

  const quoteActing = useRef(false) // 수락·거절 요청이 가는 동안 또 보내지 않게
  const quoteAction = async (q, action) => {
    if (quoteActing.current) return
    quoteActing.current = true
    setError('')
    try {
      const r = await post(`/api/market/quotes/${q.id}/${action}`)
      if (action === 'accept') {
        navigate(`/market/pay/${encodeURIComponent(r.orderId)}`)
        return
      }
      await loadDetail()
    } catch (err) {
      setError(err.message)
    } finally {
      quoteActing.current = false
    }
  }

  const working = WORKING.includes(t?.contractStatus)
  const leaveAfterReport = working ? () => setLeaving(true) : removeThread
  const threadReport = { type: 'THREAD', id: threadId, label: `${t?.counterpart ?? '상대'}님과의 대화`, onLeave: leaveAfterReport }
  const isClient = t?.myRole === 'CLIENT'
  const pendingQuote = detail?.quotes.find((q) => q.status === 'SENT')
  const applyEdit = () => navigate(`/market/requests/${t.requestId}`, { state: { applyProfileId: t.profile?.id } })
  const { byMessage, loose } = matchQuotes(detail?.quotes ?? [], messages)
  return (
    <div className={`mk-chat${tint ? ' has-tint' : ''}`} style={tint ? { '--bubble-tint': soften(tint), '--bubble-ink': inkOn(soften(tint)) } : undefined}
      ref={mergeRefs(chatRef, menuScope((target) => (target.closest('.mk-quote') ? null : {
      title: t?.counterpart ?? '대화',
      items: [
        // 마켓 의뢰 대화방은 견적 대신 지원서로 조건을 보내요 (의뢰인이 지원 비교에서 나란히 보고 골라요)
        t && !isClient && !t.contractId && t.requestId && { key: 'ch-apply', label: '견적서 열기', icon: 'edit', onSelect: applyEdit },
        t && !isClient && !t.contractId && !t.requestId && { key: 'ch-quote', label: pendingQuote ? '견적 답 기다리는 중' : '견적 보내기', icon: 'send', disabled: !detail || !!pendingQuote, onSelect: () => setQuoting(true) },
        t?.requestId && { key: 'ch-req', label: '의뢰 보기', icon: 'file', onSelect: () => navigate(`/market/requests/${t.requestId}`) },
        t?.contractId && { key: 'ch-con', label: '외주 진행 보기', icon: 'eye', onSelect: () => navigate(`/contracts/${t.contractId}`) },
        hasOlder && { key: 'ch-older', label: '이전 메시지 더 보기', icon: 'history', disabled: loadingOlder, onSelect: loadOlder },
        { key: 'ch-file', label: '파일 보내기', icon: 'clip', disabled: !!sending, onSelect: () => fileRef.current?.click() },
        { divider: true },
        t && reportItem(threadReport),
        t && { key: 'ch-del', label: '대화방 삭제', icon: 'trash', danger: true, onSelect: () => setLeaving(true) },
      ],
    })))}>
      <div className="mk-chat-head">
        <div className="mk-chat-bar">
          <Link className="mk-chat-back" to={listUrl} aria-label="대화방 목록으로"><Icon name="chevronLeft" size={18} /></Link>
          {t && <Avatar name={t.counterpart} id={t.profile?.id ?? t.clientId} size={38} />}
          <div className="mk-chat-who">
            <strong>{t?.counterpart ?? '\u00a0'}</strong>
            {t && (
              <span className="mk-chat-ctx">
                {/* 지금 단계 하나만: 외주가 시작됐으면 외주, 아니면 문의한 의뢰·서비스 */}
                {t.contractId ? (
                  <Link to={`/contracts/${t.contractId}`}><b className={t.contractStatus === 'COMPLETED' ? 'is-done' : undefined}>{CONTRACT_NOW[t.contractStatus] ?? '외주'}</b> · {t.contractTitle}</Link>
                ) : t.requestId ? <Link to={`/market/requests/${t.requestId}`} state={{ mine: isClient }}>의뢰 · {t.requestTitle}</Link>
                  : t.serviceId ? <Link to={`/market/services/${t.serviceId}`}>서비스 · {t.serviceTitle}</Link>
                    : <span className="muted">{isClient ? '전문가' : '의뢰인'}</span>}
              </span>
            )}
          </div>
          {tools}
          <div className="mk-chat-tools">
            {t && !isClient && !t.contractId && t.requestId && (
              <button type="button" className="btn btn-sm btn-primary" onClick={applyEdit}
                title="이 의뢰의 견적은 의뢰 화면에서 보내거나 고쳐요">견적서 열기</button>
            )}
            {t && !isClient && !t.contractId && !t.requestId && (
              <button type="button" className="btn btn-sm btn-primary" disabled={!detail || !!pendingQuote} onClick={() => setQuoting(true)}
                title={pendingQuote ? '보낸 견적이 의뢰인의 답을 기다리고 있어요' : undefined}>
                {pendingQuote ? '견적 답 기다리는 중' : '견적 보내기'}
              </button>
            )}
            {t && (
              <button type="button" className="mk-icon-btn mk-chat-del" onClick={() => askReport(threadReport)} title="대화방 신고하기" aria-label="대화방 신고하기">
                <Icon name="flag" size={19} />
              </button>
            )}
            {t && (
              <button type="button" className="mk-icon-btn mk-chat-del" onClick={() => setLeaving(true)}
                title="대화방 삭제 (내 목록에서만 지워요. 상대에게는 그대로 보여요)" aria-label="대화방 삭제">
                <Icon name="trash" size={20} />
              </button>
            )}
          </div>
        </div>
        <ErrorBanner error={error} />
        {loose.length > 0 && (
          <div className="mk-steps" style={{ marginTop: 10 }}>
            {loose.map((q) => <QuoteCard key={q.id} q={q} isClient={isClient} onAction={quoteAction} />)}
          </div>
        )}
      </div>

      <div className="mk-chat-body" ref={bodyRef} onScroll={onScroll}>
        {hasOlder && (
          <div className="mk-more muted small">
            {loadingOlder ? '이전 메시지 불러오는 중…' : '위로 올리면 이전 메시지가 나와요'}
          </div>
        )}
        {!loaded ? <MessageSkeleton /> : messages.length === 0 && (
          <div className="mk-chat-first"><span className="mk-chat-empty-icon"><Icon name="chat" size={22} /></span><p>먼저 인사를 건네 보세요</p></div>
        )}
        {messages.map((m, i) => {
          const mine = fromMySide(m) // 같은 팀원이 보낸 것도 오른쪽
          const self = m.senderId === me
          const prev = messages[i - 1]
          const next = messages[i + 1]
          const newDay = !prev || !sameDay(prev.createdAt, m.createdAt)
          // 같은 사람이 5분 안에 이어 보낸 말은 한 묶음: 이름은 처음에, 시각은 끝에만
          const joins = (a, b) => a && b && a.senderId === b.senderId && sameDay(a.createdAt, b.createdAt)
            && Math.abs(new Date(b.createdAt) - new Date(a.createdAt)) < 5 * 60 * 1000
          const first = newDay || !joins(prev, m) || byMessage.has(prev?.id)
          const last = !joins(m, next) || byMessage.has(m.id) || (next && !sameDay(m.createdAt, next.createdAt))
          // 받은 메시지만 신고할 수 있어요 (내 쪽에서 보낸 것은 빼요)
          const report = clientSide.current != null && !mine && m.senderId ? { type: 'MESSAGE', id: m.id, label: m.body || m.file?.name, onLeave: leaveAfterReport } : null
          return (
            <div key={m.id} ref={report ? menuScope(() => ({ title: m.senderName ?? '메시지', items: [reportItem(report)] })) : undefined}
              className={`mk-msg${mine ? ' is-mine' : ''}${first ? ' is-first' : ''}${last ? ' is-last' : ''}`}>
              {newDay && <div className="mk-day"><span>{formatDay(m.createdAt)}</span></div>}
              {first && !self && <div className="mk-msg-name">{m.senderName ?? '알 수 없음'}</div>}
              {m.file && (
                <div className={`mk-media-wrap${mine ? ' is-mine' : ''}`}>
                  <MessageMedia file={m.file} onLoad={stickToBottom} />
                  {report && !m.body && <ReportButton {...report} icon />}
                </div>
              )}
              {m.body && (
                <div className="mk-msg-row">
                  <div className={`mk-bubble${mine ? ' is-mine' : ''}`} title={formatFull(m.createdAt)}>{m.body}</div>
                  {last && (
                    <span className="mk-msg-time">
                      {mine && m.readAt && <span className="mk-read">읽음</span>}
                      {formatTime(m.createdAt)}
                    </span>
                  )}
                  {report && <ReportButton {...report} icon />}
                </div>
              )}
              {!m.body && last && (
                <span className="mk-msg-time is-alone">{mine && m.readAt && <span className="mk-read">읽음</span>}{formatTime(m.createdAt)}</span>
              )}
              {/* 견적을 보낸 메시지 밑에 그 견적 카드 (의뢰인에게는 수락·거절 버튼) */}
              {byMessage.has(m.id) && (
                <QuoteCard q={byMessage.get(m.id)} isClient={isClient} onAction={quoteAction} inline mine={mine} />
              )}
            </div>
          )
        })}
      </div>

      {sending && (
        <div className="mk-upload-bar" role="status">
          <span className="muted small">{sending.name} 보내는 중 {Math.round(sending.progress * 100)}%</span>
          <div className="mk-upload-track"><div style={{ width: `${Math.round(sending.progress * 100)}%` }} /></div>
        </div>
      )}
      <form className="mk-chat-foot" onSubmit={send}>
        <input ref={fileRef} type="file" hidden multiple accept={[...IMAGE_TYPES, ...VIDEO_TYPES, ...Object.keys(EXT_TYPES).map((e) => `.${e}`)].join(',')}
          onChange={(e) => {
            sendFiles(e.target.files)
            e.target.value = ''
          }} />
        <div className="mk-composer">
        <button type="button" className="mk-icon-btn mk-attach" onClick={() => fileRef.current?.click()}
          disabled={!!sending} title="사진·영상 보내기 (사진 10MB, 영상 50MB 까지)" aria-label="사진·영상 보내기">
          <Icon name="clip" size={18} />
        </button>
        <textarea className="mk-bare" value={text} maxLength={5000} rows={1} placeholder="메시지를 입력하세요 · Enter 보내기, Shift+Enter 줄바꿈"
          ref={textRef} onChange={(e) => setText(e.target.value)}
          onPaste={(e) => {
            const files = [...(e.clipboardData?.files ?? [])]
            if (files.length) {
              e.preventDefault()
              sendFiles(files)
            }
          }}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault()
              send()
            }
          }} />
        <button type="submit" className="mk-send" disabled={!text.trim()} aria-label="보내기" title="보내기">
          <Icon name="send" size={17} />
        </button>
        </div>
      </form>

      {leaving && (
        <Modal title={working ? '채팅방 삭제' : '대화방에서 나갈까요?'} width={380} onClose={() => setLeaving(false)}
          footer={(
            <>
              <button type="button" className="btn btn-secondary" onClick={() => setLeaving(false)}>취소</button>
              <button type="button" className="btn btn-danger-solid" onClick={removeThread}>{working ? '삭제' : '나가기'}</button>
            </>
          )}>
          {working && <p style={{ margin: '0 0 8px' }}>아직 외주 진행 중인 채팅방입니다. 삭제하시겠습니까?</p>}
          <p className="muted small" style={{ margin: 0 }}>
            내 목록에서만 사라지고 상대에게는 그대로 보여요. 상대가 새 메시지를 보내면 다시 나타나요.
          </p>
        </Modal>
      )}

      {quoting && (
        <QuoteFormModal defaultTitle={t?.requestTitle || t?.serviceTitle || ''} initial={typeof quoting === 'object' ? quoting : null}
          onClose={() => setQuoting(false)}
          onSubmit={async (body) => {
            await post(`/api/market/threads/${threadId}/quotes`, body)
            loadDetail()
          }} />
      )}
    </div>
  )
}

/** 견적 한 장. 의뢰인이고 답을 기다리는 견적이면 수락·거절 버튼이 있어요. inline 이면 대화 말풍선 밑에 붙어요 */
function QuoteCard({ q, isClient, onAction, inline = false, mine = false }) {
  const navigate = useNavigate()
  const expired = q.status === 'SENT' && q.expiresAt && new Date(q.expiresAt) < new Date()
  const open = isClient && q.status === 'SENT' && !expired
  const [acting, setActing] = useState(false)
  // 확인창이 떠 있거나 요청 중이면 버튼을 또 눌러도 무시해요
  const confirmThen = async (opts, action) => {
    if (acting) return
    setActing(true)
    try {
      if (await askConfirm(opts)) await onAction(q, action)
    } finally {
      setActing(false)
    }
  }
  const accept = () => confirmThen({ title: '견적 수락', description: `이 견적으로 외주를 맡길까요? (${q.price.toLocaleString()}원)`, confirmText: '수락' }, 'accept')
  const decline = () => confirmThen({ title: '견적 거절', description: '이 견적을 거절할까요?', confirmText: '거절', danger: true }, 'decline')
  return (
    <div className={`mk-quote${inline ? ' is-inline' : ''}${mine ? ' is-mine' : ''}`} ref={menuScope(() => ({
      title: q.title,
      items: [
        open && { key: 'qt-ok', label: '수락하고 결제하기', icon: 'check', onSelect: accept },
        open && { key: 'qt-no', label: '견적 거절', icon: 'close', danger: true, onSelect: decline },
        q.contractId && { key: 'qt-con', label: '외주 진행 보기', icon: 'eye', onSelect: () => navigate(`/contracts/${q.contractId}`) },
      ],
    }))}>
      <div className="row between wrap">
        <StatusBadge map={QUOTE_STATUS} value={expired ? 'EXPIRED' : q.status} />
        {q.expiresAt && q.status === 'SENT' && <span className="muted small">{formatFull(q.expiresAt)} 까지</span>}
      </div>
      <h4>{q.title}</h4>
      <div className="rq-meta">
        <span><Money value={q.price} /> · {q.days}일 · 무료 수정 {q.revisions}회</span>
        <span>{q.milestones.map((m) => `${m.title} ${m.ratioPct}%`).join(' / ')}</span>
      </div>
      {q.message && <p className="mk-pre small" style={{ marginTop: 6 }}>{q.message}</p>}
      {open && (
        <div className="mk-actions">
          <button type="button" className="btn btn-primary btn-sm" onClick={accept} disabled={acting}>수락하고 결제하기</button>
          <button type="button" className="btn btn-secondary btn-sm" onClick={decline} disabled={acting}>거절</button>
        </div>
      )}
      {!isClient && q.status === 'SENT' && !expired && <p className="muted small" style={{ marginTop: 6 }}>의뢰인이 수락하거나 거절하기를 기다리고 있어요.</p>}
      {q.contractId && <div className="mk-actions"><Link className="btn btn-dark btn-sm" to={`/contracts/${q.contractId}`}>외주 진행 보기</Link></div>}
    </div>
  )
}
