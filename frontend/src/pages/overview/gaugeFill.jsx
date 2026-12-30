import { useEffect, useRef, useState } from 'react'
import './gauge-fill.css'

/**
 * 대시보드 진행률 막대가 들어올 때 0에서 차오르고, 숫자도 0%부터 같이 올라가요.
 * 마음에 안 들면 아래 GAUGE_FILL 을 false 로 바꾸면 원래처럼 바로 그 값으로 보여요.
 */
export const GAUGE_FILL = true

/** 막대(.hd-bar)에 덧붙일 클래스 */
export const fillClass = GAUGE_FILL ? ' hd-fill-in' : ''

const DURATION = 1000
const easeOut = (t) => 1 - (1 - t) ** 3
const reduced = () => typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches

/** 숫자가 이전 값(처음엔 0)에서 value 까지 막대와 같은 속도로 올라가요 */
export function CountUp({ value }) {
  const [shown, setShown] = useState(GAUGE_FILL && !reduced() ? 0 : value)
  const from = useRef(GAUGE_FILL && !reduced() ? 0 : value)

  useEffect(() => {
    if (!GAUGE_FILL || reduced()) {
      setShown(value)
      return undefined
    }
    const start = from.current
    const began = performance.now()
    let frame = 0
    const tick = (now) => {
      const t = Math.min(1, (now - began) / DURATION)
      const v = Math.round(start + (value - start) * easeOut(t))
      setShown(v)
      from.current = v
      if (t < 1) frame = requestAnimationFrame(tick)
    }
    frame = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(frame)
  }, [value])

  return shown
}
