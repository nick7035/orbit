import { useLayoutEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import WeatherBrief from './WeatherWidget.jsx'
import { useNow } from './useNow.js'
import './top-strip.css'

/**
 * 대시보드를 볼 때 위 막대(알림·새 팀 버튼 줄)에 글자로 띄우는 것: 왼쪽 시계, 오른쪽 오늘 날씨.
 * 위젯이 아니라서 옮기거나 뺄 수 없어요. 위 막대의 빈자리(#ws-topbar-slot, AppShell)에 끼워 넣어요
 */
export default function TopStrip({ teamId }) {
  const [slot, setSlot] = useState(null)
  useLayoutEffect(() => setSlot(document.getElementById('ws-topbar-slot')), [])
  if (!slot) return null
  return createPortal(
    <div className="hd-top">
      <Clock />
      <WeatherBrief key={teamId} teamId={teamId} />
    </div>,
    slot,
  )
}

const DATE = new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' })
const two = (n) => String(n).padStart(2, '0')

function Clock() {
  const now = new Date(useNow())
  const time = `${two(now.getHours())}:${two(now.getMinutes())}`
  return (
    <div className="hd-top-clock">
      <time className="hd-top-time num" dateTime={time}>{time}</time>
      <span className="hd-top-date">{DATE.format(now)}</span>
    </div>
  )
}
