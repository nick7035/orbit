/**
 * Orbit 모션: 스프링 + 늘어나는 선택 표시(pill)
 *
 * 참고: designbookmark.com/motion 의 Motion Studies. 움직임을 시간(ms)이 아니라
 * 스프링 "단단함(stiffness) · 감쇠(damping)" 로 정해요. 질량은 1.
 *
 * 선택 표시는 양 끝을 따로 움직여요. 가는 쪽 끝은 단단한 스프링(LEAD), 반대쪽 끝은
 * 무른 스프링(TRAIL)이라 표시가 새 칸 쪽으로 쭉 늘어났다가 꼬리를 당겨 와요.
 *
 * 화면 코드는 고칠 게 없어요. 아래 PILLS 의 컨테이너를 찾아 data-pill 을 붙이고
 * 위치를 CSS 변수(--pill-x/y/w/h/o)로 넘기면 motion.css 의 ::before 가 그려요.
 * (React 가 관리하는 노드를 새로 넣지 않으니 렌더링과 부딪히지 않아요)
 */

// [stiffness, damping] — motion.css 의 --ease-* 곡선도 같은 값에서 만들었어요
export const SPRING = {
  lead: [620, 36], //  늘어나는 표시: 가는 쪽 끝
  trail: [190, 19], // 늘어나는 표시: 따라오는 끝 (낮을수록 많이 늘어나요)
  fade: [420, 32], //  투명도, 작은 이동
}

// 선택 표시를 붙일 곳. active 는 컨테이너 안에서 "지금 고른 칸" 을 찾는 선택자
const PILLS = [
  { sel: '.seg', active: ':scope > :is(.is-on, [aria-selected="true"])' },
  { sel: '.tabs', active: ':scope > :is(.active, [aria-selected="true"])' },
  { sel: '.notif-tabs', active: ':scope > [aria-selected="true"]' },
  { sel: '.ws-nav', active: '.ws-nav-item[aria-current="page"]' },
  { sel: '.mt-bar-modes', active: ':scope > [aria-pressed="true"]' },
  // 커뮤니티(Launchpad) 목록의 왼쪽 거르기
  { sel: '.cm-rail-list', active: ':scope > [aria-pressed="true"]' },
  // 커뮤니티 상세의 바로 가기
  { sel: '.cm-toc ul', active: ':scope > li > [aria-current="true"]' },
]
const ALL = PILLS.map((p) => p.sel).join(', ')

const reduceMq = typeof matchMedia === 'function' ? matchMedia('(prefers-reduced-motion: reduce)') : null
const reduced = () => !!reduceMq?.matches

/* ── 스프링 ─────────────────────────────────────────────────────────── */
const spring = (x) => ({ x, v: 0, t: x, k: 400, c: 30 })
const tune = (s, [k, c]) => { s.k = k; s.c = c }
const settled = (s) => Math.abs(s.x - s.t) < 0.05 && Math.abs(s.v) < 0.05
function step(s, dt) {
  const a = -s.k * (s.x - s.t) - s.c * s.v
  s.v += a * dt
  s.x += s.v * dt
}
function snap(s, t) { s.t = t; s.x = t; s.v = 0 }
const moving = (st) => ![st.l, st.r, st.t, st.b].every(settled)

/* ── 선택 표시 ──────────────────────────────────────────────────────── */
const pills = new Map() // 컨테이너 → 상태

// 컨테이너 기준 위치. offset 값은 transform(모달이 튀어나오는 중 등)에 흔들리지 않아요
function boxIn(el, root) {
  let x = 0, y = 0, n = el
  while (n && n !== root) {
    x += n.offsetLeft
    y += n.offsetTop
    n = n.offsetParent
  }
  if (n !== root) return null
  return { x, y, w: el.offsetWidth, h: el.offsetHeight }
}

function attach(root, kind) {
  root.setAttribute('data-pill', 'on')
  const st = {
    kind,
    el: null, // 지금 가리키는 칸
    l: spring(0), r: spring(0), t: spring(0), b: spring(0),
    o: spring(0),
    ro: new ResizeObserver(() => schedule()),
  }
  tune(st.o, SPRING.fade)
  st.ro.observe(root)
  pills.set(root, st)
  return st
}

function detach(root, st) {
  st.ro.disconnect()
  pills.delete(root)
}

function sync() {
  // 새로 생긴 컨테이너
  document.querySelectorAll(ALL).forEach((root) => {
    if (pills.has(root)) return
    const kind = PILLS.find((p) => root.matches(p.sel))
    if (kind) attach(root, kind)
  })

  for (const [root, st] of pills) {
    if (!root.isConnected) { detach(root, st); continue }

    const el = root.querySelector(st.kind.active)
    const box = el && root.offsetParent !== null ? boxIn(el, root) : null
    if (!box || box.w === 0) {
      // 고른 칸이 없거나 안 보여요: 사라지고, 다음에 나타날 땐 그 자리에서 바로 시작해요
      st.o.t = 0
      if (!box) st.el = null
      continue
    }

    const L = box.x, R = box.x + box.w, T = box.y, B = box.y + box.h
    const sameTarget = st.l.t === L && st.r.t === R && st.t.t === T && st.b.t === B
    const moved = st.el && st.el !== el && st.o.x > 0.01 && !reduced()

    if (st.el === el && sameTarget) {
      // 그대로예요 (다른 곳의 DOM 변화). 움직이던 중이면 계속 움직여요
    } else if (st.el === el && moving(st) && !reduced()) {
      // 움직이는 중에 레이아웃이 바뀌었어요: 끊지 않고 목표만 옮겨요
      st.l.t = L; st.r.t = R; st.t.t = T; st.b.t = B
    } else if (!moved) {
      // 처음 / 같은 칸이 레이아웃 때문에 움직임 / 줄이기 모드: 바로 그 자리로
      snap(st.l, L); snap(st.r, R); snap(st.t, T); snap(st.b, B)
    } else {
      // 가는 방향의 끝이 이끌고(LEAD) 반대쪽이 따라와요(TRAIL)
      const dx = (L + R) / 2 - (st.l.t + st.r.t) / 2
      const dy = (T + B) / 2 - (st.t.t + st.b.t) / 2
      const horizontal = Math.abs(dx) >= Math.abs(dy)
      const fwd = horizontal ? dx > 0 : dy > 0
      const [lo, hi] = horizontal ? [st.l, st.r] : [st.t, st.b]
      const [clo, chi] = horizontal ? [st.t, st.b] : [st.l, st.r]
      tune(fwd ? hi : lo, SPRING.lead)
      tune(fwd ? lo : hi, SPRING.trail)
      tune(clo, SPRING.lead)
      tune(chi, SPRING.lead)
      st.l.t = L; st.r.t = R; st.t.t = T; st.b.t = B
    }
    // 처음 나타날 땐 바로 보여요 (페이지를 열 때 선택 표시가 늦게 뜨지 않게)
    if (!st.el || reduced()) snap(st.o, 1)
    else st.o.t = 1
    st.el = el
  }

  render()
  kick()
}

function render() {
  for (const [root, st] of pills) {
    const s = root.style
    s.setProperty('--pill-x', `${st.l.x.toFixed(2)}px`)
    s.setProperty('--pill-y', `${st.t.x.toFixed(2)}px`)
    s.setProperty('--pill-w', `${Math.max(0, st.r.x - st.l.x).toFixed(2)}px`)
    s.setProperty('--pill-h', `${Math.max(0, st.b.x - st.t.x).toFixed(2)}px`)
    s.setProperty('--pill-o', Math.min(1, Math.max(0, st.o.x)).toFixed(3))
  }
}

/* ── 한 개의 rAF 루프: 움직이는 스프링이 있을 때만 돌아요 ───────────── */
let raf = 0
let last = 0
function frame(now) {
  const dt = Math.min((now - last) / 1000, 1 / 30)
  last = now
  let busy = false
  for (const st of pills.values()) {
    for (let i = 0; i < 4; i++) {
      for (const s of [st.l, st.r, st.t, st.b, st.o]) step(s, dt / 4)
    }
    for (const s of [st.l, st.r, st.t, st.b, st.o]) {
      if (settled(s)) snap(s, s.t)
      else busy = true
    }
  }
  render()
  raf = busy ? requestAnimationFrame(frame) : 0
}
function kick() {
  if (raf) return
  last = performance.now()
  raf = requestAnimationFrame(frame)
}

let queued = false
function schedule() {
  if (queued) return
  queued = true
  requestAnimationFrame(() => {
    queued = false
    sync()
  })
}

let started = false
export function startMotion() {
  if (started || typeof document === 'undefined') return
  started = true
  new MutationObserver(schedule).observe(document.body, {
    subtree: true,
    childList: true,
    attributes: true,
    attributeFilter: ['class', 'aria-selected', 'aria-current', 'aria-pressed', 'hidden'],
  })
  window.addEventListener('resize', schedule)
  document.fonts?.ready.then(schedule)
  schedule()
}
