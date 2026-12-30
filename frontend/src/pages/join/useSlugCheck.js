import { useEffect, useState } from 'react'
import { api } from '../../api.js'

/**
 * 입력하는 동안 주소를 쓸 수 있는지 확인해요 (400ms 뒤에).
 * 지금 값에 대한 답이 오기 전이거나 값이 비었으면 null, 오면 { available, message }
 */
export default function useSlugCheck(slug) {
  const [result, setResult] = useState(null)
  const value = slug.trim()

  useEffect(() => {
    if (!value) return
    let alive = true
    const timer = setTimeout(() => {
      api(`/api/teams/slug-check?slug=${encodeURIComponent(value)}`)
        .then((res) => alive && setResult({ ...res, slug: value }))
        .catch(() => {}) // 확인에 실패해도 저장할 때 서버가 다시 검사해요
    }, 400)
    return () => {
      alive = false
      clearTimeout(timer)
    }
  }, [value])

  return value && result?.slug === value ? result : null
}
