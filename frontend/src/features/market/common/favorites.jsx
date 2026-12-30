import { useEffect, useState, useSyncExternalStore } from 'react'
import { useLocation } from 'react-router-dom'
import { del, get, put } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import Icon from '../../../components/Icon.jsx'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'

/**
 * 찜 (하트). 찜한 번호를 한 번만 받아서 목록·상세의 하트가 나눠 써요.
 *   <FavoriteButton kind="services" id={card.id} name={card.title} />        카드 위 동그란 하트
 *   <FavoriteButton kind="profiles" id={p.id} name={p.name} labeled />       "찜하기" 글자가 있는 버튼 (상세)
 * kind: 'profiles' | 'services' | 'requests'. 로그인 전이면 누를 때 로그인 창을 띄워요.
 */
const EMPTY = { profiles: new Set(), services: new Set(), requests: new Set() }
let state = { userId: null, ids: EMPTY }
let loading = null
const listeners = new Set()
const emit = (next) => {
  state = next
  listeners.forEach((fn) => fn())
}
const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}
const read = () => state

function load(userId) {
  if (state.userId === userId || loading === userId) return
  loading = userId
  get('/api/market/favorites/ids')
    .then((r) => {
      if (loading !== userId) return
      emit({ userId, ids: { profiles: new Set(r.profiles), services: new Set(r.services), requests: new Set(r.requests) } })
    })
    .catch(() => {}) // 못 받으면 빈 하트로 둬요. 다음 화면에서 다시 받아요
    .finally(() => { if (loading === userId) loading = null })
}

function mark(kind, id, on) {
  const next = new Set(state.ids[kind])
  if (on) next.add(id)
  else next.delete(id)
  emit({ ...state, ids: { ...state.ids, [kind]: next } })
}

export function FavoriteButton({ kind, id, name, labeled = false }) {
  const user = useLoginUser()
  const { pathname, search } = useLocation()
  const { userId, ids } = useSyncExternalStore(subscribe, read)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const me = user?.id ?? null
  useEffect(() => { if (me != null) load(me) }, [me])
  useEffect(() => {
    if (!error) return undefined
    const t = setTimeout(() => setError(''), 4000)
    return () => clearTimeout(t)
  }, [error])
  const ready = me != null && userId === me
  const on = ready && ids[kind].has(id)

  const toggle = (e) => {
    // 카드 전체가 링크라서 누른 게 상세 열기로 번지지 않게 막아요
    e.preventDefault()
    e.stopPropagation()
    if (me == null) return askMarketLogin(pathname + search)
    if (!ready) return load(me)
    if (busy) return undefined
    setBusy(true)
    setError('')
    mark(kind, id, !on) // 먼저 칠하고, 저장하지 못하면 되돌려요
    const path = `/api/market/favorites/${kind}/${id}`
    return (on ? del(path) : put(path))
      .catch((err) => { mark(kind, id, on); setError(err.message) })
      .finally(() => setBusy(false))
  }

  return (
    <span className={`mk-fav-wrap${labeled ? ' is-labeled' : ''}`}>
      <button type="button" className={labeled ? `btn btn-secondary mk-fav-btn${on ? ' is-on' : ''}` : `mk-fav${on ? ' is-on' : ''}`}
        aria-pressed={on} aria-label={`${name} ${on ? '찜 풀기' : '찜하기'}`} title={on ? '찜 풀기' : '찜하기'} onClick={toggle}>
        <Icon name="heart" size={18} filled={on} />{labeled && (on ? '찜했어요' : '찜하기')}
      </button>
      {error && <span className="mk-fav-error" role="alert">{error}</span>}
    </span>
  )
}

/** 카드(링크) 위에 하트를 올려요. 링크 안에 버튼을 넣지 않으려고 감싸서 겹쳐 둬요 */
export function WithFavorite({ kind, id, name, children }) {
  return (
    <div className={`mk-fav-card is-${kind}`}>
      {children}
      <FavoriteButton kind={kind} id={id} name={name} />
    </div>
  )
}
