import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import ImageUpload from '../common/ImageUpload.jsx'
import MarketShell from '../common/layout.jsx'
import { ServiceCard } from './ShopCards.jsx'
import { CATEGORIES, TIERS, won } from './marketText.js'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import './shop.css'
import MoneyInput from '../common/MoneyInput.jsx'
import { suggestSteps } from '../common/MilestoneEditor.jsx'

/**
 * 서비스 판매하기 (/market/sell, 고치기는 /market/sell?edit=서비스번호) — A 담당
 * 패키지 3단 입력표 + 추가 옵션 + 포트폴리오 연결 + 카드 미리보기. 저장하면 작성 중, 판매 시작은 따로.
 */
const blankPkg = (tier, on) => ({ tier, on, name: '', price: '', days: '', revisions: '1', description: '', includes: '', steps: [] })

/**
 * 패키지 단계 (예: 시안 40% → 최종 60%). 비어 있으면 "한 번에 납품" (작업 100% 한 단계).
 * 주문하면 이 단계대로 외주 단계가 생기고, 마감일은 작업 기간을 비율대로 나눠 정해요.
 */
function PackageSteps({ value, onChange, disabled, label }) {
  const sum = value.reduce((a, m) => a + (Number(m.ratioPct) || 0), 0)
  const set = (i, key, v) => onChange(value.map((m, j) => (j === i ? { ...m, [key]: v } : m)))
  return (
    <div className="mk-pkg-steps">
      <ol>
        {value.map((m, i) => (
          <li key={i}>
            <input value={m.title} disabled={disabled} placeholder={`${i + 1}단계`} aria-label={`${label} ${i + 1}단계 이름`}
              onChange={(e) => set(i, 'title', e.target.value)} />
            <div className="mk-pkg-step-ratio">
              <input type="number" min="1" max="100" value={m.ratioPct} disabled={disabled} aria-label={`${label} ${i + 1}단계 비율(%)`}
                onChange={(e) => set(i, 'ratioPct', e.target.value)} />
              <span className="muted">%</span>
              <button type="button" className="btn-ghost btn-sm" disabled={disabled} aria-label={`${label} ${i + 1}단계 빼기`}
                onClick={() => onChange(value.filter((_, j) => j !== i))}>×</button>
            </div>
          </li>
        ))}
      </ol>
      <div className="mk-pkg-steps-foot">
        <button type="button" className="btn-ghost btn-sm" disabled={disabled || value.length >= 10}
          onClick={() => onChange([...value, { title: '', ratioPct: String(Math.max(1, 100 - sum)) }])}>+ 단계</button>
        <span className={`small ${sum === 100 ? 'muted' : 'bad'}`}>합계 {sum}%</span>
      </div>
    </div>
  )
}

export default function SellPage() {
  const [params] = useSearchParams()
  const editId = params.get('edit')
  return <SellForm key={editId ?? 'new'} editId={editId} /> // 고치기 ↔ 새 등록을 오갈 때 내용을 비워요
}

function SellForm({ editId }) {
  const user = useLoginUser()
  const navigate = useNavigate()
  const [createdId, setCreatedId] = useState(null) // 저장은 됐는데 판매 시작만 실패하면, 다시 누를 때 같은 서비스를 고쳐요

  const [profiles, setProfiles] = useState(null) // [{id, label}]
  const [portfolios, setPortfolios] = useState([])
  const [form, setForm] = useState({
    profileId: '', title: '', category: '', description: '', thumbnailUrl: '',
    packages: TIERS.map((t) => blankPkg(t.value, t.value === 'BASIC')),
    options: [], portfolioIds: [],
  })
  const [status, setStatus] = useState(null)
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false) // 저장을 두 번 눌러도 서비스는 하나만 만들어요

  // 팔 수 있는 프로필 (개인 + 내가 관리하는 팀 중 프로필이 있는 것)
  useEffect(() => {
    if (!user) return
    api('/api/market/profiles/me').then((m) => {
      const list = []
      if (m.personal) list.push({ id: m.personal.id, label: `개인 · ${m.personal.name}` })
      m.teams.filter((t) => t.canManage && t.profile).forEach((t) => list.push({ id: t.profile.id, label: `팀 · ${t.teamName}` }))
      setProfiles(list)
      setForm((f) => (f.profileId || !list[0] ? f : { ...f, profileId: list[0].id }))
    }).catch((e) => setError(e.message))
  }, [user])

  // 고치기: 기존 내용 채우기
  useEffect(() => {
    if (!editId) return
    api(`/api/market/services/${editId}`).then((s) => {
      if (!s.mine) return setError('내 서비스만 고칠 수 있어요')
      setStatus(s.status)
      setForm({
        profileId: s.seller.id, title: s.title, category: s.category ?? '', description: s.description ?? '',
        thumbnailUrl: s.thumbnailUrl ?? '',
        packages: TIERS.map((t) => {
          const k = s.packages.find((x) => x.tier === t.value)
          return k
            ? { tier: t.value, on: true, name: k.name ?? '', price: String(k.price), days: String(k.days), revisions: String(k.revisions), description: k.description ?? '', includes: k.includes.join('\n'), steps: (k.milestones ?? []).map((m) => ({ title: m.title, ratioPct: String(m.ratioPct) })) }
            : blankPkg(t.value, false)
        }),
        options: s.options.map((o) => ({ title: o.title, price: String(o.price), extraDays: o.extraDays ? String(o.extraDays) : '' })),
        portfolioIds: s.portfolios.map((f) => f.id),
      })
    }).catch((e) => setError(e.message))
  }, [editId])

  // 고른 프로필의 포트폴리오 (붙일 수 있는 것)
  useEffect(() => {
    if (!form.profileId) return undefined
    let alive = true // 프로필을 빨리 바꾸면 늦게 온 이전 프로필 목록은 버려요
    api(`/api/market/profiles/${form.profileId}/candidates`)
      .then((rows) => {
        if (!alive) return
        const list = rows.filter((r) => r.portfolio).map((r) => r.portfolio)
        setPortfolios(list)
        // 다른 프로필의 포트폴리오를 골라 둔 채로 저장하지 않게 지금 프로필 것만 남겨요
        const ids = new Set(list.map((x) => x.id))
        setForm((f) => ({ ...f, portfolioIds: f.portfolioIds.filter((x) => ids.has(x)) }))
      })
      .catch(() => alive && setPortfolios([]))
    return () => { alive = false }
  }, [form.profileId])

  if (!user) {
    return (
      <MarketShell><div className="mk-page"><section className="card mk-empty-card">
        <p className="muted">로그인하면 서비스를 판매할 수 있어요.</p>
        <button type="button" className="btn btn-primary" onClick={() => askMarketLogin(`/market/sell${editId ? `?edit=${editId}` : ''}`)}>로그인 / 회원가입</button>
      </section></div></MarketShell>
    )
  }
  if (profiles && profiles.length === 0) {
    return (
      <MarketShell><div className="mk-page"><section className="card mk-empty-card">
        <h2>먼저 마켓 프로필을 만들어 주세요</h2>
        <p className="muted">서비스는 개인 프로필이나 팀 프로필(팀장·관리자)로 팔 수 있어요.</p>
        <Link className="btn btn-primary" to="/market/profile">프로필 만들기</Link>
      </section></div></MarketShell>
    )
  }

  const setPkg = (i, key, value) => setForm((f) => ({ ...f, packages: f.packages.map((k, j) => (j === i ? { ...k, [key]: value } : k)) }))
  const setOpt = (i, key, value) => setForm((f) => ({ ...f, options: f.options.map((o, j) => (j === i ? { ...o, [key]: value } : o)) }))
  const togglePf = (pid) => setForm((f) => ({ ...f, portfolioIds: f.portfolioIds.includes(pid) ? f.portfolioIds.filter((x) => x !== pid) : [...f.portfolioIds, pid] }))
  const num = (v) => (v === '' || v == null ? null : Number(v))

  const body = () => ({
    profileId: Number(form.profileId),
    title: form.title,
    category: form.category || null,
    description: form.description,
    thumbnailUrl: form.thumbnailUrl,
    packages: form.packages.filter((k) => k.on).map((k) => ({
      tier: k.tier, name: k.name, price: num(k.price), days: num(k.days), revisions: num(k.revisions) ?? 0,
      description: k.description, includes: k.includes.split('\n').map((x) => x.trim()).filter(Boolean),
      milestones: k.steps.length > 1 ? k.steps.map((m) => ({ title: m.title.trim(), ratioPct: Number(m.ratioPct) || 0 })) : [],
    })),
    options: form.options.map((o) => ({ title: o.title, price: num(o.price), extraDays: num(o.extraDays) ?? 0 })),
    portfolioIds: form.portfolioIds,
  })

  /** 숫자 칸 확인 (음수·소수점·너무 큰 수). 문제가 있으면 문구 */
  const numberProblem = () => {
    const int = (v, min, max) => v !== '' && v != null && Number.isInteger(Number(v)) && Number(v) >= min && Number(v) <= max
    for (const k of form.packages.filter((x) => x.on)) {
      const name = k.name || TIERS.find((t) => t.value === k.tier)?.label || k.tier
      if (!int(k.price, 1000, 1_000_000_000)) return `${name} 가격은 1,000원 ~ 10억 원 사이의 정수로 적어 주세요`
      if (!int(k.days, 1, 3650)) return `${name} 작업 기간은 1일 ~ 3650일 사이로 적어 주세요`
      if (k.revisions !== '' && !int(k.revisions, 0, 100)) return `${name} 무료 수정 횟수는 0 ~ 100회로 적어 주세요`
      if (k.steps.length > 1) {
        if (k.steps.some((m) => !m.title.trim())) return `${name} 단계 이름을 적어 주세요`
        if (k.steps.some((m) => !int(m.ratioPct, 1, 100))) return `${name} 단계 비율은 1~100 사이의 정수로 적어 주세요`
        const total = k.steps.reduce((a, m) => a + Number(m.ratioPct), 0)
        if (total !== 100) return `${name} 단계 비율을 모두 더하면 100 이 되어야 해요 (지금 ${total}%)`
        if (k.steps.length > Number(k.days)) return `${name} 단계가 작업 기간(${k.days}일)보다 많아요`
      }
    }
    for (const o of form.options) {
      if (o.price !== '' && !int(o.price, 0, 1_000_000_000)) return `'${o.title || '옵션'}' 가격은 0원 ~ 10억 원 사이의 정수로 적어 주세요`
      if (o.extraDays !== '' && !int(o.extraDays, -365, 365)) return `'${o.title || '옵션'}' 추가 기간은 -365 ~ 365일로 적어 주세요`
    }
    return ''
  }

  const save = (publish) => {
    if (savingRef.current) return
    const bad = numberProblem()
    if (bad) {
      setError(bad)
      return
    }
    savingRef.current = true
    setSaving(true)
    setError('')
    const target = editId ?? createdId
    const req = target
      ? api(`/api/market/services/${target}`, { method: 'PUT', body: JSON.stringify(body()) })
      : api('/api/market/services', { method: 'POST', body: JSON.stringify(body()) })
    req
      .then((s) => { setCreatedId(s.id); return s })
      .then((s) => (publish && s.status !== 'PUBLISHED'
        ? api(`/api/market/services/${s.id}/status`, { method: 'PATCH', body: JSON.stringify({ status: 'PUBLISHED' }) })
        : s))
      // 새로 올리든 고치든 저장하면 마이룸 › 판매 상품으로 돌아와요
      .then(() => navigate('/market/products'))
      .catch((e) => setError(e.message))
      .finally(() => {
        savingRef.current = false
        setSaving(false)
      })
  }

  const on = form.packages.filter((k) => k.on && k.price !== '' && Number(k.price) > 0) // 음수 가격은 미리 보기에 넣지 않아요
  const minPrice = on.length ? Math.min(...on.map((k) => Number(k.price))) : null
  const profileName = profiles?.find((p) => String(p.id) === String(form.profileId))?.label.split(' · ')[1]
  const preview = {
    id: 0, title: form.title || '서비스 제목', category: form.category || null, thumbnailUrl: form.thumbnailUrl || null,
    status: status ?? 'DRAFT', minPrice, profileName: profileName ?? '나', ownerType: profileName && profiles?.find((p) => String(p.id) === String(form.profileId))?.label.startsWith('팀') ? 'TEAM' : 'USER',
    verifiedProjects: form.portfolioIds.length, reviewCount: 0, orders: 0,
  }

  return (
    <MarketShell><div className="mk-page">
      <Link to="/market/products" className="mk-back">← 내 서비스</Link>
      <header className="mk-head">
        <div>
          <h1 className="mk-title">{editId ? '서비스 고치기' : '서비스 등록'}</h1>
          <p className="muted">저장하면 '작성 중'이에요. 판매를 시작해야 마켓 목록에 보여요.</p>
        </div>
      </header>

      <div className="mk-two">
        <div className="mk-sell">
          <section className="card mk-form">
            <h2>기본 정보</h2>
            {/* 왼쪽 절반: 프로필·제목·분야, 오른쪽 절반: 썸네일 (좁은 화면에서는 한 줄로) */}
            <div className="mk-sell-basic">
              <div className="mk-sell-basic-col">
                <label className="field"><span>어느 프로필로 팔까요</span>
                  <select value={form.profileId} disabled={!!editId || createdId != null} onChange={(e) => setForm({ ...form, profileId: e.target.value, portfolioIds: [] })}>
                    {profiles?.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
                  </select>
                </label>
                <label className="field"><span>서비스 제목 <em className="mk-req">필수</em></span>
                  <input type="text" value={form.title} maxLength={200} placeholder="서비스 제목" onChange={(e) => setForm({ ...form, title: e.target.value })} />
                </label>
                <label className="field"><span>분야</span>
                  <select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>
                    <option value="">기타</option>
                    {CATEGORIES.map((c) => <option key={c.value} value={c.value}>{c.label}</option>)}
                  </select>
                </label>
              </div>
              <div className="field"><span>썸네일 사진 <em className="muted small">비우면 분야 색으로 보여요</em></span>
                <ImageUpload value={form.thumbnailUrl} onChange={(url) => setForm((f) => ({ ...f, thumbnailUrl: url }))} label="썸네일 올리기" />
              </div>
            </div>
            <label className="field"><span>설명</span>
              <textarea rows={5} maxLength={10000} value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} />
            </label>
          </section>

          <section className="card">
            <h2>가격별 서비스 구성 <span className="muted small">기본형은 필수예요</span></h2>
            <p className="muted small mk-pkg-hint">단계를 나누면 의뢰인이 단계마다 확인하고 그만큼씩 지급해요. 큰 작업일수록 나누는 게 서로 안전해요.</p>
            <div className="table-wrap">
              <table className="table mk-pkg-table">
                <thead>
                  <tr>
                    <th scope="col" />
                    {form.packages.map((k, i) => (
                      <th key={k.tier} scope="col">
                        <label className="check">
                          <input type="checkbox" checked={k.on} disabled={k.tier === 'BASIC'} onChange={(e) => setPkg(i, 'on', e.target.checked)} />
                          {TIERS[i].label}
                        </label>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {[
                    ['name', '이름', 'text', TIERS.map((t) => t.label)],
                    ['price', '가격 (원)', 'number'],
                    ['days', '작업 기간 (일)', 'number'],
                    ['revisions', '무료 수정 (회)', 'number'],
                  ].map(([key, label, type, ph]) => (
                    <tr key={key}>
                      <th scope="row">{label}</th>
                      {form.packages.map((k, i) => (
                        <td key={k.tier}>
                          {key === 'price'
                            ? <MoneyInput value={k[key]} disabled={!k.on} aria-label={`${TIERS[i].label} ${label}`} onChange={(e) => setPkg(i, key, e.target.value)} />
                            : <input type={type} min={key === 'days' ? 1 : 0} value={k[key]} disabled={!k.on} placeholder={ph?.[i] ?? ''}
                              aria-label={`${TIERS[i].label} ${label}`} onChange={(e) => setPkg(i, key, e.target.value)} />}
                        </td>
                      ))}
                    </tr>
                  ))}
                  <tr>
                    <th scope="row">포함 내용<br /><small className="muted">한 줄에 하나</small></th>
                    {form.packages.map((k, i) => (
                      <td key={k.tier}>
                        <textarea rows={4} value={k.includes} disabled={!k.on} aria-label={`${TIERS[i].label} 포함 내용`}
                          placeholder={'기획서\n디자인 시안 1종'} onChange={(e) => setPkg(i, 'includes', e.target.value)} />
                      </td>
                    ))}
                  </tr>
                  <tr>
                    <th scope="row">단계<br /><small className="muted">나눠 받고 지급</small></th>
                    {form.packages.map((k, i) => (
                      <td key={k.tier}>
                        {k.steps.length === 0 ? (
                          <div className="mk-pkg-steps-empty">
                            <span className="muted small">한 번에 받기</span>
                            <button type="button" className="btn btn-surface btn-sm" disabled={!k.on}
                              onClick={() => setPkg(i, 'steps', suggestSteps(form.category).map((m) => ({ title: m.title, ratioPct: String(m.ratioPct) })))}>
                              단계 나누기
                            </button>
                          </div>
                        ) : (
                          <PackageSteps value={k.steps} disabled={!k.on} label={TIERS[i].label} onChange={(v) => setPkg(i, 'steps', v)} />
                        )}
                      </td>
                    ))}
                  </tr>
                  <tr>
                    <th scope="row">설명</th>
                    {form.packages.map((k, i) => (
                      <td key={k.tier}>
                        <input value={k.description} disabled={!k.on} aria-label={`${TIERS[i].label} 설명`} onChange={(e) => setPkg(i, 'description', e.target.value)} />
                      </td>
                    ))}
                  </tr>
                </tbody>
              </table>
            </div>
          </section>

          <section className="card">
            <div className="row between mk-section-head">
              <h2>추가 옵션</h2>
              <button type="button" className="btn btn-surface" onClick={() => setForm({ ...form, options: [...form.options, { title: '', price: '', extraDays: '' }] })}>+ 옵션</button>
            </div>
            {form.options.length === 0 && <p className="muted small">예: 관리자 웹 추가 +200,000원 +5일, 빠른 작업 +50,000원 −3일</p>}
            <ul className="mk-opt-edit">
              {form.options.length > 0 && (
                // 칸마다 무엇을 적는지 (값을 지우면 placeholder 가 사라져서 머리줄로 보여 줘요)
                <li className="mk-opt-head" aria-hidden="true">
                  <span>옵션 이름</span><span>추가 가격</span><span>추가 기간(일)</span><span />
                </li>
              )}
              {form.options.map((o, i) => (
                <li key={i}>
                  <input value={o.title} placeholder="옵션 이름" aria-label="옵션 이름" onChange={(e) => setOpt(i, 'title', e.target.value)} />
                  <MoneyInput value={o.price} placeholder="+원" aria-label="옵션 가격" onChange={(e) => setOpt(i, 'price', e.target.value)} />
                  <input type="number" value={o.extraDays} placeholder="일" aria-label="추가 기간(일)" title="옵션을 고르면 늘어나는 작업 일수. 안 늘면 비워 두고, 빨라지면 -3 처럼 적어요" onChange={(e) => setOpt(i, 'extraDays', e.target.value)} />
                  <button type="button" className="icon-btn" aria-label="옵션 빼기" onClick={() => setForm({ ...form, options: form.options.filter((_, j) => j !== i) })}>×</button>
                </li>
              ))}
            </ul>
          </section>

          <section className="card">
            <h2>포트폴리오 연결</h2>
            {portfolios.length === 0
              ? <p className="muted small">이 프로필에 담긴 포트폴리오가 없어요. <Link to="/market/portfolio">포트폴리오</Link>에서 먼저 담아 주세요.</p>
              : (
                <div className="mk-chips">
                  {portfolios.map((f) => (
                    <button key={f.id} type="button" className={`mk-cat${form.portfolioIds.includes(f.id) ? ' on' : ''}`}
                      aria-pressed={form.portfolioIds.includes(f.id)} onClick={() => togglePf(f.id)}>
                      {f.title || f.teamName}{!f.isPublic && ' (비공개)'}
                    </button>
                  ))}
                </div>
              )}
          </section>

          {error && <p className="error-banner">{error}</p>}
          <div className="row mk-sell-actions">
            <button type="button" className="btn btn-surface" disabled={saving} onClick={() => save(false)}>{saving ? '저장 중…' : '저장'}</button>
            {status !== 'PUBLISHED' && <button type="button" className="btn btn-primary" disabled={saving} onClick={() => save(true)}>저장하고 판매 시작</button>}
          </div>
        </div>

        <aside className="mk-preview sticky">
          <p className="mk-preview-label">마켓 카드 미리보기</p>
          <div className="mk-preview-card"><ServiceCard card={preview} showStatus /></div>
          {minPrice != null && <p className="hint muted">목록에는 시작 가격이 {won(minPrice)}으로 표시돼요.</p>}
        </aside>
      </div>
    </div></MarketShell>
  )
}
