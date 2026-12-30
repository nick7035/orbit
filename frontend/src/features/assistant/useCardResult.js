import { useEffect, useRef, useState } from 'react'

/**
 * 확인 카드(만들기·지우기·취소)의 결과 상태와 잠금. 화면 상태와 대화에 저장된 결과(onSettle)를 함께 바꿔요.
 * 카드가 사라진 뒤(창을 닫은 사이)에 끝나도 대화에는 남고, 다시 열면 저장된 결과로 맞춰요.
 * status: idle | busy | done | cancelled | blocked. lock 은 같은 카드를 두 번 실행하지 않게 해요.
 */
export default function useCardResult(saved, firstShown, onSettle) {
  const [status, setStatusState] = useState(saved?.status ?? 'idle')
  const [shown, setShownState] = useState(saved?.shown ?? firstShown)
  const [error, setErrorState] = useState(saved?.error ?? '')
  const lock = useRef(saved?.status === 'busy' || saved?.status === 'done')
  const latest = useRef({ status: saved?.status ?? 'idle', shown: saved?.shown ?? firstShown, error: saved?.error ?? '' })

  const save = (patch) => {
    latest.current = { ...latest.current, ...patch }
    onSettle?.(latest.current)
  }
  const setStatus = (v) => { setStatusState(v); save({ status: v }) }
  const setShown = (v) => { setShownState(v); save({ shown: v }) }
  const setError = (v) => { setErrorState(v); save({ error: v }) }

  // 창을 닫았다 연 사이에 끝났으면 (저장된 결과가 바뀌면) 그 결과로 맞춰요
  useEffect(() => {
    if (!saved || saved.status === latest.current.status) return
    latest.current = { ...latest.current, ...saved }
    setStatusState(saved.status)
    if (saved.shown) setShownState(saved.shown)
    setErrorState(saved.error ?? '')
    lock.current = saved.status === 'busy' || saved.status === 'done'
  }, [saved])

  return { status, shown, error, lock, setStatus, setShown, setError }
}
