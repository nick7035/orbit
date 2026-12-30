import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { get, post } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { ago } from '../cloud/CloudPage.jsx'
import { changeRow, DocRow } from './DocMenu.jsx'
import { titleOf } from './docName.js'

/** 문서 목록 (최근에 고친 순서). q: 이름 찾기, stamp 가 바뀌면 다시 불러요 */
export function useDocs(teamId, query, stamp) {
  const [page, setPage] = useState(null) // { items, next, q }
  const [error, setError] = useState('')
  const [more, setMore] = useState(false)
  const seq = useRef(0)
  const revision = useRef(0)
  const change = (id, fields) => {
    revision.current++
    setPage((p) => p && { ...p, items: changeRow(p.items, id, fields) })
  }
  const receive = useCallback(async (url, mine) => {
    // 요청 중 줄을 고쳤으면 같은 쪽을 다시 받아요
    while (mine === seq.current) {
      const before = revision.current
      const found = await get(url)
      if (before === revision.current) return found
    }
  }, [])
  const q = query.trim()

  const reload = useCallback(async () => {
    const mine = ++seq.current
    setError('')
    try {
      const found = await receive(`/api/teams/${teamId}/documents${q ? `?q=${encodeURIComponent(q)}` : ''}`, mine)
      if (mine === seq.current) setPage({ ...found, q })
    } catch (e) {
      if (mine === seq.current) setError(e.message)
    }
  }, [teamId, q, receive])

  useEffect(() => {
    const timer = setTimeout(reload, q ? 250 : 0)
    return () => clearTimeout(timer)
  }, [reload, q, stamp])

  const loadMore = async () => {
    const mine = seq.current
    setMore(true)
    try {
      const params = new URLSearchParams({ before: page.next, ...(page.q && { q: page.q }) })
      const found = await receive(`/api/teams/${teamId}/documents?${params}`, mine)
      // 그사이 고친 문서는 맨 위로 옮겨 가서 두 번 올 수 있어요
      if (mine === seq.current) setPage((p) => ({ ...found, q: p.q, items: [...p.items, ...found.items.filter((d) => !p.items.some((x) => x.id === d.id))] }))
    } catch (e) {
      if (mine === seq.current) setError(e.message)
    } finally {
      setMore(false)
    }
  }
  return { page, error, reload, loadMore, more, change }
}

/** 양식: 새 문서를 이 글로 시작해요 */
const TEMPLATES = [
  { name: '회의 메모', icon: 'chat', about: '논의 · 결정 · 할 일', text: '## 논의한 것\n\n- \n\n## 결정한 것\n\n- \n\n## 할 일\n\n- [ ] \n' },
  { name: '할 일 목록', icon: 'checklist', about: '오늘 · 이번 주 · 나중에', text: '## 오늘\n\n- [ ] \n\n## 이번 주\n\n- [ ] \n\n## 나중에\n\n- [ ] \n' },
  { name: 'AI 작업 지시', icon: 'code', about: 'AI 도구에 그대로 줄 글', text: '## 만들 것\n\n\n\n## 지켜야 할 것\n\n- \n\n## 다 됐는지 보는 법\n\n- [ ] \n' },
]

/** 새 문서를 만들고 바로 열어요. create(양식) 또는 create() */
export function useNewDoc(teamId) {
  const navigate = useNavigate()
  const [making, setMaking] = useState(false)
  const [error, setError] = useState('')
  const create = async (template) => {
    setMaking(true)
    setError('')
    try {
      const doc = await post(`/api/teams/${teamId}/documents`, template ? { name: template.name, text: template.text } : {})
      navigate(`/teams/${teamId}/docs/${doc.fileId}`, { state: { fresh: true } })
    } catch (e) {
      setError(e.message)
    } finally {
      setMaking(false)
    }
  }
  return { create, making, error }
}

/** 문서 화면 왼쪽: 다른 문서로 바로 옮겨 가요 */
export function RecentDocs({ teamId, docs, menu, query, setQuery }) {
  const { page, loadMore, more } = docs
  const error = docs.error
  const fresh = useNewDoc(teamId)
  return (
    <aside className="docs-side is-left" aria-label="최근 문서">
      <div className="docs-side-head">
        <h2>최근 문서</h2>
        <button type="button" className="icon-btn" aria-label="새 문서" title="새 문서" onClick={() => fresh.create()} disabled={fresh.making}><Icon name="plus" size={16} /></button>
      </div>
      <input type="search" className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="이름으로 찾기" aria-label="문서 이름으로 찾기" />
      {(error || fresh.error) && <p className="bad small" role="alert">{error || fresh.error}</p>}
      {menu.undo}
      {page?.items.length === 0 && !page.next && <p className="muted small">찾는 문서가 없어요.</p>}
      <ul className="docs-side-list">
        {page?.items.map((d) => (
          <DocRow key={d.id} doc={d} menu={menu}>
            <span>{titleOf(d.name)}</span><small className="muted num">{ago(d.updatedAt)}</small>
          </DocRow>
        ))}
      </ul>
      {page?.next && <button type="button" className="btn btn-ghost btn-sm" onClick={loadMore} disabled={more}>{more ? '불러오는 중…' : '더 보기'}</button>}
    </aside>
  )
}

/** 목록 화면 오른쪽: 양식으로 시작하기 · 즐겨찾기 */
export function StartPanel({ teamId, menu, uploading }) {
  const { create, making, error } = useNewDoc(teamId)
  const stars = menu.stars.rows
  return (
    <aside className="docs-side is-start" aria-label="빠르게 시작하기">
      <h2>양식으로 시작하기</h2>
      <ul className="docs-side-list">
        {TEMPLATES.map((t) => (
          <li key={t.name}>
            <button type="button" className="docs-template" onClick={() => create(t)} disabled={making || uploading}>
              <Icon name={t.icon} size={17} />
              <span>{t.name}<small className="muted">{t.about}</small></span>
            </button>
          </li>
        ))}
      </ul>
      {error && <p className="bad small" role="alert">{error}</p>}
      <h2>즐겨찾기</h2>
      {stars?.length === 0 && <p className="muted small">문서 위의 별을 누르면 여기에 모여요.</p>}
      <ul className="docs-side-list">
        {stars?.map((f) => <DocRow key={f.id} doc={f} menu={menu}><span>{titleOf(f.name)}</span></DocRow>)}
      </ul>
    </aside>
  )
}
