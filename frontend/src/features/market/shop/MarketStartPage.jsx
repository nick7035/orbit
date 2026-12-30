import { useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { post, put } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import Icon from '../../../components/Icon.jsx'
import ImageUpload from '../common/ImageUpload.jsx'
import useMarketAdmin from '../admin/useMarketAdmin.js'
import useMarketRole, { refreshMarketRole } from '../common/marketRole.js'
import useMarketPurpose, { lastPurpose, setMarketPurpose } from '../common/marketPurpose.js'
import { CATEGORIES } from './marketText.js'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import SkillPicker from './SkillPicker.jsx'
import './shop.css'
import { WorkDesk } from './MarketArt.jsx'

/**
 * 마켓 시작하기 (/market/start). 하나를 골라요. 고른 값은 계정에 저장하지 않고 첫 화면만 정해요.
 *   의뢰인(일을 맡길래요) → 묻는 것 없이 바로 마켓 첫 화면으로
 *   전문가(일을 받을래요, ?as=worker) → 한 페이지에서 개인·팀 중 고르고 프로필을 만들어요 → 일이 들어왔어요(또는 보던 의뢰)이 열려요
 *     팀은 늘 새로 만들어요. 쓰던 Orbit 팀(프로젝트)을 가져오지 않아요 (팀원 초대·할 일에 쓸 새 팀 공간은 같이 생겨요)
 *   관리자 페이지로 이동할래요 → 관리자 계정에게만 보여요. /market/admin 으로
 * ?as=crew&add=1 이면 이미 프로필이 있어도 새 작업팀 양식이 바로 열려요.
 * 예전 주소 ?as=solo · ?as=crew 도 작업자 페이지로 열리고, 그 방식이 골라져 있어요.
 * 무엇을 골라도 의뢰는 언제든 올릴 수 있고, 개인·작업팀은 나중에 더할 수 있어요.
 */
const CHOICES = [
  { key: 'client', kicker: '의뢰인', title: '일을 맡길래요', icon: 'grid', text: '서비스를 찾아 구매하거나 의뢰를 올려 견적을 받아요' },
  { key: 'worker', kicker: '전문가', title: '일을 받을래요', icon: 'users', text: '개인이나 팀으로 견적을 보내고 서비스를 팔아요' },
]
const ADMIN_CHOICE = { key: 'admin', kicker: '관리자', title: '관리자 페이지로 이동할래요', icon: 'settings', text: '회원·의뢰·문의를 살펴보고 처리할 수 있어요' }
/** 주소·지난번 선택의 값(client / worker / solo / crew) → 위 선택지 */
const choiceOf = (v) => (v === 'solo' || v === 'crew' ? 'worker' : CHOICES.some((c) => c.key === v) ? v : null)

export default function MarketStartPage() {
  const user = useLoginUser()
  const role = useMarketRole()
  const purpose = useMarketPurpose()
  const { admin } = useMarketAdmin()
  const [params, setParams] = useSearchParams()
  const as = params.get('as')
  const navigate = useNavigate()
  // 링크로 들어오다 이 화면을 거친 거면, 고른 뒤 원래 가려던 주소로 이어서 가요
  const { state } = useLocation()
  const from = state?.from ?? ''
  const choice = choiceOf(as) === 'worker' ? 'worker' : null // 다음 단계가 있는 건 작업자뿐이에요
  const last = choiceOf(purpose ?? lastPurpose())
  const pick = (key) => {
    if (key === 'admin') return navigate('/market/admin')
    if (key === 'worker') return setParams({ as: key }, { state })
    setMarketPurpose('client')
    navigate(from.startsWith('/market') ? from : '/market', { replace: true }) // 뒤로 갔을 때 또 묻지 않게
  }
  /** 프로필은 나중에: 일할래요 화면부터 둘러봐요. 견적을 보내거나 서비스를 올릴 때 만들어도 돼요 */
  const later = () => {
    setMarketPurpose('solo')
    navigate('/market/requests', { replace: true })
  }
  const step = choice ? 2 : 1

  return (
    <main className={choice ? 'mk-gate' : 'mk-gate is-intro'}>
      {!choice && <div className="mk-intro-print" aria-hidden="true">
        <strong>Orbit<br />Market<span>.</span></strong>
        <WorkDesk />
      </div>}
      <section className="card mk-gate-main">
        <ol className="mk-gate-steps" aria-label="시작 단계">
          {['역할 선택', '프로필', '시작'].map((label, i) => (
            <li key={label + i} className={i + 1 === step ? 'on' : i + 1 < step ? 'done' : undefined} aria-current={i + 1 === step ? 'step' : undefined}>
              <span className="num">{i + 1}</span>{label}
            </li>
          ))}
        </ol>
        <div className="mk-gate-head">
          <h1>{choice ? '전문가로 활동하기' : '어떻게 시작할까요?'}</h1>
          <p className="muted">어떤 역할을 골라도 의뢰는 언제든 올릴 수 있어요.</p>
        </div>
        {!choice && <div className="mk-start-opts" role="group" aria-label="역할 선택">
          {(admin ? [...CHOICES, ADMIN_CHOICE] : CHOICES).map((c) => (
            <button key={c.key} type="button" className="mk-start-opt" onClick={() => pick(c.key)}>
              <span className="mk-start-ico" aria-hidden="true"><Icon name={c.icon} size={25} /></span>
              <Icon name="arrowRight" className="mk-choice-arrow" size={20} />
              <small>{c.kicker}{last === c.key && ' · 지난번 선택'}</small>
              <b>{c.title}</b>
              <span className="muted small">{c.text}</span>
            </button>
          ))}
        </div>}

        {!choice ? (
          <p className="muted small mk-gate-foot">나중에 개인 프로필이나 팀을 추가할 수 있어요.</p>
        ) : !user ? (
          <div className="mk-gate-body">
            <p className="muted">일을 받으려면 로그인해야 해요. Orbit 계정 하나로 마켓도 같이 써요.</p>
            <button type="button" className="btn btn-primary" onClick={() => askMarketLogin(`/market/start?as=${as}`)}>로그인 / 회원가입</button>
            <div className="mk-gate-actions"><BackButton /></div>
          </div>
        ) : <WorkerStart role={role} onLater={later} initialWay={as === 'crew' ? 'crew' : 'solo'} initialAdding={params.get('add') === '1'}
          to={from.startsWith('/studio') || from.startsWith('/market/requests') ? from : '/market/requests'} />}
      </section>

      {choice && <aside className="mk-gate-side">
        <section className="card">
          <h2>개인으로 활동하면</h2>
          <ul className="mk-gate-list is-check">
            <li><Icon name="check" size={16} /><span><b>내 프로필</b>로 의뢰에 견적을 보내고 서비스를 팔아요</span></li>
            <li><Icon name="check" size={16} /><span>수익을 <b>직접</b> 받아요</span></li>
          </ul>
        </section>
        <section className="card">
          <h2>팀으로 활동하면</h2>
          <ul className="mk-gate-list is-check">
            <li><Icon name="check" size={16} /><span><b>Orbit 팀 공간</b>에서 팀원과 할 일·대화·클라우드를 같이 써요</span></li>
            <li><Icon name="check" size={16} /><span>외주 수익은 <b>팀장</b>이 대표로 받아요</span></li>
            <li><Icon name="check" size={16} /><span>팀 프로필은 <b>팀장·관리자</b>만 고칠 수 있어요</span></li>
          </ul>
        </section>
      </aside>}
    </main>
  )
}

/** 고르기로 돌아가요 (?as= 를 지워요) */
function BackButton() {
  const [, setParams] = useSearchParams()
  const { state } = useLocation()
  return <button type="button" className="btn btn-surface" onClick={() => setParams({}, { replace: true, state })}>이전</button>
}

/** 프로필 칸 (개인·크루 같이 써요): 사진 · 한 줄 소개 · 분야 · 기술 */
function ProfileFields({ form, setForm }) {
  const toggleCat = (c) => setForm((f) => ({
    ...f, categories: f.categories.includes(c) ? f.categories.filter((x) => x !== c) : [...f.categories, c],
  }))
  return (
    <>
      <div className="field">
        <span>프로필 사진 <em className="muted small">나중에 넣어도 돼요</em></span>
        <ImageUpload value={form.avatarUrl} onChange={(url) => setForm((f) => ({ ...f, avatarUrl: url }))} shape="circle" label="프로필 사진 올리기" />
      </div>
      <label className="field">
        <span>한 줄 소개</span>
        <input value={form.headline} maxLength={200} placeholder="예: 웹·앱 MVP 를 4주 안에 만들어 드려요"
          onChange={(e) => setForm({ ...form, headline: e.target.value })} />
      </label>
      <div className="field">
        <span>분야 <em className="muted small">여러 개 골라도 돼요</em></span>
        <div className="mk-chips">
          {CATEGORIES.map((c) => (
            <button key={c.value} type="button" className={`mk-cat${form.categories.includes(c.value) ? ' on' : ''}`}
              aria-pressed={form.categories.includes(c.value)} onClick={() => toggleCat(c.value)}>{c.label}</button>
          ))}
        </div>
      </div>
      <SkillPicker categories={form.categories} value={form.skills} onChange={(skills) => setForm((f) => ({ ...f, skills }))} />
    </>
  )
}

const emptyForm = { headline: '', categories: [], skills: [], avatarUrl: '' }
const body = (form) => ({
  ...form, isPublic: true, available: true,
})

const roleName = (t) => (t.myRole === 'LEADER' ? '팀장' : t.myRole === 'MANAGER' ? '관리자' : '팀원')

/**
 * 작업자로 활동하기: 이미 프로필이 있으면 골라서 들어가고, 없으면(또는 더 만들면) 한 양식에서 개인·팀을 골라 만들어요.
 * 개인 ↔ 팀을 바꿔도 적던 소개·분야·기술은 그대로 남아요.
 */
function WorkerStart({ role, initialWay, initialAdding, to, onLater }) {
  const navigate = useNavigate()
  const [adding, setAdding] = useState(initialAdding) // 프로필이 있는데 더 만드는 중
  const [way, setWay] = useState(initialWay) // 'solo' | 'crew'
  const [name, setName] = useState('')
  const [form, setForm] = useState(emptyForm)
  const [saving, setSaving] = useState(false)
  const [err, setErr] = useState('')
  const [made, setMade] = useState(null) // 새로 만든 작업팀 { teamName, slug }

  if (made) return <CrewMade made={made} to={to} />
  if (!role.ready) return <p className="muted mk-wait">불러오는 중…</p>

  const hasAny = Boolean(role.personal) || role.crews.length > 0
  if (hasAny && !adding) return <WorkerEnter role={role} to={to} onAdd={() => setAdding(true)} />

  const crew = way === 'crew' || Boolean(role.personal) // 개인 프로필은 하나라서, 있으면 팀만 더 만들 수 있어요

  const save = (e) => {
    e.preventDefault()
    setErr('')
    setSaving(true)
    const req = !crew ? put('/api/market/profiles/me', body(form)).then(() => null)
      : post('/api/market/crews', { ...body(form), name })
    req.then((team) => {
      setMarketPurpose(crew ? 'crew' : 'solo')
      refreshMarketRole()
      if (team) setMade({ teamName: team.teamName, slug: team.slug })
      else navigate(to, { replace: true })
    }).catch((e2) => setErr(e2.message)).finally(() => setSaving(false))
  }

  return (
    <form className="mk-gate-body mk-form" onSubmit={save}>
      <h2>어떻게 활동할까요?</h2>
      <div className="mk-who" role="radiogroup" aria-label="활동 방식">
        <button type="button" role="radio" aria-checked={!crew} disabled={Boolean(role.personal)} className={`mk-who-btn${!crew ? ' on' : ''}`} onClick={() => setWay('solo')}>
          <b>개인으로</b><small>{role.personal ? '이미 개인 프로필이 있어요' : '혼자 일하고 수익을 직접 받아요'}</small>
        </button>
        <button type="button" role="radio" aria-checked={crew} className={`mk-who-btn${crew ? ' on' : ''}`} onClick={() => setWay('crew')}>
          <b>팀으로</b><small>함께 일하고 수익은 팀장이 받아요</small>
        </button>
      </div>

      {crew && (
        <label className="field">
          <span>팀 이름 <em className="muted small">마켓에서 쓸 새 팀이에요. 원래 쓰던 Orbit 팀은 그대로예요</em></span>
          <input value={name} maxLength={100} required placeholder="예: 픽셀랩 팀" onChange={(e) => setName(e.target.value)} />
        </label>
      )}

      <ProfileFields form={form} setForm={setForm} />
      <p className="muted small">포트폴리오와 서비스는 만든 뒤 "내 가게" 메뉴에서 더할 수 있어요.{crew && ' 만든 사람은 팀장이 되고, 팀원은 초대 링크로 불러요.'}</p>
      {err && <p className="error-banner">{err}</p>}
      <div className="mk-gate-actions">
        <span className="muted small">출금 계좌는 첫 출금 때만 받아요</span>
        {adding ? <button type="button" className="btn btn-surface" onClick={() => setAdding(false)}>이전</button> : <BackButton />}
        {!hasAny && <button type="button" className="btn btn-surface" onClick={onLater}>나중에 만들고 둘러보기</button>}
        <button type="submit" className="btn btn-primary" disabled={saving}>
          {saving ? '만드는 중…' : !crew ? '개인으로 시작하기' : '팀 만들기'} <Icon name="arrowRight" size={14} />
        </button>
      </div>
    </form>
  )
}

/** 이미 있는 개인·작업팀 프로필 중에서 골라 들어가기 */
function WorkerEnter({ role, to, onAdd }) {
  return (
    <div className="mk-gate-body">
      <h2>어떤 프로필로 들어갈까요?</h2>
      <div className="mk-start-teams">
        {role.personal && (
          <Link className="mk-start-team" to={to} replace onClick={() => setMarketPurpose('solo')}>
            <b>{role.personal.name}</b>
            <span className="muted small">개인 · 들어가기 →</span>
          </Link>
        )}
        {role.crews.map((t) => (
          <Link key={t.teamId} className="mk-start-team" to={to} replace onClick={() => setMarketPurpose('crew')}>
            <b>{t.teamName}</b>
            <span className="muted small">팀 · {roleName(t)} · 들어가기 →</span>
          </Link>
        ))}
      </div>
      <div className="mk-gate-actions">
        <BackButton />
        <button type="button" className="btn btn-surface" onClick={onAdd}>{role.personal ? '팀으로 활동하기' : '프로필 추가하기'}</button>
      </div>
    </div>
  )
}

/** 새 작업팀을 만든 뒤: 팀원 초대 링크 */
function CrewMade({ made, to }) {
  const link = `${window.location.origin}/join/${made.slug}`
  return (
    <section className="mk-gate-body">
      <h2>{made.teamName} 팀을 만들었어요</h2>
      <p className="muted">내가 팀장이에요. 아래 링크를 공유하고 팀원의 가입 신청을 승인하세요.</p>
      <div className="mk-start-link">
        <code>{link}</code>
        <button type="button" className="btn btn-surface btn-sm" onClick={() => navigator.clipboard?.writeText(link)}>
          <Icon name="copy" size={14} /> 주소 복사
        </button>
      </div>
      <div className="row wrap">
        <Link className="btn btn-primary" to={to}>{to.startsWith('/market/requests/') ? '보던 의뢰로 돌아가기' : to === '/market/requests' ? '의뢰 찾으러 가기' : '들어온 의뢰 보기'}</Link>
        <Link className="btn btn-surface" to="/market/profile">팀 프로필 꾸미기</Link>
      </div>
    </section>
  )
}
