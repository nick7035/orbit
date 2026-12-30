import { useCallback, useSyncExternalStore } from 'react'

/** 화면이 미디어 조건에 맞는지 (맞고 안 맞고가 바뀌면 다시 그려요). 예: useMedia('(max-width: 960px)') */
export default function useMedia(query) {
  const subscribe = useCallback((onChange) => {
    const mq = window.matchMedia(query)
    mq.addEventListener('change', onChange)
    return () => mq.removeEventListener('change', onChange)
  }, [query])
  return useSyncExternalStore(subscribe, () => window.matchMedia(query).matches)
}
