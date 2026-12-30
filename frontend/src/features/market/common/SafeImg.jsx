import { useState } from 'react'

/**
 * 사진을 못 불러오면(지워졌거나 주소가 틀림) 깨진 사진 아이콘 대신 fallback 을 보여 줘요.
 *   <SafeImg src={url} alt="" fallback={<span>김</span>} />
 * 주소가 바뀌면 다시 시도해요.
 */
export function useSafeSrc(src) {
  const [bad, setBad] = useState(null)
  const ok = src && bad !== src ? src : null
  return [ok, () => setBad(src)]
}

export default function SafeImg({ src, fallback = null, ...rest }) {
  const [ok, fail] = useSafeSrc(src)
  return ok ? <img src={ok} onError={fail} {...rest} /> : fallback
}
