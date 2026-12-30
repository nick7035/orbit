import { useCallback, useEffect, useRef, useState } from 'react'
import { api, upload } from '../../../api.js'
import { formatBytes } from '../../../format.js'
import { CATEGORIES } from '../common/codes.js'
import { safeUrl } from '../common/parts.jsx'
import { categoryLabel } from './marketText.js'
import CatArt from './CatArt.jsx'
import { isCodeLink, shownLinks } from './workLinks.js'
import SafeImg from '../common/SafeImg.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'
import { tidyUrl, withHttps } from '../../../lib/webUrl.js'

/**
 * 직접 등록 작업물 (V39 profile_works): Orbit 밖에서 한 작업을 링크(노션·드라이브·사이트…)와 파일(PDF·이미지)로 보여 줘요.
 * Orbit 팀 프로젝트 포트폴리오에는 "Orbit에서 진행" 태그가 붙고, 여기 올린 것에는 안 붙어요.
 */

const KIND = {
  NOTION: { icon: '📝', label: '노션' },
  DRIVE: { icon: '📁', label: '구글 드라이브' },
  GITHUB: { icon: '🌐', label: '사이트' }, // github.io 로 올린 완성된 사이트 (저장소는 shownLinks 가 숨겨요)
  FIGMA: { icon: '🎨', label: 'Figma' },
  YOUTUBE: { icon: '▶', label: '유튜브' },
  OTHER: { icon: '🔗', label: '링크' },
}

/** 작업물 카드 한 장 (보기 전용) */
export function WorkCard({ work, mine }) {
  const links = shownLinks(work.links)
  return (
    <article className="mk-work">
      <div className={`mk-work-cover${work.coverUrl ? ' has-img' : ''}`} data-cat={work.category ?? 'NONE'}>
        <SafeImg src={work.coverUrl} alt="" loading="lazy" fallback={<><span>{categoryLabel(work.category)}</span><CatArt category={work.category} /></>} />
      </div>
      <div className="mk-work-body">
        <div className="mk-work-title">
          <span className="pill mk-badge-work">직접 등록</span>
          {work.title}
          {mine && !work.isPublic && <span className="pill">비공개</span>}
        </div>
        {work.summary && <p className="muted small" style={{ margin: 0, whiteSpace: 'pre-wrap' }}>{work.summary}</p>}
        {links.length > 0 && (
          <div className="mk-work-links">
            {links.map((l) => (
              <a key={l.id} className="mk-link-chip" href={safeUrl(l.url) ?? undefined} target="_blank" rel="noopener noreferrer nofollow">
                <span aria-hidden="true">{KIND[l.kind]?.icon ?? '🔗'}</span>{l.title || KIND[l.kind]?.label || '링크'}
              </a>
            ))}
          </div>
        )}
        {work.files.length > 0 && (
          <div className="mk-work-files">
            {work.files.map((f) => (
              <a key={f.id} className="mk-link-chip" href={f.viewUrl} target="_blank" rel="noopener noreferrer"
                title={f.viewable ? '새 창에서 보기' : '내려받기'}>
                <span aria-hidden="true">{f.image ? '🖼' : f.mimeType === 'application/pdf' ? '📄' : '⬇'}</span>
                {f.name} <span className="muted">{formatBytes(f.sizeBytes)}</span>
              </a>
            ))}
          </div>
        )}
      </div>
    </article>
  )
}

/** 프로필의 작업물 목록 (팀 프로필 화면) */
export function WorksSection({ profileId, mine }) {
  const [works, setWorks] = useState(null)
  useEffect(() => {
    api(`/api/market/profiles/${profileId}/works`).then(setWorks).catch(() => setWorks([]))
  }, [profileId])
  if (!works || works.length === 0) return null
  return (
    <section className="card">
      <h2>작업물 <span className="muted small">{works.length}</span></h2>
      <p className="hint muted" style={{ marginBottom: 12 }}>전문가가 직접 등록한 작업이에요. Orbit 안에서 진행한 기록(인증)과는 달라요.</p>
      <div className="mk-works">{works.map((w) => <WorkCard key={w.id} work={w} mine={mine} />)}</div>
    </section>
  )
}

const EMPTY = { title: '', summary: '', category: '', isPublic: true, links: [{ title: '', url: '' }] }
const FILE_MAX = 20 * 1024 * 1024
const FILES_MAX = 10

/** 나를 어필하기: 작업물 만들기·고치기·파일 올리기 */
export function WorksEditor({ profileId }) {
  const [works, setWorks] = useState(null)
  const [editing, setEditing] = useState(null) // null | 'new' | work
  const [error, setError] = useState('')

  const load = useCallback(() => {
    api(`/api/market/profiles/${profileId}/works`).then(setWorks).catch((e) => setError(e.message))
  }, [profileId])
  useEffect(load, [load])

  const remove = async (w) => {
    if (!(await askConfirm({ title: '작업물 지우기', description: `"${w.title}" 작업물을 지울까요?\n올린 파일도 같이 지워져요.`, confirmText: '지우기', danger: true }))) return
    api(`/api/market/works/${w.id}`, { method: 'DELETE' }).then(load).catch((e) => setError(e.message))
  }

  return (
    <section className="card">
      <div className="row between mk-section-head">
        <h2>작업물 · 직접 등록</h2>
        {editing !== 'new' && <button type="button" className="btn btn-primary" onClick={() => setEditing('new')}>+ 작업물 추가</button>}
      </div>
      <p className="muted small mk-lead">
        Orbit 밖에서 한 작업도 보여 줄 수 있어요. 완성된 사이트, 노션, 구글 드라이브, Figma 링크나 PDF·이미지 파일을 올려 주세요.
        Orbit에서 한 프로젝트에만 <b>Orbit에서 진행</b> 표시가 붙어서 서로 구분돼요.
      </p>
      {error && <p className="error-banner">{error}</p>}
      {editing === 'new' && (
        <WorkForm profileId={profileId} onDone={() => { setEditing(null); load() }} onCancel={() => setEditing(null)} />
      )}
      {works?.length === 0 && editing !== 'new' && <p className="empty">아직 등록한 작업물이 없어요.</p>}
      <div className="mk-works" style={{ marginTop: 12 }}>
        {works?.map((w) => (editing?.id === w.id
          ? <div key={w.id} style={{ gridColumn: '1 / -1' }}><WorkForm profileId={profileId} work={w} onDone={() => { setEditing(null); load() }} onCancel={() => setEditing(null)} /></div>
          : (
            <div key={w.id} ref={menuScope(() => ({
              title: w.title,
              items: [
                { key: 'wk-edit', label: '고치기·파일', icon: 'edit', onSelect: () => setEditing(w) },
                { key: 'wk-add', label: '작업물 추가', icon: 'plus', onSelect: () => setEditing('new') },
                { divider: true },
                { key: 'wk-del', label: '작업물 지우기', icon: 'trash', danger: true, onSelect: () => remove(w) },
              ],
            }))}>
              <WorkCard work={w} mine />
              <div className="row" style={{ marginTop: 6 }}>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => setEditing(w)}>고치기·파일</button>
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => remove(w)}>지우기</button>
              </div>
            </div>
          )))}
      </div>
    </section>
  )
}

/** 작업물 쓰기·고치기. nextOrder: 새 작업물을 포트폴리오 맨 뒤에 놓을 순서 값 (안 주면 서버 기본 0 = 맨 앞) */
export function WorkForm({ profileId, work, nextOrder, onDone, onCancel }) {
  const [form, setForm] = useState(() => (work ? {
    title: work.title, summary: work.summary ?? '', category: work.category ?? '', isPublic: work.isPublic,
    links: work.links.length ? work.links.map((l) => ({ title: l.title ?? '', url: l.url })) : [{ title: '', url: '' }],
  } : EMPTY))
  const [current, setCurrent] = useState(work ?? null) // 저장된 작업물
  const [pending, setPending] = useState([]) // 저장 전에 고른 파일 (저장하면서 올려요)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const fileInput = useRef(null)
  const working = useRef(false) // 저장·올리기 중에는 또 시작하지 않아요
  const alive = useRef(true)
  useEffect(() => {
    alive.current = true
    return () => { alive.current = false }
  }, [])
  const setLink = (i, k, v) => setForm({ ...form, links: form.links.map((l, j) => (j === i ? { ...l, [k]: v } : l)) })

  const save = async (e) => {
    e.preventDefault()
    if (working.current) return
    const links = form.links.map((l) => ({ ...l, url: withHttps(l.url) })).filter((l) => l.url)
    if (links.some((l) => isCodeLink(l.url))) {
      setError('GitHub 주소는 넣을 수 없어요. 의뢰인이 바로 볼 수 있게 완성된 사이트 주소나 화면 사진을 넣어 주세요')
      return
    }
    working.current = true
    setBusy(true)
    setError('')
    const body = { ...form, category: form.category || null, links,
      ...(!current && nextOrder != null ? { sortOrder: nextOrder } : {}) }
    try {
      let saved = current
        ? await api(`/api/market/works/${current.id}`, { method: 'PUT', body: JSON.stringify(body) })
        : await api(`/api/market/profiles/${profileId}/works`, { method: 'POST', body: JSON.stringify(body) })
      setCurrent(saved)
      // 저장 전에 고른 사진·파일을 이어서 올려요
      const failed = []
      const left = [] // 못 올린 파일은 남겨 둬서 다시 저장하면 이어서 올려요
      for (const f of pending) {
        if (!alive.current) return
        try {
          saved = await upload(`/api/market/works/${saved.id}/files`, f).promise
          setCurrent(saved)
        } catch (err) {
          failed.push(`${f.name}: ${err.message}`)
          left.push(f)
        }
      }
      if (!alive.current) return
      setPending(left)
      if (failed.length) setError(`저장했지만 올리지 못한 파일이 있어요. 다시 저장하면 이어서 올려요. ${failed.join(' / ')}`)
      else onDone()
    } catch (err) {
      if (alive.current) setError(err.message)
    } finally {
      working.current = false
      if (alive.current) setBusy(false)
    }
  }

  const addFiles = async (picked) => {
    setError('')
    const already = (current?.files.length ?? 0) + pending.length
    const files = picked.filter((f) => f.size <= FILE_MAX).slice(0, Math.max(0, FILES_MAX - already))
    if (files.length < picked.length) setError(`파일은 20MB 까지, 작업물당 ${FILES_MAX}개까지 올릴 수 있어요`)
    if (!current) { // 아직 저장 전: 골라 두고 저장할 때 올려요
      setPending((p) => [...p, ...files])
      return
    }
    if (working.current) return
    working.current = true
    setBusy(true) // 올리는 동안 저장·취소·다른 파일 올리기를 잠가요
    try {
      for (const f of files) {
        if (!alive.current) return
        try {
          const next = await upload(`/api/market/works/${current.id}/files`, f).promise
          if (alive.current) setCurrent(next)
        } catch (err) {
          if (alive.current) setError(`${f.name}: ${err.message}`)
        }
      }
    } finally {
      working.current = false
      if (alive.current) setBusy(false)
    }
  }

  const removeFile = (f) => {
    api(`/api/market/work-files/${f.id}`, { method: 'DELETE' }).then(setCurrent).catch((e) => setError(e.message))
  }

  return (
    <form className="mk-pf-form" onSubmit={save} style={{ marginTop: 12 }}>
      <label className="field"><span>제목</span>
        <input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} required maxLength={200}
          placeholder="작업 제목" />
      </label>
      <label className="field"><span>소개</span>
        <textarea rows={3} maxLength={5000} value={form.summary} onChange={(e) => setForm({ ...form, summary: e.target.value })}
          placeholder="무엇을 만들었고, 어떤 역할을 했는지" />
      </label>
      <div className="row wrap">
        <label className="field" style={{ minWidth: 180 }}><span>분야</span>
          <select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>
            <option value="">선택 안 함</option>
            {CATEGORIES.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
          </select>
        </label>
        <label className="check"><input type="checkbox" checked={form.isPublic} onChange={(e) => setForm({ ...form, isPublic: e.target.checked })} />프로필에 공개</label>
      </div>
      <div className="field"><span>사진·파일 (첫 사진이 표지 · 이미지·PDF 는 바로 보기 · 파일당 20MB · {FILES_MAX}개까지)</span>
        {current?.files.map((f) => (
          <div className="row" key={f.id}>
            <a className="grow small" href={f.viewUrl} target="_blank" rel="noopener noreferrer">{f.name}</a>
            <span className="muted small">{formatBytes(f.sizeBytes)}</span>
            <button type="button" className="btn-ghost btn-sm" onClick={() => removeFile(f)}>지우기</button>
          </div>
        ))}
        {pending.map((f, i) => (
          <div className="row" key={`p${i}`}>
            <span className="grow small">{f.name} <span className="muted">· 저장하면 올라가요</span></span>
            <span className="muted small">{formatBytes(f.size)}</span>
            <button type="button" className="btn-ghost btn-sm" onClick={() => setPending(pending.filter((_, j) => j !== i))}>빼기</button>
          </div>
        ))}
        {(current?.files.length ?? 0) + pending.length < FILES_MAX && (
          <button type="button" className="btn btn-secondary btn-sm" style={{ alignSelf: 'flex-start' }} disabled={busy}
            onClick={() => fileInput.current?.click()}>+ 사진·파일 고르기</button>
        )}
        <input ref={fileInput} type="file" hidden multiple accept="image/*,application/pdf,.ppt,.pptx,.doc,.docx,.key,.zip"
          onChange={(e) => { addFiles([...e.target.files]); e.target.value = '' }} />
      </div>

      <div className="field"><span>링크 (선택 · 완성된 사이트, 노션, Figma, 유튜브 등)</span>
        {form.links.map((l, i) => (
          <div className="row" key={i}>
            <input style={{ maxWidth: 180 }} value={l.title} placeholder="이름 (선택)" maxLength={100} onChange={(e) => setLink(i, 'title', e.target.value)} />
            <input className="grow" value={l.url} placeholder="https://" maxLength={1000} onChange={(e) => setLink(i, 'url', e.target.value)} {...tidyUrl(l.url, (v) => setLink(i, 'url', v))} />
            <button type="button" className="btn-ghost btn-sm" aria-label="링크 빼기" onClick={() => setForm({ ...form, links: form.links.filter((_, j) => j !== i) })}>×</button>
          </div>
        ))}
        {form.links.length < 10 && (
          <button type="button" className="btn btn-secondary btn-sm" style={{ alignSelf: 'flex-start' }}
            onClick={() => setForm({ ...form, links: [...form.links, { title: '', url: '' }] })}>+ 링크 추가</button>
        )}
      </div>

      {error && <p className="error-banner">{error}</p>}
      <div className="row">
        <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '저장 중…' : '저장'}</button>
        {/* 파일은 고르는 즉시 올라가서, 저장된 작업물이 있으면 닫을 때도 목록을 새로 불러요 */}
        <button type="button" className="btn btn-secondary" disabled={busy} onClick={current ? onDone : onCancel}>{current && !work ? '닫기' : '취소'}</button>
      </div>
    </form>
  )
}
