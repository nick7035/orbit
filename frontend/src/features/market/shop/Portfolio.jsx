import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, upload } from '../../../api.js'
import { formatBytes } from '../../../format.js'
import Modal from '../../../components/Modal.jsx'
import Icon from '../../../components/Icon.jsx'
import { ImageViewer } from '../../../components/ImageViewer.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { safeUrl } from '../common/parts.jsx'
import { useKept } from '../common/kept.js'
import CatArt from './CatArt.jsx'
import { useSafeSrc } from '../common/SafeImg.jsx'
import { categoryLabel } from './marketText.js'
import { WorkForm } from './Works.jsx'
import { shownLinks } from './workLinks.js'
import './portfolio.css'

const NO_CASES = []

/**
 * 포트폴리오 (12/21 개편): 작업자가 자기를 내세우는 가장 중요한 공간이라 따로 한 판으로 보여 줘요.
 *   - Orbit 에서 진행한 프로젝트와 Orbit 밖에서 직접 올린 작업을 한 갤러리에 섞어요
 *   - 순서는 두 표의 sort_order 를 한 줄로 이어 써요 (0, 1, 2 …). 맨 앞 3개가 대표작이에요
 *   - Orbit에서 한 일은 사진 위에 "Orbit에서 진행" 태그가 붙고, 마우스를 올리면 진행 기록이 나와요 (Cover)
 *   - 공개 범위가 "결과물만" 이면 남에게는 할 일·파일 숫자를 보여 주지 않아요
 *   - 의뢰받아 끝낸 일(✓ 실제로 맡은 일)은 의뢰인이 허락하면 저절로 뒤에 붙어요. 순서를 정하거나 고칠 수 없어요
 * 내 작업실 › 포트폴리오 (PortfolioStudio) 와 공개 프로필 (PortfolioShowcase) 이 같이 써요.
 */
export const FEATURED = 3

const orbitItem = (pf, facts) => ({
  kind: 'orbit', key: `o-${pf.id}`, id: pf.id, teamId: pf.teamId, title: pf.title || pf.teamName, teamName: pf.teamName,
  summary: pf.summary, isPublic: pf.isPublic, sortOrder: pf.sortOrder ?? 0, visibility: pf.visibility, facts: pf.facts ?? facts,
  coverUrl: pf.coverUrl || null, raw: pf,
})
const workItem = (w) => ({
  kind: 'work', key: `w-${w.id}`, id: w.id, title: w.title, summary: w.summary, isPublic: w.isPublic, sortOrder: w.sortOrder ?? 0,
  coverUrl: w.coverUrl, category: w.category, links: shownLinks(w.links), files: w.files ?? [], raw: w,
})
const caseItem = (x) => ({
  kind: 'case', key: `c-${x.contractId}`, id: x.contractId, title: x.title, isPublic: true, coverUrl: x.coverUrl, category: x.category,
  rating: x.rating, summary: [x.completedOn && `${month(x.completedOn)}에 끝낸 일`, x.rating && `리뷰 ★ ${x.rating}`].filter(Boolean).join(' · '),
})
/** 순서대로: 같은 순서 값이면 Orbit 프로젝트 먼저 */
const sorted = (items) => [...items].sort((a, b) => a.sortOrder - b.sortOrder
  || (a.kind === b.kind ? a.id - b.id : a.kind === 'orbit' ? -1 : 1))

/** 공개 프로필: 전문가가 정한 순서대로, 그 뒤에 실제로 맡은 일(최근 것부터) */
export function mergePortfolio(portfolios = [], works = [], cases = []) {
  return [...sorted([...portfolios.map((pf) => orbitItem(pf)), ...works.map(workItem)]), ...cases.map(caseItem)]
}

const pctOf = (f) => (f?.totalTasks ? Math.round((f.doneTasks / f.totalTasks) * 100) : 0)
const month = (v) => (v ? String(v).slice(0, 7).replace('-', '.') : '')
const periodOf = (f) => {
  const a = month(f?.startedAt)
  const b = month(f?.finalDeadline)
  return a && b ? `${a} – ${b}` : a || b
}

/** 사진 위에 뜨는 한 줄. Orbit 에서 한 일에만 있어요. 할 일 진행은 과정까지 공개했을 때만 */
function madeInfo(item, process) {
  if (item.kind === 'case') return ['의뢰받아 끝낸 일', item.rating && `★ ${item.rating}`]
  const f = item.facts ?? {}
  return [`팀원 ${f.memberCount ?? 0}명`, periodOf(f), process && f.totalTasks > 0 && `할 일 ${pctOf(f)}% 완료`]
}

/** 표지: 사진이 없으면 분야 그림. Orbit 에서 한 일은 아래에 태그가 붙고, 마우스를 올리거나 키보드로 고르면 기록이 올라와요 */
function Cover({ item, process = false, mine = false }) {
  const [photo, fail] = useSafeSrc(item.coverUrl)
  const made = item.kind !== 'work'
  return (
    <div className={`pf-cover ${photo ? 'has-img' : 'is-art'}${made ? ' is-made' : ''}`} data-cat={photo ? undefined : item.category ?? 'NONE'}>
      {photo ? <img src={photo} alt="" loading="lazy" onError={fail} /> : <CatArt category={item.category} />}
      {!photo && item.category && <span className="pf-cover-cat">{categoryLabel(item.category)}</span>}
      {!photo && mine && item.kind === 'orbit' && <span className="pf-cover-none">아직 사진이 없어요</span>}
      {made && (
        <span className="pf-made">
          <b><Icon name="checkCircle" size={13} />Orbit에서 진행</b>
          <span><small>{madeInfo(item, process).filter(Boolean).map((x) => <i key={x}>{x}</i>)}</small></span>
        </span>
      )}
    </div>
  )
}

/** 카드 한 장. 표지를 누르면 자세히 보기(onOpen) */
export function PortfolioCard({ item, mine = false, onOpen, children }) {
  const process = mine || item.visibility === 'PROCESS'
  const label = `${item.title} 자세히 보기${item.kind === 'work' ? '' : ' (Orbit에서 진행)'}`
  return (
    <article className="pf-card">
      {item.kind === 'case'
        ? <Link className="pf-card-hit" to={`/market/cases/${item.id}`} aria-label={label}><Cover item={item} /></Link>
        : (
          <button type="button" className="pf-card-hit" onClick={() => onOpen?.(item)} aria-label={label}>
            <Cover item={item} process={process} mine={mine} />
          </button>
        )}
      <div className="pf-card-body">
        {mine && !item.isPublic && <div className="pf-card-badges"><span className="pill">비공개</span></div>}
        <h3 className="pf-card-title">{item.title}</h3>
        {item.summary && <p className="pf-card-sum">{item.summary}</p>}
        {children}
      </div>
    </article>
  )
}

/** 자세히 보기 창: 큰 표지 · 설명 · Orbit 기록 · 사진 · 링크 · 파일 */
export function PortfolioDetail({ item, mine = false, onClose }) {
  const [viewing, setViewing] = useState(null) // 크게 보는 사진
  const process = mine || item.visibility === 'PROCESS'
  const f = item.facts ?? {}
  const images = item.kind === 'orbit' ? (item.coverUrl ? [{ id: 0, name: item.title, viewUrl: item.coverUrl }] : []) : (item.files ?? []).filter((x) => x.image)
  const others = (item.files ?? []).filter((x) => !x.image)
  return (
    <Modal title={item.title} wide onClose={onClose}>
      {viewing && <ImageViewer url={viewing.viewUrl} name={viewing.name} onClose={() => setViewing(null)} />}
      <div className="pf-detail">
        {/* 사진 없는 프로젝트는 제목·숫자가 아래에 다 있어서 빈 표지를 크게 두지 않아요 */}
        {images.length > 0
          ? <div className="pf-shots">{images.map((x) => <button key={x.id} type="button" aria-label={`${x.name} 크게 보기`} onClick={() => setViewing(x)}><img src={x.viewUrl} alt="" loading="lazy" /></button>)}</div>
          : item.kind === 'work' && <Cover item={item} />}
        <div className="pf-card-badges">
          {item.kind === 'orbit' ? <span className="pill mk-badge-orbit">✓ Orbit에서 진행한 프로젝트</span> : <span className="pill mk-badge-work">직접 등록</span>}
          {item.kind === 'work' && item.category && <span className="mk-chip">{categoryLabel(item.category)}</span>}
        </div>
        {item.summary ? <p className="mk-prose">{item.summary}</p> : <p className="muted">설명이 아직 없어요.</p>}
        {item.kind === 'orbit' && (
          <dl className="pf-facts">
            <div><dt>팀원</dt><dd className="num">{f.memberCount ?? 0}명</dd></div>
            {periodOf(f) && <div><dt>기간</dt><dd className="num">{periodOf(f)}</dd></div>}
            {process && f.totalTasks > 0 && <div><dt>완료한 할 일</dt><dd className="num">{f.doneTasks}/{f.totalTasks} ({pctOf(f)}%)</dd></div>}
            {process && f.files > 0 && <div><dt>공유한 파일</dt><dd className="num">{f.files}개</dd></div>}
            {mine && <div><dt>공개 범위</dt><dd>{item.visibility === 'PROCESS' ? '과정까지' : '작업물만'}</dd></div>}
          </dl>
        )}
        {item.kind === 'orbit' && <p className="hint muted">숫자는 Orbit 보드 기록에서 바로 가져와서 전문가가 고칠 수 없어요.</p>}
        {item.links?.length > 0 && (
          <div className="pf-chips">
            {item.links.map((l) => (
              <a key={l.id} className="mk-link-chip" href={safeUrl(l.url) ?? undefined} target="_blank" rel="noopener noreferrer nofollow">
                <Icon name="link" size={14} />{l.title || l.url}
              </a>
            ))}
          </div>
        )}
        {others.length > 0 && (
          <div className="pf-chips">
            {others.map((x) => (
              <a key={x.id} className="mk-link-chip" href={x.viewUrl} target="_blank" rel="noopener noreferrer">
                <Icon name="file" size={14} />{x.name} <span className="muted">{formatBytes(x.sizeBytes)}</span>
              </a>
            ))}
          </div>
        )}
      </div>
    </Modal>
  )
}

/** 포트폴리오 갤러리 (공개 프로필 · 서비스 상세): 작은 카드를 정한 순서대로. 없으면 한 줄로만 알려요 */
export function PortfolioShowcase({ items, mine = false }) {
  const [open, setOpen] = useState(null)
  const shown = items && (mine ? items : items.filter((x) => x.isPublic))
  return (
    <section className="card pf-show" aria-label="포트폴리오">
      <h2>포트폴리오 {shown?.length > 0 && <span className="muted small num">{shown.length}</span>}</h2>
      {!shown ? <p className="muted mk-wait">불러오는 중…</p> : shown.length === 0 ? <p className="muted">공개한 포트폴리오가 아직 없어요.</p> : (
        <>
          <p className="muted small">'Orbit에서 진행' 표시는 기록이 남아 있는 일이에요. 표시가 없으면 전문가가 따로 올린 작업이에요.</p>
          <div className="pf-gallery">
            {shown.map((x) => <PortfolioCard key={x.key} item={x} mine={mine} onOpen={setOpen} />)}
          </div>
        </>
      )}
      {open && <PortfolioDetail item={open} mine={mine} onClose={() => setOpen(null)} />}
    </section>
  )
}

/** 한 작업에서 순서나 공개만 바꿔 저장해요. 서버는 통째로 받아서 나머지 값도 같이 보내요 (표지와 전에 한 동의는 안 보내면 그대로예요) */
function patchItem(profileId, it, change) {
  const r = it.raw
  const same = { title: r.title, summary: r.summary, isPublic: r.isPublic, sortOrder: it.sortOrder }
  return it.kind === 'orbit'
    ? api(`/api/market/profiles/${profileId}/portfolios/${it.teamId}`, {
      method: 'PUT', body: JSON.stringify({ ...same, visibility: r.visibility, isAssignment: r.isAssignment, ...change }),
    })
    : api(`/api/market/works/${it.id}`, {
      method: 'PUT', body: JSON.stringify({ ...same, category: r.category, links: (r.links ?? []).map((l) => ({ title: l.title, url: l.url })), ...change }),
    })
}

/** 순서 저장: 바뀐 것만 서버에 보내요 */
const saveOrder = (profileId, items) => Promise.all(items.map((it, i) => (it.sortOrder === i ? null : patchItem(profileId, it, { sortOrder: i }))))

/**
 * 내 작업실 › 포트폴리오: 갤러리로 보면서 고쳐요.
 *   끌어서(또는 ← → 버튼으로) 순서를 바꾸면 바로 저장돼요. 맨 앞 3개가 대표작이에요.
 *   onPreview: 공개 화면으로 보기 (AppealPanel 이 창을 열어요)
 */
export function PortfolioStudio({ profileId, onPreview }) {
  const [candidates, setCandidates] = useKept(`pf-candidates:${profileId}`)
  const [works, setWorks] = useKept(`pf-works:${profileId}`)
  const [keptCases, setCases] = useKept(`pf-cases:${profileId}`)
  const cases = keptCases ?? NO_CASES // 의뢰인이 허락한 끝난 일
  const [error, setError] = useState('')
  const [order, setOrder] = useState(null) // 끌어서 바꾸는 중인 순서 (저장 전)
  const [saving, setSaving] = useState('') // 저장하는 동안 보여 줄 말 (그동안 순서·공개를 또 바꾸지 못하게)
  const [open, setOpen] = useState(null) // 자세히 보기
  const [editing, setEditing] = useState(null) // { kind:'orbit', row } | { kind:'work', work|null }
  const [adding, setAdding] = useState(false)
  const [drag, setDrag] = useState(null)

  const load = useCallback(() => {
    setError('')
    api(`/api/market/profiles/${profileId}/cases`).then((d) => setCases(d.cases)).catch(() => {})
    return Promise.all([
      api(`/api/market/profiles/${profileId}/candidates`).then(setCandidates),
      api(`/api/market/profiles/${profileId}/works`).then(setWorks),
    ]).catch((e) => setError(e.message))
  }, [profileId, setCandidates, setWorks, setCases])
  useEffect(() => { load() }, [load])

  const items = useMemo(() => {
    if (!candidates || !works) return null
    return sorted([
      ...candidates.filter((r) => r.portfolio).map((r) => orbitItem(r.portfolio, r.facts)),
      ...works.map(workItem),
    ])
  }, [candidates, works])
  const list = order ?? items
  const unpicked = candidates?.filter((r) => !r.portfolio) ?? []
  const publicCount = list?.filter((x) => x.isPublic).length ?? 0

  const commit = async (next) => {
    setOrder(next)
    setSaving('순서 저장 중…')
    try {
      await saveOrder(profileId, next)
      await load()
    } catch (e) {
      setError(`순서를 저장하지 못했어요. ${e.message}`)
    } finally {
      setSaving('')
      setOrder(null)
    }
  }
  /** 카드에서 바로 공개 ↔ 비공개. Orbit 프로젝트는 처음 공개할 때 한 번만 팀원 동의를 물어요 */
  const setPublic = async (it, isPublic) => {
    const ask = isPublic && it.kind === 'orbit' && !it.raw.consentAt
    if (ask && !(await askConfirm({ title: '프로필에 공개', confirmText: '동의받았어요, 공개', description: `"${it.title}" 은(는) 팀원과 함께한 프로젝트예요.\n프로필에 보여 줘도 된다고 팀원에게 동의를 받았나요?` }))) return
    setSaving('공개 상태 저장 중…')
    try {
      await patchItem(profileId, it, { isPublic, ...(ask && { consent: true }) })
      await load()
    } catch (e) {
      setError(`공개 상태를 바꾸지 못했어요. ${e.message}`)
    } finally {
      setSaving('')
    }
  }
  const move = (from, to) => {
    if (!list || to < 0 || to >= list.length || from === to) return
    const next = [...list]
    const [x] = next.splice(from, 1)
    next.splice(to, 0, x)
    commit(next)
  }
  const remove = async (it) => {
    const what = it.kind === 'orbit' ? '포트폴리오에서 뺄까요?\nOrbit 프로젝트 기록은 그대로 남아요.' : '지울까요?\n올린 사진·파일도 같이 지워져요.'
    if (!(await askConfirm({ title: it.kind === 'orbit' ? '포트폴리오에서 빼기' : '작업 지우기', description: `"${it.title}" 을(를) ${what}`, confirmText: it.kind === 'orbit' ? '빼기' : '지우기', danger: true }))) return
    const url = it.kind === 'orbit' ? `/api/market/profiles/${profileId}/portfolios/${it.id}` : `/api/market/works/${it.id}`
    api(url, { method: 'DELETE' }).then(load).catch((e) => setError(e.message))
  }
  const edit = (it) => setEditing(it.kind === 'orbit'
    ? { kind: 'orbit', row: candidates.find((r) => r.teamId === it.teamId), sortOrder: it.sortOrder }
    : { kind: 'work', work: it.raw })
  const done = () => {
    setEditing(null)
    load()
  }

  return (
    <section className="pf-studio">
      <div className="pf-studio-head">
        <div>
          <h2>내 포트폴리오</h2>
          <p className="muted small">
            의뢰인이 가장 먼저 보는 곳이에요. 맨 앞 <b>{FEATURED}개가 대표작</b>으로 먼저 보여요. 끌어서 순서를 바꿔 보세요.
            {list && <> · 공개 {publicCount} / 전체 {list.length}</>}
            {saving && ` · ${saving}`}
          </p>
        </div>
        <div className="row">
          {onPreview && <button type="button" className="btn btn-surface" onClick={onPreview}><Icon name="eye" size={16} />공개 화면으로 보기</button>}
          <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}><Icon name="plus" size={16} />작업 추가</button>
        </div>
      </div>
      {error && <p className="error-banner">{error}</p>}
      {!list && !error && <p className="muted mk-wait">불러오는 중…</p>}

      {list?.length === 0 && (
        <div className="pf-empty">
          <b>첫 작업을 올려 보세요</b>
          <p className="muted">Orbit에서 진행한 프로젝트를 가져오면 'Orbit에서 진행' 표시가 붙어요. Orbit 밖에서 한 작업은 사진·PDF·링크로 직접 올릴 수 있어요.</p>
          <button type="button" className="btn btn-primary" onClick={() => setAdding(true)}>작업 추가</button>
        </div>
      )}

      {list?.length > 0 && (
        <ol className="pf-board">
          {list.map((it, i) => (
            <li key={it.key} className={`pf-slot${i < FEATURED ? ' is-featured' : ''}${drag === i ? ' is-drag' : ''}`}
              draggable={!saving} aria-busy={!!saving}
              onDragStart={(e) => { setDrag(i); e.dataTransfer.effectAllowed = 'move' }}
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => { e.preventDefault(); if (drag != null) move(drag, i); setDrag(null) }}
              onDragEnd={() => setDrag(null)}>
              {i < FEATURED && <span className="pf-slot-tag">대표작 {i + 1}</span>}
              <PortfolioCard item={it} mine onOpen={setOpen}>
                <label className="check pf-open"><input type="checkbox" checked={it.isPublic} disabled={!!saving} aria-label={`${it.title} 프로필에 공개`} onChange={(e) => setPublic(it, e.target.checked)} />프로필에 공개</label>
                <div className="pf-card-tools">
                  <button type="button" className="btn btn-ghost btn-sm pf-icon-btn" aria-label="앞으로" title="앞으로" disabled={i === 0 || !!saving} onClick={() => move(i, i - 1)}><Icon name="arrowLeft" size={15} /></button>
                  <button type="button" className="btn btn-ghost btn-sm pf-icon-btn" aria-label="뒤로" title="뒤로" disabled={i === list.length - 1 || !!saving} onClick={() => move(i, i + 1)}><Icon name="arrowRight" size={15} /></button>
                  <span className="grow" />
                  <button type="button" className="btn btn-surface btn-sm" onClick={() => edit(it)}>고치기</button>
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => remove(it)}>{it.kind === 'orbit' ? '빼기' : '지우기'}</button>
                </div>
              </PortfolioCard>
            </li>
          ))}
        </ol>
      )}

      <section className="pf-cases">
        <h3>실제로 맡은 일 {cases.length > 0 && <span className="muted small num">{cases.length}</span>}</h3>
        <p className="muted small">의뢰받은 일이 끝나고 의뢰인이 허락하면 저절로 들어와요. 공개 화면에서는 위 작업들 뒤에 보여요.</p>
        {cases.length > 0 && <div className="pf-gallery">{cases.map((x) => <PortfolioCard key={x.contractId} item={caseItem(x)} mine />)}</div>}
      </section>

      {adding && (
        <Modal title="작업 추가" wide onClose={() => setAdding(false)}>
          <div className="pf-add">
            <section>
              <h3><span className="pill mk-badge-orbit">✓ Orbit에서 진행</span> Orbit 프로젝트에서 가져오기</h3>
              <p className="muted small">Orbit에서 진행한 팀 프로젝트예요. 팀원 수·완료한 할 일 같은 기록이 같이 보여서 믿음을 줘요.</p>
              {!candidates && <p className="muted mk-wait">불러오는 중…</p>}
              {candidates && unpicked.length === 0 && <p className="empty">가져올 수 있는 프로젝트가 없어요. 이미 다 담았거나 아직 참여한 팀이 없어요.</p>}
              <ul className="pf-pick">
                {unpicked.map((r) => (
                  <li key={r.teamId}>
                    <div className="grow">
                      <b>{r.teamName}</b>
                      <p className="muted small">팀원 {r.facts.memberCount}명 · 할 일 {r.facts.doneTasks}/{r.facts.totalTasks} 완료{periodOf(r.facts) && ` · ${periodOf(r.facts)}`}</p>
                    </div>
                    <button type="button" className="btn btn-primary btn-sm"
                      onClick={() => { setAdding(false); setEditing({ kind: 'orbit', row: r, sortOrder: list?.length ?? 0 }) }}>가져오기</button>
                  </li>
                ))}
              </ul>
            </section>
            <section>
              <h3><span className="pill mk-badge-work">직접 등록</span> 직접 올리기</h3>
              <p className="muted small">Orbit 밖에서 한 작업이에요. 사진, PDF, 완성된 사이트나 Figma 링크로 보여 줘요. 첫 사진이 표지가 돼요.</p>
              <button type="button" className="btn btn-surface" onClick={() => { setAdding(false); setEditing({ kind: 'work', work: null }) }}>
                <Icon name="plus" size={16} />새 작업 올리기
              </button>
            </section>
          </div>
        </Modal>
      )}

      {editing?.kind === 'orbit' && editing.row && (
        <Modal title={editing.row.portfolio ? '포트폴리오 고치기' : 'Orbit 프로젝트 가져오기'} wide onClose={() => setEditing(null)}>
          <OrbitForm profileId={profileId} row={editing.row} sortOrder={editing.sortOrder} onDone={done} onCancel={() => setEditing(null)} />
        </Modal>
      )}
      {editing?.kind === 'work' && (
        <Modal title={editing.work ? '작업 고치기' : '새 작업 올리기'} wide onClose={done}>
          <WorkForm profileId={profileId} work={editing.work} nextOrder={list?.length ?? 0} onDone={done} onCancel={() => setEditing(null)} />
        </Modal>
      )}
      {open && <PortfolioDetail item={open} mine onClose={() => setOpen(null)} />}
    </section>
  )
}

/** Orbit 프로젝트를 포트폴리오에 담기·고치기. sortOrder 를 꼭 같이 보내요 (빼면 맨 앞으로 가요) */
function OrbitForm({ profileId, row, sortOrder, onDone, onCancel }) {
  const pf = row.portfolio
  const [form, setForm] = useState(() => ({
    title: pf?.title ?? '',
    summary: pf?.summary ?? '',
    visibility: pf?.visibility ?? 'RESULT',
    isAssignment: pf?.isAssignment ?? false,
    isPublic: pf?.isPublic ?? false,
    consent: Boolean(pf?.consentAt),
  }))
  const [cover, setCover] = useState(pf?.coverUrl ?? '')
  const [uploading, setUploading] = useState(false)
  const photoInput = useRef(null)
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState(false)
  const preview = orbitItem({ ...(pf ?? {}), id: pf?.id ?? 0, teamId: row.teamId, teamName: row.teamName, title: form.title, visibility: form.visibility, isPublic: form.isPublic, coverUrl: cover }, row.facts)
  const pickPhoto = async (file) => {
    if (!file) return
    if (file.size > 5 * 1024 * 1024) return setErr('사진은 5MB 까지 올릴 수 있어요')
    setUploading(true)
    setErr('')
    try {
      const r = await upload('/api/market/images', file).promise
      setCover(r.url)
    } catch (e2) {
      setErr(e2.message)
    } finally {
      setUploading(false)
    }
  }
  const save = (e) => {
    e.preventDefault()
    if (busy || uploading) return
    setBusy(true)
    // 표지: 사진 주소를 보내고, 뺐으면 빈 글자 (서버는 안 보내면 전 사진을 그대로 둬요)
    api(`/api/market/profiles/${profileId}/portfolios/${row.teamId}`, { method: 'PUT', body: JSON.stringify({ ...form, sortOrder, coverUrl: cover || '' }) })
      .then(onDone)
      .catch((e2) => setErr(e2.message))
      .finally(() => setBusy(false))
  }
  return (
    <form className="pf-orbit-form" onSubmit={save}>
      <div className="pf-orbit-side">
        <Cover item={preview} process />
        <div className="pf-cover-tools">
          <button type="button" className="btn btn-secondary btn-sm" disabled={uploading} onClick={() => photoInput.current?.click()}>
            <Icon name="upload" size={14} />{uploading ? '올리는 중…' : cover ? '사진 바꾸기' : '표지 사진 올리기'}
          </button>
          {cover && <button type="button" className="btn btn-ghost btn-sm" disabled={uploading} onClick={() => setCover('')}>사진 빼기</button>}
        </div>
        <p className="muted small">결과 화면 사진을 올리면 표지가 돼요. 없으면 기본 그림이 보여요. PNG·JPG·GIF·WEBP, 5MB 까지</p>
        <input ref={photoInput} type="file" hidden accept="image/png,image/jpeg,image/gif,image/webp"
          onChange={(e) => { pickPhoto(e.target.files?.[0]); e.target.value = '' }} />
      </div>
      <div className="pf-orbit-fields">
        <label className="field"><span>제목 <em className="muted small">비우면 팀 이름 ({row.teamName})</em></span>
          <input value={form.title} maxLength={200} placeholder={row.teamName} onChange={(e) => setForm({ ...form, title: e.target.value })} />
        </label>
        <label className="field"><span>설명 <em className="muted small">무엇을 만들었고 내가 무엇을 맡았는지</em></span>
          <textarea rows={5} maxLength={2000} value={form.summary} onChange={(e) => setForm({ ...form, summary: e.target.value })} />
        </label>
        <div className="field">
          <span>공개 범위</span>
          <div className="seg">
            <button type="button" className="seg-btn" aria-selected={form.visibility === 'RESULT'} onClick={() => setForm({ ...form, visibility: 'RESULT' })}>작업물만</button>
            <button type="button" className="seg-btn" aria-selected={form.visibility === 'PROCESS'} onClick={() => setForm({ ...form, visibility: 'PROCESS' })}>과정까지</button>
          </div>
          <em className="muted small">과정까지 공개하면 완료한 할 일·공유한 파일 수도 보여요.</em>
        </div>
        <label className="check"><input type="checkbox" checked={form.consent}
          onChange={(e) => setForm({ ...form, consent: e.target.checked, isPublic: e.target.checked ? form.isPublic : false })} />
          이 프로젝트를 프로필에 보여 주는 데 동의해요 (팀원과 상의했어요)</label>
        <label className="check"><input type="checkbox" checked={form.isPublic} disabled={!form.consent}
          onChange={(e) => setForm({ ...form, isPublic: e.target.checked })} />프로필에 공개</label>
        <p className="muted small">지금 공개하지 않아도 돼요. 담은 뒤 카드에서 언제든 바꿀 수 있어요.</p>
        {err && <p className="error-banner">{err}</p>}
        <div className="row">
          <button type="submit" className="btn btn-primary" disabled={busy || uploading}>{busy ? '저장 중…' : pf ? '저장' : '포트폴리오에 담기'}</button>
          <button type="button" className="btn btn-secondary" onClick={onCancel}>취소</button>
        </div>
      </div>
    </form>
  )
}
