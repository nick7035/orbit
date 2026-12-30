import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'

/**
 * 경비·준비물처럼 한 번 불러와, 저장할 때마다 서버가 준 전체 목록으로 갈아 끼우는 자료.
 *   const { data, error, load, accept, save } = useTripData(path)
 * - error : 아직 하나도 못 받았을 때만 채워요 (받아 둔 것이 있으면 새로고침이 실패해도 화면은 그대로)
 * - accept(next) : 창에서 저장하고 받은 목록 넣기
 * - save(promise) : 지우기·체크처럼 바로 보내는 요청. 실패하면 던져요
 * 저장보다 먼저 나간 불러오기가 늦게 와도 방금 바꾼 것을 되돌리지 않아요
 */
export function useTripData(path, enabled = true) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const turn = useRef(0) // 불러오기를 시작할 때와 끝날 때가 다르면 그 답은 버려요
  const pending = useRef(0)
  const mixed = useRef(false) // 저장이 겹쳐서 어느 답이 최신인지 모를 때

  const load = useCallback(() => {
    if (!enabled) return
    const mine = ++turn.current
    setError('')
    api(path)
      .then((next) => { if (mine === turn.current) setData(next) })
      .catch((e) => { if (mine === turn.current) setError(e.message) })
  }, [path, enabled])
  useEffect(() => {
    setData(null)
    load()
    return () => { turn.current += 1 }
  }, [load])

  const accept = useCallback((next) => {
    turn.current += 1
    setError('')
    setData(next)
  }, [])

  const save = useCallback(async (promise) => {
    turn.current += 1
    if (pending.current) mixed.current = true
    pending.current += 1
    try {
      const next = await promise
      accept(next)
      return next
    } catch (e) {
      mixed.current = true
      throw e
    } finally {
      pending.current -= 1
      if (!pending.current && mixed.current) {
        mixed.current = false
        load()
      }
    }
  }, [accept, load])

  return { data, error: data ? '' : error, load, accept, save }
}
