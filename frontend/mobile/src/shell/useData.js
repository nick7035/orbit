import { useCallback, useEffect, useRef, useState } from 'react'
import { get } from '../../../src/api.js'
import { useMobile } from './navigation.jsx'

// 주소가 바뀌거나 새 요청이 먼저 끝나면 옛 결과를 버려요.
export default function useData(path, onError) {
  const { fail } = useMobile()
  const [result, setResult] = useState({})
  const seq = useRef(0)
  const handler = useRef()
  handler.current = onError
  const reload = useCallback(() => {
    if (!path) return
    const n = ++seq.current
    get(path).then(data => {
      if (n === seq.current) setResult({ path, data })
    }).catch(e => {
      if (n !== seq.current || fail(e)) return
      handler.current?.(e)
      setResult({ path, error: e.message })
    })
  }, [path, fail])
  useEffect(() => {
    reload()
    return () => { seq.current++ }
  }, [reload])
  return { ...(path && result.path === path ? result : {}), reload }
}
