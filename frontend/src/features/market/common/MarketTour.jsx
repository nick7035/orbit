import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { get, post } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import Icon from '../../../components/Icon.jsx'
import Modal from '../../../components/Modal.jsx'
import { isAdminPath } from '../admin/useMarketAdmin.js'
import { TOUR_SHOW, useStudioMode } from './layout.jsx'
import { setWorkerSide } from './marketPurpose.js'
import { TOUR_PARTS, TOUR_STEPS } from './tourSteps.js'
import './tour.css'

/**
 * 처음 이용자 튜토리얼. 메뉴가 있는 마켓 화면에 처음 들어오면 "오르빗 마켓은 처음이신가요?" 를 물어요.
 *   예, 처음입니다 → 위 탭 → 맡길래요 메뉴 → 일할래요 메뉴를 하나씩 밝게 비추며 설명해요 (tourSteps.js)
 *   아니요, 이용해봤습니다 (X 로 닫아도 같아요) → 안 보여 줘요
 * 한 번 답한 계정은 서버에 적어 둬서 다른 컴퓨터에서도 다시 묻지 않아요. 로그인 전에 고른 답은 로그인하면 그 계정에 옮겨 적어요.
 * 이 브라우저에 남긴 표시는 지우지 않아요. 지우면 로그아웃하거나 로그인이 풀릴 때마다 또 물어요.
 * 내 계정 메뉴의 "튜토리얼 다시 보기" 로 언제든 다시 봐요 (startMarketTour).
 */
const GUEST = 'orbit.market.tour.guest' // 로그인 전에 고른 답: 'seen' | 'skipped', 계정에 적어 뒀으면 'sent'
const guestAnswer = {
  get() { try { return localStorage.getItem(GUEST) } catch { return null } },
  set(v) { try { localStorage.setItem(GUEST, v) } catch { /* 저장이 막힌 브라우저 */ } },
}
const sendAnswer = (skipped) => post('/api/market/tour/answer', { skipped })

const START = 'orbit:market-tour'
/** 튜토리얼을 처음부터 다시 띄워요 (내 계정 메뉴의 "튜토리얼 다시 보기") */
export function startMarketTour() {
  window.dispatchEvent(new Event(START))
}

const TABS = ['/market', '/market/experts', '/market/requests', '/market/favorites']
/** 물음 창을 띄우지 않는 화면: 아직 고르기 전(시작), 약관, 결제 중, 관리자 */
const quiet = (p) => p === '/market/start' || p === '/market/terms' || p.startsWith('/market/pay') || isAdminPath(p)

export default function MarketTour() {
  const user = useLoginUser()
  const userId = user?.id ?? null
  const { pathname, search } = useLocation()
  const navigate = useNavigate()
  const studio = useStudioMode()
  const [ask, setAsk] = useState(false)
  const [on, setOn] = useState(false)
  const back = useRef(null) // 튜토리얼을 켜기 전에 보던 화면과 쪽

  useEffect(() => {
    let alive = true
    setAsk(false)
    const guest = guestAnswer.get()
    if (userId == null) setAsk(!guest)
    else if (guest && guest !== 'sent') sendAnswer(guest === 'skipped').then(() => guestAnswer.set('sent')).catch(() => {})
    else {
      get('/api/market/tour').then((r) => {
        if (!r.ask) guestAnswer.set('sent')
        if (alive) setAsk(r.ask)
      }).catch(() => {})
    }
    return () => { alive = false }
  }, [userId])

  const answer = (skipped) => {
    setAsk(false)
    if (userId == null) guestAnswer.set(skipped ? 'skipped' : 'seen')
    else sendAnswer(skipped).then(() => guestAnswer.set('sent')).catch(() => {}) // 못 적으면 다음에 한 번 더 물어요
  }

  const open = useCallback(() => {
    back.current = { to: TABS.includes(pathname) ? null : pathname + search, studio }
    setAsk(false)
    // 위 탭과 두 쪽 메뉴를 바꿔 가며 보여 주려면 같이 쓰는 화면이어야 해요
    if (back.current.to) navigate('/market')
    setOn(true)
  }, [pathname, search, studio, navigate])

  useEffect(() => {
    window.addEventListener(START, open)
    return () => window.removeEventListener(START, open)
  }, [open])

  /** to 를 주면 그 화면으로, 아니면 보던 화면으로 돌아가요 */
  const close = (to, worker) => {
    setOn(false)
    answer(false)
    setWorkerSide(worker ?? back.current.studio)
    const next = to ?? back.current.to
    if (next) navigate(next)
  }

  if (on) return <Tour onClose={close} />
  if (!ask || quiet(pathname)) return null
  return (
    <Modal title="오르빗 마켓은 처음이신가요?" onClose={() => answer(true)} width={440}>
      <div className="mt-ask">
        <span className="mt-ask-ico" aria-hidden="true"><Icon name="sparkles" size={26} /></span>
        <p>처음이라면 메뉴를 하나씩 짚어 드릴게요. 1분이면 충분해요.</p>
        <button type="button" className="btn btn-primary" onClick={open}>예, 처음입니다</button>
        <button type="button" className="btn btn-surface" onClick={() => answer(true)}>아니요, 이용해봤습니다</button>
      </div>
    </Modal>
  )
}

const findTargets = (names) => [names].flat().map((name) => document.querySelector(`[data-tour="${name}"]`)).filter((el) => el?.getBoundingClientRect().width)
const PAD = 6
const GAP = 16
const EDGE = 12

function Tour({ onClose }) {
  const [i, setI] = useState(0)
  const [spot, setSpot] = useState(null) // 비추는 자리. 없으면 카드가 가운데로 가요
  const [size, setSize] = useState({ w: 340, h: 240 })
  const card = useRef(null)
  const next = useRef(null)
  const step = TOUR_STEPS[i]
  const last = i === TOUR_STEPS.length - 1
  const go = (n) => setI(Math.max(0, Math.min(n, TOUR_STEPS.length - 1)))

  // 비출 곳을 찾아 자리를 재요. 메뉴가 바뀌거나 소메뉴가 펼쳐지는 동안에도 따라가게 잠깐 계속 재요
  useLayoutEffect(() => {
    if (step.side) setWorkerSide(step.side === 'worker')
    if (!step.target) {
      setSpot(null)
      return undefined
    }
    let frame
    let shown = null
    const until = performance.now() + 1000
    const measure = () => {
      const els = findTargets(step.target)
      if (!els.length) return setSpot(null)
      // 여러 메뉴면 모두 들어가는 네모 하나로
      const rects = els.map((el) => el.getBoundingClientRect())
      const top = Math.min(...rects.map((r) => r.top)) - PAD
      const left = Math.min(...rects.map((r) => r.left)) - PAD
      const bottom = Math.max(...rects.map((r) => r.bottom)) + PAD
      const right = Math.max(...rects.map((r) => r.right)) + PAD
      const at = { top, left, width: right - left, height: bottom - top }
      setSpot((old) => (old && ['top', 'left', 'width', 'height'].every((k) => Math.abs(old[k] - at[k]) < 0.5) ? old : at))
      if (shown !== els[0]) {
        shown = els[0]
        els.forEach((el) => window.dispatchEvent(new CustomEvent(TOUR_SHOW, { detail: el.dataset.tour }))) // 접힌 소메뉴 안이면 먼저 펼쳐요
        // 아래가 잘렸으면 마지막 메뉴, 위가 잘렸으면 첫 메뉴가 보이게 (다 보이면 가운데 것)
        const to = bottom > window.innerHeight ? els.at(-1) : top < 0 ? els[0] : els[els.length >> 1]
        to.scrollIntoView({ block: 'nearest', inline: 'center', behavior: 'smooth' })
      }
    }
    const follow = () => {
      measure()
      if (performance.now() < until) frame = requestAnimationFrame(follow)
    }
    follow()
    window.addEventListener('resize', measure)
    window.addEventListener('scroll', measure, true)
    return () => {
      cancelAnimationFrame(frame)
      window.removeEventListener('resize', measure)
      window.removeEventListener('scroll', measure, true)
    }
  }, [step])

  useLayoutEffect(() => {
    const { offsetWidth: w, offsetHeight: h } = card.current
    setSize((old) => (old.w === w && old.h === h ? old : { w, h }))
    next.current?.focus({ preventScroll: true })
  }, [i])

  // 키보드: ← → 로 넘기고 Esc 로 닫아요. Tab 은 카드 안에서만 돌아요
  useEffect(() => {
    const onKey = (e) => {
      if (e.key === 'Escape') onClose()
      else if (e.key === 'ArrowRight') go(i + 1)
      else if (e.key === 'ArrowLeft') go(i - 1)
      else if (e.key === 'Tab') {
        const items = [...card.current.querySelectorAll('button')]
        const at = items.indexOf(document.activeElement)
        e.preventDefault()
        items[(at + (e.shiftKey ? -1 : 1) + items.length) % items.length].focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  })

  const vw = window.innerWidth
  const vh = window.innerHeight
  const hole = spot ?? { top: vh / 2, left: vw / 2, width: 0, height: 0 }
  const at = place(spot, size, vw, vh)

  return (
    <div className="mt-tour" role="dialog" aria-modal="true" aria-labelledby="mt-tour-title" aria-describedby="mt-tour-text">
      <div className={`mt-spot${spot ? '' : ' is-none'}`} style={hole} aria-hidden="true" />
      <div className="mt-card" ref={card} style={{ transform: `translate(${at.x}px, ${at.y}px)` }}>
        <div className="mt-head">
          <ol className="mt-parts" aria-label="튜토리얼 순서">
            {TOUR_PARTS.map((p) => {
              const steps = TOUR_STEPS.flatMap((s, n) => (s.part === p.key ? [n] : []))
              const done = Math.max(0, Math.min(1, (i - steps[0] + 1) / steps.length))
              return (
                <li key={p.key} aria-current={p.key === step.part ? 'step' : undefined}>
                  <button type="button" onClick={() => go(steps[0])}>{p.label}<i style={{ '--done': done }} /></button>
                </li>
              )
            })}
          </ol>
          <button type="button" className="icon-btn" aria-label="튜토리얼 닫기" onClick={() => onClose()}><Icon name="close" size={16} /></button>
        </div>
        <div className="mt-say" key={i} aria-live="polite">
          {step.icon && <span className="mt-ico" aria-hidden="true"><Icon name={step.icon} size={24} /></span>}
          <h2 id="mt-tour-title">{step.title}</h2>
          <p id="mt-tour-text">{step.text}</p>
        </div>
        {last ? (
          <div className="mt-actions">
            <button type="button" className="btn btn-surface btn-sm" onClick={() => onClose('/market/requests', true)}>일거리 찾아보기</button>
            <button type="button" className="btn btn-primary btn-sm" ref={next} onClick={() => onClose('/market', false)}>서비스 둘러보기</button>
          </div>
        ) : (
          <div className="mt-actions">
            <span className="mt-count num">{i + 1} / {TOUR_STEPS.length}</span>
            {i === 0
              ? <button type="button" className="btn btn-ghost btn-sm" onClick={() => onClose()}>건너뛰기</button>
              : <button type="button" className="btn btn-surface btn-sm" onClick={() => go(i - 1)}>이전</button>}
            <button type="button" className="btn btn-primary btn-sm" ref={next} onClick={() => go(i + 1)}>
              {i === 0 ? '시작하기' : '다음'} <Icon name="arrowRight" size={13} />
            </button>
          </div>
        )}
      </div>
    </div>
  )
}

/** 설명 카드 자리. 위 탭은 아래에, 왼쪽 메뉴는 오른쪽에 두고, 비출 곳이 없으면 가운데 */
function place(spot, { w, h }, vw, vh) {
  const x = (v) => Math.max(EDGE, Math.min(v, vw - w - EDGE))
  const y = (v) => Math.max(EDGE, Math.min(v, vh - h - EDGE))
  if (!spot) return { x: x((vw - w) / 2), y: y((vh - h) / 2) }
  const right = spot.left + spot.width + GAP
  const below = spot.top + spot.height + GAP
  if (spot.top > 70 && right + w + EDGE < vw) return { x: right, y: y(spot.top + spot.height / 2 - h / 2) }
  if (below + h + EDGE < vh) return { x: x(spot.left + spot.width / 2 - w / 2), y: below }
  return { x: x(spot.left + spot.width / 2 - w / 2), y: y(spot.top - GAP - h) }
}
