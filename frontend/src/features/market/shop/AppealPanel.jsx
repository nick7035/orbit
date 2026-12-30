import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../../api.js'
import { TeamProfileView } from './TeamProfilePage.jsx'
import Modal from '../../../components/Modal.jsx'
import ImageUpload from '../common/ImageUpload.jsx'
import { CATEGORIES } from './marketText.js'
import SkillPicker from './SkillPicker.jsx'
import './portfolio.css'

/**
 * 프로필 상태: 의뢰를 받거나 쉬거나 둘 중 하나예요. 쉬는 동안에는 프로필과 서비스가 찾기에서 같이 빠져요 (ShopRepository OPEN_PROFILE).
 * 서버 값은 두 개(isPublic · available)예요. 쉬어도 링크·예전 외주로는 볼 수 있게 isPublic 은 켜 둬요.
 * 예전에 숨겨 둔(isPublic = false) 프로필도 '쉴래요' 로 보이고, 고르지 않으면 숨긴 그대로 저장돼요.
 */
const STATES = [
  { value: 'OPEN', label: '의뢰 받아요', short: '의뢰 받는 중', hint: '찾기에 보이고 주문도 받아요', isPublic: true, available: true },
  { value: 'REST', label: '잠시 쉴래요', short: '쉬는 중', hint: '프로필과 서비스가 찾기에서 빠져요. 진행 중인 외주와 채팅은 그대로예요', isPublic: true, available: false },
]
const stateOf = (p) => (p.isPublic && p.available ? 'OPEN' : 'REST')
const shortState = (p) => STATES.find((s) => s.value === stateOf(p)).short

/**
 * 공개 프로필 고치기 — A 담당
 * 어느 프로필로 (개인 / 내가 관리하는 팀) 고른 뒤 사진·소개·분야·기술을 적고, 맨 아래 "저장하기" 하나로 저장해요.
 * 포트폴리오와 판매 상품은 마이룸(MyRoomPages)에 따로 있어요.
 */
export default function AppealPanel() {
  const [mine, setMine] = useState(null)
  const [who, setWho] = useState('me') // 'me' | teamId
  const [error, setError] = useState('')

  const load = useCallback(() => {
    api('/api/market/profiles/me').then(setMine).catch((e) => setError(e.message))
  }, [])
  useEffect(load, [load])

  if (!mine) return error ? <p className="error-banner">{error}</p> : <p className="muted mk-wait">불러오는 중…</p>

  const slots = [
    { key: 'me', label: '개인', profile: mine.personal, canManage: true },
    // 작업팀 프로필이 있는 팀만. 프로필이 없는 Orbit 팀은 작업팀이 아니라서 안 보여요 (새 작업팀은 따로 만들어요)
    ...mine.teams.filter((t) => t.profile).map((t) => ({ key: String(t.teamId), label: t.teamName, profile: t.profile, canManage: t.canManage, teamId: t.teamId })),
  ]
  const slot = slots.find((s) => s.key === who) ?? slots[0]

  return (
    <section className="mk-appeal">
      <div className="mk-who" role="tablist" aria-label="어느 프로필">
        {slots.map((s) => (
          <button key={s.key} type="button" role="tab" aria-selected={slot.key === s.key}
            className={`mk-who-btn${slot.key === s.key ? ' on' : ''}`} onClick={() => setWho(s.key)}>
            <b>{s.label}</b>
            <small>{s.key === 'me' ? '개인 프로필' : '팀 프로필'} · {s.profile ? shortState(s.profile) : '아직 없음'}</small>
          </button>
        ))}
        <Link className="mk-who-btn" to="/market/start?as=crew&add=1">
          <b>+ 새 팀</b>
          <small>마켓에서 새로 만들어요</small>
        </Link>
      </div>

      {!slot.canManage ? (
        <div className="card">
          <p className="muted">팀 프로필은 팀장·관리자만 고칠 수 있어요.</p>
          {slot.profile && <Link className="btn btn-surface" to={`/market/teams/${slot.profile.id}`}>팀 프로필 보기</Link>}
        </div>
      ) : (
        <SlotEditor key={slot.key} slot={slot} onSaved={load} />
      )}
    </section>
  )
}

function SlotEditor({ slot, onSaved }) {
  const p = slot.profile
  const [form, setForm] = useState({
    headline: p?.headline ?? '',
    bio: p?.bio ?? '',
    categories: p?.categories ?? [],
    skills: p?.skills ?? [],
    available: p ? p.isPublic && p.available : true,
    isPublic: p?.isPublic ?? true, // 새 프로필은 공개가 기본 (안 켜면 마켓 목록에 안 보여요)
    avatarUrl: p?.avatarUrl ?? '',
  })
  const [msg, setMsg] = useState('')
  const [err, setErr] = useState('')
  const [saving, setSaving] = useState(false)
  const [previewOpen, setPreviewOpen] = useState(false)

  const toggleCat = (c) => setForm((f) => ({
    ...f, categories: f.categories.includes(c) ? f.categories.filter((x) => x !== c) : [...f.categories, c],
  }))

  const formId = `mk-profile-form-${slot.key}`
  const save = (e) => {
    e.preventDefault()
    setSaving(true)
    const url = slot.key === 'me' ? '/api/market/profiles/me' : `/api/market/teams/${slot.teamId}/profile`
    api(url, { method: 'PUT', body: JSON.stringify(form) })
      .then(() => { setMsg('프로필을 저장했어요.'); setErr(''); onSaved() })
      .catch((e2) => setErr(e2.message))
      .finally(() => setSaving(false))
  }

  return (
    <>
      <form id={formId} className="card mk-form" onSubmit={save}>
        <h2>{slot.key === 'me' ? '개인 프로필' : `${slot.label} 팀 프로필`}</h2>
        <div className="field">
          <span>프로필 사진</span>
          <ImageUpload value={form.avatarUrl} onChange={(url) => setForm((f) => ({ ...f, avatarUrl: url }))} shape="circle" label="프로필 사진 올리기" />
        </div>
        <label className="field">
          <span>한 줄 소개</span>
          <input value={form.headline} maxLength={200} placeholder="한 줄 소개"
            onChange={(e) => setForm({ ...form, headline: e.target.value })} />
        </label>
        <label className="field">
          <span>소개</span>
          <textarea value={form.bio} maxLength={3000} rows={4} onChange={(e) => setForm({ ...form, bio: e.target.value })} />
        </label>
        <div className="field">
          <span>분야</span>
          <div className="mk-chips">
            {CATEGORIES.map((c) => (
              <button key={c.value} type="button" className={`mk-cat${form.categories.includes(c.value) ? ' on' : ''}`}
                aria-pressed={form.categories.includes(c.value)} onClick={() => toggleCat(c.value)}>{c.label}</button>
            ))}
          </div>
        </div>
        <SkillPicker categories={form.categories} value={form.skills} onChange={(skills) => setForm((f) => ({ ...f, skills }))} />
        <fieldset className="mk-state">
          <legend>프로필 상태</legend>
          {STATES.map((st) => (
            <label key={st.value} className={stateOf(form) === st.value ? 'is-on' : undefined}>
              <input type="radio" name={`mk-state-${slot.key}`} checked={stateOf(form) === st.value}
                onChange={() => setForm((f) => ({ ...f, isPublic: st.isPublic, available: st.available }))} />
              <span><b>{st.label}</b><small>{st.hint}</small></span>
            </label>
          ))}
        </fieldset>
      </form>
      <div className="card mk-pf-link">
        <div className="grow">
          <b>포트폴리오와 서비스는 따로 꾸며요</b>
          <p className="muted small">{p ? '보여 줄 작업을 담고 대표작 순서를 정해 보세요.' : '프로필을 먼저 만들면 포트폴리오를 꾸밀 수 있어요.'}</p>
        </div>
        {p && <Link className="btn btn-surface" to="/market/portfolio">포트폴리오로</Link>}
      </div>
      <div className="card mk-save-bar">
        {err && <p className="error-banner">{err}</p>}
        {msg && <p className="ok-banner">{msg}</p>}
        <div className="row">
          {/* 폼 밖에 있어도 form 속성으로 위 프로필 폼을 저장해요 */}
          <button type="submit" form={formId} className="btn btn-primary" disabled={saving}>{saving ? '저장 중…' : p ? '저장하기' : '프로필 만들기'}</button>
          {/* 화면을 옮기지 않고 창으로 프로필을 보여 줘요 (크루 공개 프로필에 그대로 머물게) */}
          {p && <button type="button" className="btn btn-surface" onClick={() => setPreviewOpen(true)}>미리 보기</button>}
        </div>
      </div>
      {previewOpen && p && (
        <Modal title="미리 보기" wide onClose={() => setPreviewOpen(false)}>
          <p className="muted small">마켓 사람들에게 이렇게 보여요. 저장한 내용으로 보여 주니 고친 게 있으면 먼저 저장해 주세요.</p>
          <TeamProfileView id={p.id} preview />
        </Modal>
      )}
    </>
  )
}
