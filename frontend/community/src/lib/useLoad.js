import { useCallback, useEffect, useState } from 'react'

/**
 * 자료를 불러와요. key 가 바뀌면 다시 불러오고, 늦게 온 예전 응답은 버려요.
 *   const { data, error, retry } = useLoad(() => getRecipe(id), id)   // 둘 다 없으면 불러오는 중
 */
export function useLoad(load, key) {
  const [state, setState] = useState({})
  const [turn, setTurn] = useState(0)
  const current = `${key}#${turn}`

  useEffect(() => {
    let alive = true
    load().then(
      (data) => alive && setState({ current, data }),
      (error) => alive && setState({ current, error }),
    )
    return () => {
      alive = false
    }
    // load 는 그릴 때마다 새로 만들어져서, 다시 부를지는 current 로만 정해요
  }, [current])

  const retry = useCallback(() => setTurn((n) => n + 1), [])
  const fresh = state.current === current
  return { data: fresh ? state.data : undefined, error: fresh ? state.error : undefined, retry }
}
