import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api, post } from '../../../api.js'
import MarketShell from '../common/layout.jsx'
import { FavoriteButton } from '../common/favorites.jsx'
import { mergePortfolio, PortfolioShowcase } from './Portfolio.jsx'
import { ServiceTile } from './Store.jsx'
import './store.css'
import { Avatar, ServiceCard, VerifiedBadge } from './ShopCards.jsx'
import { categoryLabel, ownerLabel } from './marketText.js'
import { ReportButton } from '../report/ReportDialog.jsx'
import './shop.css'

/**
 * 팀(작업자) 프로필 (/market/teams/:id, id = 마켓 프로필 번호) — A 담당
 * 소개(팀원) → 포트폴리오 → 서비스 → 리뷰 → 작업 기록. 맡길 때 고르는 서비스가 기록 아래로 밀리지 않게 해요
 * 같은 내용을 팀 공개 프로필 화면의 "미리 보기" 창에서도 써요 (TeamProfileView preview).
 */
export default function TeamProfilePage() {
  const { id } = useParams()
  return <MarketShell><TeamProfileView key={id} id={id} /></MarketShell>
}

/** 프로필 본문. preview 면 창 안에서 보여 주려고 뒤로 가기·프로필 고치기를 빼요 */
export function TeamProfileView({ id, preview = false }) {
  const [page, setPage] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [cases, setCases] = useState(null) // 의뢰인이 허락한 끝난 일 + 올린 상황 수
  const [works, setWorks] = useState(null) // 직접 등록 작업물 (포트폴리오 갤러리에 Orbit 프로젝트와 섞어요)
  const navigate = useNavigate()

  useEffect(() => {
    let alive = true
    api(`/api/market/profiles/${id}`)
      .then((d) => alive && (setPage(d), setError('')))
      .catch((e) => alive && setError(e.message))
    api(`/api/market/profiles/${id}/cases`).then((d) => alive && setCases(d)).catch(() => {})
    api(`/api/market/profiles/${id}/works`).then((d) => alive && setWorks(d)).catch(() => alive && setWorks([]))
    return () => {
      alive = false
    }
  }, [id])

  const pageClass = `mk-page mk-team${preview ? ' is-preview' : ''}`
  if (!page) return <div className={pageClass}>{error ? <p className="error-banner">{error}</p> : <p className="muted mk-wait">불러오는 중…</p>}</div>

  const { profile: p, stats: s, portfolios, services, reviews } = page
  // 이 팀(작업자)에게 바로 문의: 서비스·의뢰 없이 프로필과 1:1 대화방을 열어요 (있으면 그 방으로)
  const inquire = async () => {
    setBusy(true)
    try {
      const t = await post('/api/market/threads', { profileId: p.id })
      navigate(`/messages?thread=${t.id}`)
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }
  // 이 팀에게 의뢰 맡기기: 의뢰 쓰기로 가서 '이 전문가에게만' 으로 시작해요
  const requestTo = () => navigate('/market/requests/new', {
    state: { inviteProfile: { id: p.id, name: p.name, avatarUrl: p.avatarUrl, ownerType: p.ownerType } },
  })
  const onTime = s.approvedMilestones ? Math.round((s.onTimeMilestones / s.approvedMilestones) * 100) : null
  // 맡길지 정할 때 보는 것만 넷. 평점은 이름 아래와 리뷰에 있어요
  const facts = [
    { label: 'Orbit 작업', value: `${s.verifiedProjects}건`, note: '끝낸 외주와 공개한 프로젝트' },
    { label: '약속한 날짜 지킴', value: onTime == null ? '—' : `${onTime}%`, note: s.approvedMilestones ? `${s.approvedMilestones}단계 중 ${s.onTimeMilestones}단계` : '아직 기록이 없어요' },
    { label: '다시 맡긴 분', value: `${s.repeatClients}명`, note: '두 번 넘게 맡긴 의뢰인' },
    { label: '첫 답장까지', value: replyText(s.firstReplyMinutes), note: '보통 걸리는 시간' },
  ]

  return (
    <div className={pageClass}>
      {!preview && <Link to="/market/experts" className="mk-back">← 전문가 찾기</Link>}

      <header className="card mk-hero">
        <Avatar url={p.avatarUrl} name={p.name} size="xl" />
        <div className="grow">
          <p className="mk-hero-name">{p.name}<span className="mk-owner">{ownerLabel(p.ownerType)}</span>
            {p.available ? <span className="pill good">의뢰 가능</span> : <span className="pill warn">쉬는 중</span>}
            {page.mine && !p.isPublic && <span className="pill">비공개 프로필</span>}
            {cases?.sharedDevlogs >= 3 && <span className="pill accent" title={`의뢰인에게 진행 상황을 ${cases.sharedDevlogs}번 알려 줬어요`}>진행 상황을 자주 알려 줘요</span>}
          </p>
          <p className="mk-hero-headline">{p.headline || '아직 소개를 쓰는 중이에요'}</p>
          {(s.reviewCount > 0 || s.verifiedProjects > 0) && (
            <p className="mk-hero-facts">
              {s.reviewCount > 0 && <span><span className="st-star" aria-hidden="true">★</span> <b className="num">{s.avgRating.toFixed(1)}</b> 리뷰 {s.reviewCount}개</span>}
              <VerifiedBadge count={s.verifiedProjects} />
            </p>
          )}
          {p.categories.length > 0 && <p className="mk-chips">{p.categories.map((c) => <span key={c} className="mk-chip">{categoryLabel(c)}</span>)}</p>}
        </div>
        {page.mine && !preview && (
          <div className="mk-hero-actions">
            <Link className="btn btn-surface" to="/market/portfolio">포트폴리오 꾸미기</Link>
            <Link className="btn btn-surface" to="/market/profile">프로필 고치기</Link>
          </div>
        )}
        {!page.mine && !preview && (
          <div className="mk-hero-actions">
            {p.available
              ? <button type="button" className="btn btn-primary" onClick={requestTo} title="이 전문가만 볼 수 있게 의뢰를 써서 보내요">의뢰 맡기기</button>
              : <p className="mk-resting">지금은 쉬고 있어요</p>}
            <button type="button" className="btn btn-surface" disabled={busy} onClick={inquire}>문의하기</button>
            {p.isPublic && <FavoriteButton kind="profiles" id={p.id} name={p.name} labeled />}
            <ReportButton type="PROFILE" id={p.id} label={p.name} />
          </div>
        )}
      </header>
      {error && <p className="error-banner">{error}</p>}

      {(p.bio || p.skills.length > 0 || page.members?.length > 0) && (
        <section className="card mk-about">
          <h2>소개</h2>
          {p.bio && <p className="mk-prose">{p.bio}</p>}
          {p.skills.length > 0 && <p className="mk-chips">{p.skills.map((x) => <span key={x} className="mk-chip soft">{x}</span>)}</p>}
          {page.members?.length > 0 && (
            <ul className="mk-crew" aria-label={`팀원 ${page.members.length}명`}>
              {page.members.map((m) => (
                <li key={m.userId}>
                  <Avatar url={m.avatarUrl} name={m.name} size="lg" />
                  <span><b>{m.name}</b><small>{CREW_ROLE[m.role] ?? '팀원'}</small></span>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}

      {/* 포트폴리오: 의뢰인이 가장 먼저 봐야 해서 소개 바로 아래에 둬요 */}
      <PortfolioShowcase items={works ? mergePortfolio(portfolios, works, cases?.cases) : null} mine={page.mine} />

      <section className="card">
        <h2>서비스 <span className="muted small">{services.length}</span></h2>
        {services.length === 0 ? <p className="empty">아직 올린 서비스가 없어요.</p>
          : page.mine
            ? <div className="mk-grid">{services.map((c) => <ServiceCard key={c.id} card={c} showStatus />)}</div>
            : <div className="mk-tiles">{services.map((c) => <ServiceTile key={c.id} card={c} />)}</div>}
      </section>

      <section className="card">
        <h2>리뷰 <span className="muted small">{reviews.length}</span></h2>
        {reviews.length === 0 ? <p className="empty">아직 리뷰가 없어요.</p> : (
          <ul className="mk-reviews">
            {reviews.map((r) => (
              <li key={r.id}>
                <div className="rp-line"><p><b className="mk-stars">{'★'.repeat(r.rating)}{'☆'.repeat(5 - r.rating)}</b> <span className="muted small">{r.clientName ?? '의뢰인'} · {r.createdAt?.slice(0, 10)}</span></p>{!preview && <ReportButton type="REVIEW" id={r.id} label={r.content || `별점 ${r.rating}점`} icon />}</div>
                {r.content && <p>{r.content}</p>}
                {r.reply && <p className="mk-reply"><b>전문가 답글</b> {r.reply}</p>}
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="card">
        <h2>작업 기록</h2>
        <div className="mk-stats">
        {facts.map((f) => (
          <div key={f.label} className="mk-stat">
            <p className="mk-stat-label">{f.label}</p>
            <p className="mk-stat-value num">{f.value}</p>
            {f.note && <p className="mk-stat-note">{f.note}</p>}
          </div>
        ))}
        </div>
        <p className="hint muted mk-stats-hint">이 숫자들은 Orbit에서 실제로 진행한 일로만 계산돼서, 전문가가 직접 고칠 수 없어요.</p>
      </section>
    </div>
  )
}

const CREW_ROLE = { LEADER: '팀장', MANAGER: '매니저', MEMBER: '팀원' }

function replyText(min) {
  if (min == null) return '—'
  if (min < 60) return `${Math.round(min)}분`
  if (min < 60 * 24) return `${Math.round(min / 60)}시간`
  return `${Math.round(min / 60 / 24)}일`
}
