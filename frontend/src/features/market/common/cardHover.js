/**
 * 마켓 카드(.bk-card · .st-tile)에 마우스를 올리면 디스코드 상점처럼 살짝 기울고, 빛이 마우스를 따라와요.
 * 카드마다 이벤트를 달지 않고 문서에 한 번만 달아요. 마우스가 있는 기기 + '움직임 줄이기'가 꺼져 있을 때만.
 *   카드에 CSS 변수로 넘겨요: --rx --ry (기울기, deg) · --mx --my (빛 위치, %)
 */
const SELECTOR = '.bk-card, .st-tile'
const MAX_TILT = 6 // 도

let installed = false
let current = null
let frame = 0

function reset(el) {
  if (!el) return
  el.style.removeProperty('--rx')
  el.style.removeProperty('--ry')
  el.style.removeProperty('--mx')
  el.style.removeProperty('--my')
}

export function installCardHover() {
  if (installed || typeof window === 'undefined') return
  installed = true
  const can = () => window.matchMedia('(hover: hover) and (pointer: fine)').matches
    && !window.matchMedia('(prefers-reduced-motion: reduce)').matches

  document.addEventListener('pointermove', (e) => {
    if (e.pointerType !== 'mouse' || !can()) return
    const card = e.target instanceof Element ? e.target.closest(SELECTOR) : null
    if (card !== current) {
      reset(current)
      current = card
    }
    if (!card) return
    cancelAnimationFrame(frame)
    frame = requestAnimationFrame(() => {
      const r = card.getBoundingClientRect()
      const x = (e.clientX - r.left) / r.width // 0 ~ 1
      const y = (e.clientY - r.top) / r.height
      card.style.setProperty('--ry', `${((x - 0.5) * 2 * MAX_TILT).toFixed(2)}deg`)
      card.style.setProperty('--rx', `${((0.5 - y) * 2 * MAX_TILT).toFixed(2)}deg`)
      card.style.setProperty('--mx', `${(x * 100).toFixed(1)}%`)
      card.style.setProperty('--my', `${(y * 100).toFixed(1)}%`)
    })
  }, { passive: true })

  document.addEventListener('pointerleave', () => { reset(current); current = null }, true)
  window.addEventListener('blur', () => { reset(current); current = null })
}
