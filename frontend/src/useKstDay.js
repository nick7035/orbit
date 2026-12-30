import { useEffect, useState } from 'react'
import { kstDayKey } from './format.js'

/** 오늘(한국 날짜 'YYYY-MM-DD'). 화면을 켜 둔 채 자정을 넘기거나 다른 탭에서 돌아왔을 때 날이 바뀌었으면 다시 그려요 */
export function useKstDay() {
  const [day, setDay] = useState(() => kstDayKey())
  useEffect(() => {
    const check = () => setDay(kstDayKey())
    const timer = window.setInterval(check, 60_000)
    document.addEventListener('visibilitychange', check)
    return () => {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', check)
    }
  }, [])
  return day
}
