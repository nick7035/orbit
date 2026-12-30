import { useEffect, useState } from 'react'

/** 남은 초. start(60) 으로 시작하면 1초마다 줄어요 (인증 코드 다시 받기) */
export default function useCountdown() {
  const [left, setLeft] = useState(0)

  useEffect(() => {
    if (left <= 0) return undefined
    const timer = setTimeout(() => setLeft(left - 1), 1000)
    return () => clearTimeout(timer)
  }, [left])

  return [left, setLeft]
}
