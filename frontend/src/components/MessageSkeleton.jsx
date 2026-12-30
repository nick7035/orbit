import { useEffect, useState } from 'react'
import './message-skeleton.css'

/**
 * 대화를 불러오는 동안 보이는 말풍선 뼈대.
 * 금방(delay 안에) 오면 아무것도 보이지 않아요. 짧은 로딩에 뼈대가 번쩍이면 오히려 깜빡여 보여서요.
 */
export default function MessageSkeleton({ delay = 300 }) {
  const [shown, setShown] = useState(false)
  useEffect(() => {
    const t = setTimeout(() => setShown(true), delay)
    return () => clearTimeout(t)
  }, [delay])
  if (!shown) return null
  return (
    <div className="msg-skeleton" aria-hidden="true">
      <div className="msg-skeleton-row"><span className="msg-skeleton-avatar" /><span className="msg-skeleton-bubble w1" /></div>
      <div className="msg-skeleton-row"><span className="msg-skeleton-avatar" /><span className="msg-skeleton-bubble w2" /></div>
      <div className="msg-skeleton-row is-mine"><span className="msg-skeleton-bubble w3" /></div>
      <div className="msg-skeleton-row"><span className="msg-skeleton-avatar" /><span className="msg-skeleton-bubble w4" /></div>
    </div>
  )
}

/** 불러온 대화를 살짝(0.15초) 나타나게 해요. 움직임 줄이기 설정이면 바로 보여요 */
export function fadeIn(el) {
  if (!el?.animate || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return
  el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 150, easing: 'ease-out' })
}
