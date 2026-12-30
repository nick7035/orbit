import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { logout } from '../../../src/auth.js'
import Icon from '../../../src/components/Icon.jsx'
import { getUnreadNotifications, listNotifications, readNotification, readNotificationsUpTo } from '../client.js'
import { loginUrl, markSessionEnded } from '../lib/links.js'
import { whenText } from '../pages/list/RecipeCard.jsx'

const EVERY = 60_000
const READ_WAIT = 1500 // 누른 뒤 읽음 저장을 기다리는 가장 긴 시간

const SECTION = {
  QUESTION: 'cm-sec-comments', REPLY: 'cm-sec-comments', RESULT: 'cm-sec-results',
  SETUP_APPROVED: 'cm-sec-setups', SETUP_REJECTED: 'cm-sec-setups',
}

// 새 설계도(NEW_RECIPE)는 내려갈 칸이 없어서 맨 위로 가요
const targetOf = (n) => (n.kind === 'AWARD' ? `/contests/${n.contestId}`
  : `/blueprint/${n.recipeId}${SECTION[n.kind] ? `#${SECTION[n.kind]}` : ''}`)

function headline(n) {
  const who = n.actor?.nickname ?? '누군가'
  switch (n.kind) {
    case 'QUESTION': return `${who}님이 질문했어요`
    case 'REPLY': return `${who}님이 답글을 달았어요`
    case 'RESULT': return `${who}님이 이 설계도로 만든 결과물을 올렸어요`
    case 'SETUP_APPROVED': return `「${n.label}」 설정이 승인됐어요`
    case 'SETUP_REJECTED': return `「${n.label}」 설정이 거절됐어요`
    case 'AWARD': return `「${n.contestTitle}」에서 상을 받았어요 · ${n.award}`
    case 'NEW_RECIPE': return `${who}님이 새 설계도를 올렸어요`
    default: return '새 알림이 있어요' // 이 화면을 연 뒤에 생긴 종류
  }
}

/** 머리말의 종: 내 커뮤니티 알림. Esc · 바깥 누르기 · Tab 으로 벗어나면 닫혀요. 로그인이 끊겨도 로그아웃시키지 않아요 */
export default function NoticeBell({ user }) {
  const navigate = useNavigate()
  const { pathname, key: visit } = useLocation()
  const [open, setOpen] = useState(false)
  const [count, setCount] = useState(0)
  const [list, setList] = useState(null) // { items, hasNext }. 받기 전에는 null
  const [fail, setFail] = useState('')
  const [busy, setBusy] = useState(false)
  const [lost, setLost] = useState(false) // 로그인이 끊김: 주기적인 읽기를 멈춰요
  const box = useRef(null)
  const button = useRef(null)
  const latest = useRef(user) // 비밀번호를 바꿔 출입증이 새로 바뀌면 새 것을 써요
  latest.current = user
  const stopped = useRef(false)
  // 늦게 온 예전 응답은 버려요. 요청마다 번호를 올려요
  const countTurn = useRef(0)
  const listTurn = useRef(0)
  const readUpTo = useRef(0) // 여기까지는 모두 읽었어요. "모두 읽음"보다 늦게 온 쪽에도 써요
  const clicks = useRef(0)
  const here = useRef(visit) // 지금 화면
  here.current = visit
  const alive = useRef(true) // 계정이 바뀌거나 로그아웃하면 이 종은 사라져요
  useEffect(() => {
    alive.current = true
    return () => { alive.current = false }
  }, [])
  const opened = useRef(open)
  opened.current = open
  const panel = useRef(null)

  /** 401 이면 주기적인 읽기를 멈춰요. 예전 출입증의 401 은 버려요 */
  const gone = (e, token) => {
    if (e.status !== 401 || token !== latest.current.token) return false
    stopped.current = true
    setLost(true)
    return true
  }

  const refresh = useCallback(async () => {
    if (stopped.current || document.visibilityState !== 'visible') return
    const turn = ++countTurn.current
    const asked = latest.current
    try {
      const next = (await getUnreadNotifications(asked)).count
      if (turn === countTurn.current && asked.token === latest.current.token) setCount(next)
    } catch (e) {
      if (turn === countTurn.current) gone(e, asked.token) // 다른 실패는 다음에 다시 해요
    }
  }, [])

  useEffect(() => {
    stopped.current = false
    setLost(false)
    refresh()
    // 열어 둔 목록은 새 출입증으로 다시 받아요
    if (opened.current) load()
  }, [user.token, refresh])
  // 화면을 옮길 때
  useEffect(() => {
    setOpen(false)
    refresh()
  }, [pathname, refresh])
  // 창으로 돌아올 때, 보이는 동안 60초마다
  useEffect(() => {
    const timer = setInterval(refresh, EVERY)
    window.addEventListener('focus', refresh)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [refresh])

  useEffect(() => {
    if (!open) return undefined
    const onKey = (e) => {
      if (e.key !== 'Escape') return
      setOpen(false)
      button.current.focus()
    }
    const onOutside = (e) => {
      if (!box.current.contains(e.target)) setOpen(false)
    }
    document.addEventListener('keydown', onKey)
    document.addEventListener('pointerdown', onOutside)
    document.addEventListener('focusin', onOutside)
    return () => {
      document.removeEventListener('keydown', onKey)
      document.removeEventListener('pointerdown', onOutside)
      document.removeEventListener('focusin', onOutside)
    }
  }, [open])

  const load = async (before) => {
    const turn = ++listTurn.current
    const asked = latest.current
    setBusy(true)
    setFail('')
    try {
      const got = await listNotifications(asked, before)
      if (turn !== listTurn.current || asked.token !== latest.current.token) return
      const page = { ...got, items: got.items.map((n) => (n.id <= readUpTo.current ? { ...n, read: true } : n)) }
      setList((cur) => (before && cur ? { items: [...cur.items, ...page.items], hasNext: page.hasNext } : page))
    } catch (e) {
      if (turn === listTurn.current && !gone(e, asked.token) && asked.token === latest.current.token) {
        setFail('알림을 불러오지 못했어요.')
      }
    } finally {
      if (turn === listTurn.current) setBusy(false)
    }
  }

  const toggle = () => {
    if (!open) {
      setList(null)
      // 끊겼던 로그인이 살아났을 수 있어서 목록을 열 때는 다시 물어봐요
      stopped.current = false
      setLost(false)
      load()
      refresh()
    }
    setOpen(!open)
  }

  const markRead = (match) => setList((cur) => cur && { ...cur, items: cur.items.map((n) => (match(n) ? { ...n, read: true } : n)) })

  const readAll = async () => {
    // 화면이 받아 온 것까지만 읽음으로 해요 (그 사이 새로 온 것은 남아요)
    const upTo = Math.max(...list.items.map((n) => n.id))
    const asked = latest.current
    const turn = listTurn.current
    setFail('')
    try {
      await readNotificationsUpTo(asked, upTo)
      readUpTo.current = Math.max(readUpTo.current, upTo)
      markRead((n) => n.id <= upTo)
      refresh()
    } catch (e) {
      if (turn === listTurn.current && !gone(e, asked.token) && asked.token === latest.current.token) {
        setFail('읽음으로 바꾸지 못했어요.')
      }
    }
  }

  const go = async (e, n) => {
    const asked = latest.current
    // 새 탭으로 여는 누르기는 링크 그대로 둬요
    if (e.ctrlKey || e.metaKey || e.shiftKey) {
      readNotification(asked, n.id).then(() => {
        markRead((x) => x.id === n.id)
        refresh()
      }, (err) => gone(err, asked.token))
      return
    }
    e.preventDefault()
    setOpen(false)
    const click = ++clicks.current
    const from = here.current
    // 'saved' 저장됨 · 'failed' 실패 · 'out' 로그인 끊김
    const saving = readNotification(asked, n.id).then(
      () => { refresh(); return 'saved' },
      (err) => (gone(err, asked.token) ? 'out' : 'failed'),
    )
    let timer
    const result = await Promise.race([saving, new Promise((done) => { timer = setTimeout(done, READ_WAIT, 'slow') })])
    clearTimeout(timer)
    // 기다리는 동안 계정이나 화면이 바뀌었으면 옮겨 가지 않아요
    if (!alive.current || click !== clicks.current || from !== here.current) return
    // 읽음 저장이 실패해도 옮겨 가요. 다만 결과를 모르거나 로그인이 끊겼으면 그 부분을 새로 받으라는 표시는 안 넘겨요
    // (끊긴 채 새로 받으면 로그아웃돼서 쓰던 칸이 바뀌어요)
    // 새로 받을 칸이 있는 종류만 넘겨요 (새 설계도는 없어요)
    const part = n.kind === 'AWARD' || SECTION[n.kind]
    navigate(targetOf(n), !part || result === 'slow' || result === 'out' ? undefined : { state: { notice: n.kind } })
  }

  // 누른 사람이 직접 고른 것이라 여기서는 로그아웃하고 가요 (로그인된 것처럼 남아 있으면 로그인 화면이 되돌려 보내요)
  const relogin = (e) => {
    e.preventDefault()
    markSessionEnded()
    const url = loginUrl()
    logout({ expired: true })
    window.location.assign(url)
  }

  // 머리말 줄이 바뀌어 종이 왼쪽에 있는 너비에서는 넘친 만큼 안으로 밀어요
  const place = () => {
    const box = panel.current
    if (!box) return
    box.style.right = ''
    const left = box.getBoundingClientRect().left
    if (left < 16) box.style.right = `${left - 16}px`
  }
  const fit = useCallback((node) => {
    panel.current = node
    place()
  }, [])
  // 창 크기가 바뀌면 다시 맞춰요
  useEffect(() => {
    if (!open) return undefined
    window.addEventListener('resize', place)
    return () => window.removeEventListener('resize', place)
  }, [open])

  const badge = count > 99 ? '99+' : count

  return (
    <div className="cm-bell" ref={box}>
      <button
        ref={button}
        type="button"
        className="cm-bell-button"
        aria-expanded={open}
        aria-controls="cm-notices"
        aria-label={count > 0 ? `알림 (안 읽음 ${badge}개)` : '알림'}
        onClick={toggle}
      >
        <Icon name="bell" size={20} />
        {count > 0 && <span className="cm-bell-badge" aria-hidden="true">{badge}</span>}
      </button>
      {open && (
        <div ref={fit} className="cm-notices" id="cm-notices" role="region" aria-label="알림">
          <div className="cm-notices-head">
            <b>알림</b>
            {!lost && list?.items.length > 0 && <button type="button" className="cm-link-button" onClick={readAll}>모두 읽음</button>}
          </div>
          {lost ? (
            <p className="cm-notices-state" role="status">
              로그인이 끊겼어요. <a href="/login?expired=1" onClick={relogin}>다시 로그인</a>
            </p>
          ) : !list ? (
            !fail && <p className="cm-notices-state">불러오는 중…</p>
          ) : list.items.length === 0 ? (
            <p className="cm-notices-state">아직 알림이 없어요</p>
          ) : (
            <ul className="cm-notices-list">
              {list.items.map((n) => (
                <li key={n.id}>
                  <Link to={targetOf(n)} className={n.read ? 'cm-notice-item' : 'cm-notice-item is-unread'} onClick={(e) => go(e, n)}>
                    <span className="cm-notice-head">{!n.read && <span className="sr-only">안 읽음: </span>}{headline(n)}</span>
                    {n.text && <span className="cm-notice-text">{n.text}</span>}
                    {n.reason && <span className="cm-notice-text">이유: {n.reason}</span>}
                    <span className="cm-notice-meta">
                      <span>{n.recipeTitle}</span>
                      <time dateTime={n.createdAt}>{whenText(n.createdAt)}</time>
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
          {!lost && fail && <p className="cm-notices-state cm-error" role="alert">{fail}</p>}
          {!lost && fail && !list && (
            <button type="button" className="btn btn-ghost btn-sm cm-notices-more" disabled={busy} onClick={() => load()}>다시 시도</button>
          )}
          {!lost && list?.hasNext && (
            <button type="button" className="btn btn-ghost btn-sm cm-notices-more" disabled={busy} onClick={() => load(list.items.at(-1).id)}>
              {busy ? '불러오는 중…' : '더 보기'}
            </button>
          )}
        </div>
      )}
    </div>
  )
}
