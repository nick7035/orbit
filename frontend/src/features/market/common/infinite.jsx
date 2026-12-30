import { useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { get } from '../../../api.js'
import { keep, recall } from './kept.js'

/**
 * 스크롤을 내리면 이어서 불러오는 목록 (12/24 에 쪽 번호 대신 넣었어요).
 *   const list = usePagedList(`/api/market/requests?${qs}`, `/api/market/requests/count?${qs}`, 12)
 *   {list.items?.map(…)}  <MoreEnd list={list} />
 */

/** 목록 끝이 가까워지면 onVisible. margin 만큼 미리 불러요 */
export function useInfinite(onVisible, enabled, margin = '120px') {
  const ref = useRef(null)
  const cb = useRef(onVisible)
  cb.current = onVisible
  useEffect(() => {
    const el = ref.current
    if (!el || !enabled) return undefined
    const io = new IntersectionObserver((entries) => entries[0].isIntersecting && cb.current(), { rootMargin: margin })
    io.observe(el)
    return () => io.disconnect()
  }, [enabled, margin])
  return ref
}

/** 상세를 보고 뒤로 왔을 때 불러 둔 만큼 그대로 보여 주려고 기억해요 (방문 기록 한 칸 + 목록 주소 → 불러온 것) */
const memory = new Map()
const MEMORY_MAX = 20
const remember = (id, data) => {
  memory.delete(id)
  memory.set(id, data)
  if (memory.size > MEMORY_MAX) memory.delete(memory.keys().next().value)
}

const withPage = (url, page, size) => `${url}${url.includes('?') ? '&' : '?'}page=${page}&size=${size}`

/**
 * @param url      목록 주소 (page·size 는 여기서 붙여요). null 이면 아직 부르지 않아요
 * @param countUrl 전체 개수 주소
 * 조건(url)이 바뀌면 보던 것을 남긴 채 첫 묶음부터 새로 받아요 (loading 으로 옅게 보여 줘요)
 */
export function usePagedList(url, countUrl, size) {
  const { key } = useLocation()
  const id = `${key}|${url}`
  const [data, setData] = useState(() => memory.get(id) ?? (url && recall(`list:${url}`))) // { url, items, total, next, more, old }. old = 메뉴로 다시 왔을 때 먼저 보여 주는 아까 본 첫 묶음
  const [loading, setLoading] = useState(false)
  const [loadingMore, setLoadingMore] = useState(false)
  const [error, setError] = useState('')
  const [failed, setFailed] = useState(false)
  const first = useRef(url) // 화면에 들어올 때의 목록 주소 (서비스 찾기 첫 화면은 null)
  const swapped = useRef(false)
  if (data && data.url !== first.current) swapped.current = true
  const now = useRef(url)
  now.current = url

  useEffect(() => {
    setLoadingMore(false)
    setFailed(false)
    setError('')
    if (!url) return undefined
    const kept = memory.get(id)
    if (kept) {
      setData(kept)
      setLoading(false)
      return undefined
    }
    const seen = recall(`list:${url}`)
    if (seen) setData(seen) // 아까 본 조건이면 바로 보여 주고 뒤에서 새로 받아요
    let alive = true
    setLoading(true)
    Promise.all([get(withPage(url, 0, size)), get(countUrl)])
      .then(([rows, total]) => {
        if (!alive) return
        const first = { url, items: rows, total, next: 1, more: rows.length === size }
        setData(first)
        keep(`list:${url}`, { ...first, old: true })
      })
      .catch((e) => alive && setError(e.message))
      .finally(() => alive && setLoading(false))
    return () => { alive = false }
  }, [url, countUrl, size]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (data && data.url === url && !data.old) remember(id, data)
  }, [id, data, url])

  const loadMore = () => {
    if (loading || loadingMore || !data?.more || data.url !== url) return
    setLoadingMore(true)
    setFailed(false)
    get(withPage(url, data.next, size))
      .then((rows) => {
        if (now.current !== url) return // 그사이 조건을 바꿨으면 버려요
        setData((prev) => {
          if (prev?.url !== url) return prev
          // 보는 사이 새 글이 올라오면 한 칸씩 밀려서 같은 것이 또 와요. 한 번만 보여 줘요
          const seen = new Set(prev.items.map((x) => x.id))
          return { ...prev, items: [...prev.items, ...rows.filter((x) => !seen.has(x.id))], next: prev.next + 1, more: rows.length === size }
        })
      })
      .catch(() => now.current === url && setFailed(true)) // 저절로 다시 부르지 않고 버튼을 보여 줘요
      .finally(() => now.current === url && setLoadingMore(false))
  }

  return {
    of: data?.url, // 지금 보여 주는 목록의 주소. 목록 상자의 key 로 쓰면 조건이 바뀔 때마다 새 목록이 떠올라요
    swapped: swapped.current, // 들어온 뒤 조건을 바꾼 적이 있는지. 처음 목록은 화면(useEnter)과 같이 떠오르니까 따로 움직이지 않아요
    items: data?.items ?? null, total: data?.total ?? 0, more: !!data?.more && !loading,
    loading: loading && !(data?.old && data.url === url), // 아까 본 것을 보여 주는 동안에는 옅게 하지 않아요
    loadingMore, failed, error, loadMore,
  }
}

/** 목록 맨 아래: 보이면 이어서 불러와요. 불러오지 못했으면 다시 부르는 버튼 */
export function MoreEnd({ list }) {
  const { more, loadingMore, failed, loadMore } = list
  const ref = useInfinite(loadMore, more && !loadingMore && !failed, '500px')
  if (!more) return null
  return (
    <div ref={ref} className="mk-more is-list muted small" role="status">
      {failed
        ? <>더 불러오지 못했어요. <button type="button" className="btn btn-ghost btn-sm" onClick={loadMore}>다시 불러오기</button></>
        : loadingMore ? '더 불러오는 중…' : ''}
    </div>
  )
}
