import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, patch, post } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import { ensureConnectedAs, onStatus, subscribe } from '../../realtime.js'
import { TYPE } from './types.js'
import './notification.css'

/**
 * 위쪽 막대의 알림 종. 누르면 내 알림 목록이 열려요.
 * - Orbit 의 종(area="ORBIT")에는 Orbit 알림만, 마켓의 종(area="MARKET")에는 마켓 알림만 보여요. 설정 화면도 따로예요
 * - 안 읽은 개수 표시, 탭(AREAS), 읽음 처리, 끝까지 내리면 더 불러오기
 * - 새 알림은 웹소켓(/user/queue/notifications)으로 바로 받아 아래 오른쪽에 잠깐 띄워요
 */

const ORBIT_TABS = [
  { key: 'ALL', label: '전체' },
  { key: 'MENTION', label: '나를 언급함' },
  { key: 'TASK', label: '할 일' },
  { key: 'COMMIT', label: '커밋' },
  { key: 'FILE', label: '파일' },
]
const MARKET_TABS = [
  { key: 'ALL', label: '전체' },
  { key: 'CONTRACT', label: '외주' },
  { key: 'QUOTE', label: '견적' },
  { key: 'REQUEST', label: '새 의뢰' },
]
const AREAS = {
  ORBIT: { title: '알림', tabs: ORBIT_TABS, settings: '/notifications/settings' },
  MARKET: { title: '마켓 알림', tabs: MARKET_TABS, settings: '/market/notifications' },
}
const areaOf = (n) => (n.type.startsWith('MARKET') ? 'MARKET' : 'ORBIT')

const PAGE_SIZE = 20
const EMPTY_COUNT = { total: 0, byTab: {} }
/** "안 읽음만" 켜짐을 기억하는 곳 */
const UNREAD_ONLY_KEY = 'orbit.notif.unreadOnly'
// 저장소가 막힌 브라우저(사생활 보호 등)에서도 화면 전체가 깨지지 않게 감싸요
function readStored(key) {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}
function writeStored(key, value) {
  try {
    localStorage.setItem(key, value)
  } catch {
    // 저장이 막혀도 이번 화면에서는 그대로 동작해요
  }
}

export default function NotificationBell({ userId, area = 'ORBIT' }) {
  const { title: heading, tabs, settings } = AREAS[area]
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [tab, setTab] = useState('ALL')
  const [count, setCount] = useState(EMPTY_COUNT)
  const [list, setList] = useState({ items: [], hasMore: false, nextBefore: null })
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [toast, setToast] = useState(null)
  // 이미 없어진 곳을 가리키는 알림을 눌렀을 때 창 안에 잠깐 띄우는 안내 { id, text, key }
  const [goneNote, setGoneNote] = useState(null)
  useEffect(() => {
    if (!goneNote) return undefined
    const t = setTimeout(() => setGoneNote(null), 3000)
    return () => clearTimeout(t)
  }, [goneNote])
  // 안 읽은 알림만 보기 (다음에 열 때도 기억해요)
  const [unreadOnly, setUnreadOnly] = useState(() => readStored(UNREAD_ONLY_KEY) === '1')
  // 목록을 조금 내리면 맨 위로 가는 버튼이 나와요
  const [scrolled, setScrolled] = useState(false)
  const rootRef = useRef(null)
  const openRef = useRef({ open, tab, unreadOnly })
  useEffect(() => {
    openRef.current = { open, tab, unreadOnly }
  }, [open, tab, unreadOnly])

  // 요청 순번: 늦게 온 응답이 최신 상태를 덮어쓰지 않게
  const countSeq = useRef(0)
  const listSeq = useRef(0)
  const resyncing = useRef(false)
  const resyncedAt = useRef(0)

  const refreshCount = useCallback(() => {
    const seq = ++countSeq.current
    return api(`/api/notifications/unread-count?area=${area}`)
      .then((c) => { if (seq === countSeq.current) setCount(c) })
      .catch(() => {})
  }, [area])

  const load = useCallback(async (which, before) => {
    const seq = ++listSeq.current
    setLoading(true)
    setError('')
    try {
      const qs = new URLSearchParams({ area, tab: which, size: PAGE_SIZE })
      if (before) qs.set('before', before)
      if (openRef.current.unreadOnly) qs.set('unread', 'true')
      const page = await api(`/api/notifications?${qs}`)
      if (seq !== listSeq.current) return
      setList((prev) => (before ? { ...page, items: [...prev.items, ...page.items] } : page))
    } catch (e) {
      if (seq === listSeq.current) setError(e.message)
    } finally {
      if (seq === listSeq.current) setLoading(false)
    }
  }, [area])

  // 로그인한 사람이 바뀌면 개수를 새로 받고, 새 알림을 기다려요
  useEffect(() => {
    setCount(EMPTY_COUNT)
    setList({ items: [], hasMore: false, nextBefore: null })
    ensureConnectedAs(userId)
    refreshCount()
    let timer
    const off = subscribe('/user/queue/notifications', (n) => {
      if (areaOf(n) !== area) return // 다른 쪽 알림은 그쪽 종에서 알려요
      refreshCount()
      const { open: isOpen, tab: current } = openRef.current
      if (isOpen && (current === 'ALL' || current === n.tab)) {
        setList((prev) => ({ ...prev, items: [n, ...prev.items.filter((x) => x.id !== n.id)] }))
      }
      // 알림 창을 열어 두고 있으면 목록에 바로 보이니 토스트는 띄우지 않아요 (닫은 뒤에 뒤늦게 뜨지 않게)
      if (isOpen) return
      setToast(n)
      clearTimeout(timer)
      timer = setTimeout(() => setToast(null), 5000)
    })
    return () => {
      off()
      clearTimeout(timer)
    }
  }, [userId, area, refreshCount])

  // 웹소켓이 끊겼다 다시 붙거나, 다른 탭에 있다 돌아오면 놓친 알림을 다시 불러와요.
  // 웹소켓이 막힌 환경에서도 30초마다 개수를 확인해요 (화면을 보고 있을 때만)
  useEffect(() => {
    const resync = () => {
      resyncing.current = true
      resyncedAt.current = Date.now()
      refreshCount().finally(() => { resyncing.current = false })
      const { open: isOpen, tab: current } = openRef.current
      if (isOpen) load(current)
    }
    const offStatus = onStatus((s) => {
      if (s === 'connected') resync()
    })
    // 탭으로 돌아오면 visibilitychange 와 focus 가 함께 와요. 한 번만 불러요
    const onVisible = () => {
      if (document.visibilityState !== 'visible') return
      if (resyncing.current || Date.now() - resyncedAt.current < 1000) return
      resync()
    }
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('focus', onVisible)
    const poll = setInterval(() => {
      if (document.visibilityState === 'visible') refreshCount()
    }, 30000)
    return () => {
      offStatus()
      document.removeEventListener('visibilitychange', onVisible)
      window.removeEventListener('focus', onVisible)
      clearInterval(poll)
    }
  }, [userId, refreshCount, load])

  // 열 때·탭이나 "안 읽음만"을 바꿀 때 목록을 새로 받아요
  useEffect(() => {
    if (!open) return
    if (bodyRef.current) bodyRef.current.scrollTop = 0 // 탭을 바꾸면 목록 맨 위부터
    setScrolled(false)
    openRef.current = { open, tab, unreadOnly } // load 가 바뀐 값을 보도록 먼저 맞춰요
    load(tab)
  }, [open, tab, unreadOnly, load])

  const toggleUnreadOnly = () => {
    const next = !unreadOnly
    setUnreadOnly(next)
    writeStored(UNREAD_ONLY_KEY, next ? '1' : '0')
  }
  const toTop = () => bodyRef.current?.scrollTo({ top: 0, behavior: 'smooth' })

  // 목록 끝까지 내리면 다음 알림을 이어서 불러와요 (더 보기 버튼 대신)
  const bodyRef = useRef(null)
  const sentinelRef = useRef(null)
  useEffect(() => {
    const root = bodyRef.current
    const end = sentinelRef.current
    if (!open || !root || !end || !list.hasMore || loading || error) return undefined
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) {
        io.disconnect()
        load(tab, list.nextBefore)
      }
    }, { root, rootMargin: '0px 0px 120px 0px' })
    io.observe(end)
    return () => io.disconnect()
  }, [open, tab, unreadOnly, list.hasMore, list.nextBefore, loading, error, load])

  // 바깥을 누르거나 Esc 를 누르면 닫혀요
  useEffect(() => {
    if (!open) return
    const onDown = (e) => {
      if (rootRef.current && !rootRef.current.contains(e.target)) setOpen(false)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('mousedown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  const openSeq = useRef(0)
  async function openItem(n) {
    const mine = ++openSeq.current // 확인하는 사이 다른 알림을 누르면 나중에 누른 곳으로만 가요
    if (!n.read) {
      setList((prev) => ({ ...prev, items: prev.items.map((x) => (x.id === n.id ? { ...x, read: true } : x)) }))
      try {
        await patch(`/api/notifications/${n.id}/read`)
      } catch {
        // 읽음 표시가 실패해도 화면 이동은 해요
      }
      refreshCount()
    }
    // 끝난 회의·지운 할 일처럼 이미 없어진 곳이면 옮기지 않고, 알림 창을 연 채로 이유를 보여 줘요
    if (n.link) {
      let target = null
      try {
        target = await api(`/api/notifications/${n.id}/target`)
      } catch {
        // 확인하지 못하면 (예전 서버 등) 그냥 옮겨요
      }
      if (mine !== openSeq.current) return
      if (target && target.ok === false) {
        setToast(null)
        setOpen(true)
        setList((prev) => ({ ...prev, items: prev.items.map((x) => (x.id === n.id ? { ...x, gone: target.message } : x)) }))
        setGoneNote({ id: n.id, text: target.message, key: Date.now() })
        return
      }
    }
    setOpen(false)
    setToast(null)
    if (n.link) navigate(n.link)
  }

  /** 화면 이동 없이 읽음으로만 (우클릭 메뉴) */
  async function markOne(n) {
    if (n.read) return
    const before = list.items
    const hide = openRef.current.unreadOnly // 안 읽은 것만 보고 있으면 목록에서 빼요
    setList((prev) => ({
      ...prev,
      items: hide ? prev.items.filter((x) => x.id !== n.id) : prev.items.map((x) => (x.id === n.id ? { ...x, read: true } : x)),
    }))
    try {
      await patch(`/api/notifications/${n.id}/read`)
    } catch (e) {
      // 실패하면 되돌려요 (그 사이 목록이 바뀌었으면 그 알림만 안 읽음으로)
      setList((prev) => (prev.items.some((x) => x.id === n.id)
        ? { ...prev, items: prev.items.map((x) => (x.id === n.id ? { ...x, read: false } : x)) }
        : { ...prev, items: before.some((x) => x.id === n.id) ? before : prev.items }))
      setError(e.message)
    }
    refreshCount()
  }

  // 알림 우클릭 메뉴
  const itemMenu = (n) => ({
    title: TYPE[n.type]?.label ? `${TYPE[n.type].label} 알림` : '알림',
    items: [
      { key: 'open', label: n.link ? '열기' : '읽기', icon: 'arrowRight', onSelect: () => openItem(n) },
      !n.read && { key: 'read', label: '읽음으로 표시', icon: 'check', onSelect: () => markOne(n) },
      { key: 'all', label: '이 탭 모두 읽음', icon: 'checkCircle', disabled: tabUnread === 0, onSelect: readAll },
      { divider: true },
      { key: 'settings', label: '알림 설정', icon: 'settings', onSelect: () => { setOpen(false); navigate(settings) } },
    ],
  })

  async function readAll() {
    const sentTab = tab
    const sentUnreadOnly = unreadOnly
    try {
      await post(`/api/notifications/read-all?area=${area}&tab=${sentTab}`)
      const now = openRef.current
      if (now.tab !== sentTab || now.unreadOnly !== sentUnreadOnly) {
        // 그 사이 다른 탭으로 옮겼으면 그 탭 목록을 덮지 않고 새로 받아요
        if (now.open) load(now.tab)
      } else {
        // 안 읽은 것만 보고 있었으면 목록이 비어요
        setList((prev) => (sentUnreadOnly
          ? { items: [], hasMore: false, nextBefore: null }
          : { ...prev, items: prev.items.map((x) => ({ ...x, read: true })) }))
      }
      refreshCount()
    } catch (e) {
      setError(e.message)
    }
  }

  const tabUnread = tab === 'ALL' ? count.total : count.byTab[tab] ?? 0

  return (
    <div className="notif" ref={rootRef}>
      <button type="button" className="notif-bell" onClick={() => setOpen((v) => !v)}
        aria-label={count.total > 0 ? `${heading}, 안 읽은 알림 ${count.total}개` : heading}
        aria-expanded={open} aria-haspopup="dialog">
        <Icon name="bell" size={18} />
        {count.total > 0 && <span className="notif-count">{count.total > 99 ? '99+' : count.total}</span>}
      </button>

      {open && (
        <section className="notif-panel" role="dialog" aria-label={heading}>
          <header className="notif-head">
            <span className="notif-head-title">
              <h2>{heading}</h2>
              <button type="button" className={`notif-unread-only${unreadOnly ? ' is-on' : ''}`} aria-pressed={unreadOnly}
                onClick={toggleUnreadOnly} title={unreadOnly ? '모든 알림 보기' : '안 읽은 알림만 보기'}>
                {unreadOnly && <Icon name="check" size={12} />}안 읽음만
              </button>
            </span>
            <span className="notif-head-actions">
              <button type="button" className="notif-link" onClick={readAll} disabled={tabUnread === 0}>
                모두 읽음
              </button>
              <Link className="notif-link is-icon" to={settings} onClick={() => setOpen(false)} aria-label={`${heading} 설정`} title={`${heading} 설정`}>
                <Icon name="settings" size={17} />
              </Link>
            </span>
          </header>

          <div className="notif-tabs" role="tablist" aria-label="알림 종류">
            {tabs.map((t) => {
              const n = t.key === 'ALL' ? count.total : count.byTab[t.key] ?? 0
              return (
                <button key={t.key} type="button" role="tab" aria-selected={tab === t.key}
                  className="notif-tab" onClick={() => setTab(t.key)}>
                  {t.label}
                  {n > 0 && <span className="notif-tab-count">{n > 99 ? '99+' : n}</span>}
                </button>
              )
            })}
          </div>

          <div className="notif-body" role="tabpanel" ref={bodyRef}
            onScroll={(e) => setScrolled(e.currentTarget.scrollTop > 240)}>
            <button type="button" className={`notif-totop${scrolled ? ' is-shown' : ''}`} onClick={toTop}
              aria-label="맨 위로" title="맨 위로" tabIndex={scrolled ? 0 : -1} aria-hidden={!scrolled}>
              <Icon name="arrowUp" size={16} />
            </button>
            {goneNote && (
              <p className="notif-gone-note" role="status" key={goneNote.key}>
                <Icon name="alert" size={15} /> {goneNote.text}
              </p>
            )}
            {error && <p className="notif-error" role="alert">{error}</p>}
            {!error && list.items.length === 0 && !loading && (
              <p className="notif-empty">{unreadOnly ? '안 읽은 알림이 없어요.' : '아직 알림이 없어요.'}</p>
            )}
            <ul className="notif-list">
              {list.items.map((n) => (
                <li key={n.id}>
                  <button type="button" className={`notif-item${n.read ? '' : ' unread'}${n.gone ? ' is-gone' : ''}`} onClick={() => openItem(n)} ref={menuScope(() => itemMenu(n))}>
                    <span className={`notif-icon type-${n.type.toLowerCase()}`} title={TYPE[n.type]?.label}>
                      <Icon name={TYPE[n.type]?.icon ?? 'bell'} size={15} />
                    </span>
                    <span className="notif-text">
                      <span className="notif-title">{n.title}</span>
                      {n.body && <span className="notif-desc">{n.body}</span>}
                      <span className="notif-meta">
                        {n.teamName && <>{n.teamName} · </>}
                        <time dateTime={n.createdAt}>{timeAgo(n.createdAt)}</time>
                        {n.gone && <span className="notif-gone"> · {n.gone.replace(/[.。]$/, '')}</span>}
                        {n.silent && <span className="notif-silent" title="방해 금지 시간에 도착해서 팝업 없이 목록에만 남았어요"> · <Icon name="moon" size={12} className="icon-inline" />방해 금지 중 도착</span>}
                      </span>
                    </span>
                    {!n.read && <span className="notif-dot" aria-label="안 읽음" />}
                  </button>
                </li>
              ))}
            </ul>
            {loading && <p className="notif-empty">불러오는 중…</p>}
            {list.hasMore && !loading && <div className="notif-sentinel" ref={sentinelRef} aria-hidden="true" />}
          </div>
        </section>
      )}

      {toast && !open && (
        <button type="button" className="toast notif-toast" onClick={() => openItem(toast)}>
          <span className="notif-toast-title">{toast.title}</span>
          {toast.body && <span className="muted">{toast.body}</span>}
        </button>
      )}
    </div>
  )
}

function timeAgo(iso) {
  const t = new Date(iso)
  const sec = Math.max(0, (Date.now() - t.getTime()) / 1000)
  if (sec < 60) return '방금'
  if (sec < 3600) return `${Math.floor(sec / 60)}분 전`
  if (sec < 86400) return `${Math.floor(sec / 3600)}시간 전`
  if (sec < 86400 * 7) return `${Math.floor(sec / 86400)}일 전`
  return t.toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul', month: 'long', day: 'numeric' })
}
