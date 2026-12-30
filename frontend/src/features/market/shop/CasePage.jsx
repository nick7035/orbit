import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { get } from '../../../api.js'
import { formatDay } from '../../../format.js'
import { ImageViewer } from '../../../components/ImageViewer.jsx'
import MarketShell from '../common/layout.jsx'
import { Avatar } from './ShopCards.jsx'
import { categoryLabel, ownerLabel } from './marketText.js'
import { ReportButton } from '../report/ReportDialog.jsx'
import './shop.css'

/**
 * 포트폴리오의 "실제로 맡은 일" 한 편 (/market/cases/:contractId).
 * 의뢰인이 허락한 끝난 외주만, 마지막 사진·기간·단계·리뷰만 보여요.
 * 의뢰인 이름·금액·주고받은 상황 글은 서버가 처음부터 내려 주지 않아요.
 */
export default function CasePage() {
  const { contractId } = useParams()
  const [c, setC] = useState(null)
  const [error, setError] = useState('')
  const [viewing, setViewing] = useState(null) // 크게 보는 사진
  useEffect(() => {
    let alive = true
    get(`/api/market/cases/${contractId}`).then((d) => alive && setC(d)).catch((e) => alive && setError(e.message))
    return () => {
      alive = false
    }
  }, [contractId])

  if (!c) {
    return (
      <MarketShell>
        <div className="mk-page">
          {error ? <p className="error-banner">{error}</p> : <p className="muted mk-wait">불러오는 중…</p>}
          <Link to="/market" className="mk-back">← 서비스 찾기</Link>
        </div>
      </MarketShell>
    )
  }

  return (
    <MarketShell>
      <div className="mk-page mk-case">
        <Link to={`/market/teams/${c.profileId}`} className="mk-back">← {c.profileName} 프로필</Link>

        <header className="card mk-hero">
          <Avatar url={c.avatarUrl} name={c.profileName} size="xl" />
          <div className="grow">
            <p className="muted small">
              <span className="pill mk-badge-orbit">✓ 실제로 맡은 일</span> Orbit에서 의뢰받아 끝낸 일이에요
            </p>
            <p className="mk-hero-name">{c.title}</p>
            <p className="mk-hero-headline">
              {c.profileName}<span className="mk-owner">{ownerLabel(c.ownerType)}</span>
              {c.category && <> · {categoryLabel(c.category)}</>}
            </p>
          </div>
        </header>

        <section className="mk-stats" aria-label="외주 요약">
          <div className="mk-stat"><p className="mk-stat-label">기간</p><p className="mk-stat-value num">{days(c.startedOn, c.completedOn)}</p>
            <p className="mk-stat-note">{formatDay(c.startedOn)} ~ {formatDay(c.completedOn)}</p></div>
          <div className="mk-stat"><p className="mk-stat-label">단계</p><p className="mk-stat-value num">{c.stepsApproved}/{c.stepsTotal}</p><p className="mk-stat-note">확정됨</p></div>
          <div className="mk-stat"><p className="mk-stat-label">평점</p><p className="mk-stat-value num">{c.review ? `★ ${c.review.rating}` : '—'}</p><p className="mk-stat-note">{c.review ? '의뢰인 리뷰' : '리뷰 없음'}</p></div>
        </section>

        {viewing && <ImageViewer url={viewing} name={c.title} onClose={() => setViewing(null)} />}
        {c.photos.length > 0 && (
          <section className="card">
            <h2>결과 화면</h2>
            <div className="mk-case-photos">
              {c.photos.map((p, i) => <button key={p} type="button" aria-label={`결과 화면 ${i + 1} 크게 보기`} onClick={() => setViewing(p)}><img src={p} alt="" loading="lazy" /></button>)}
            </div>
          </section>
        )}

        {c.review && (
          <section className="card">
            <h2>의뢰인 리뷰</h2>
            <p><b className="mk-stars">{'★'.repeat(c.review.rating)}{'☆'.repeat(5 - c.review.rating)}</b></p>
            {c.review.content && <p className="mk-prose">{c.review.content}</p>}
            {c.review.reply && <p className="mk-reply"><b>전문가 답글</b> {c.review.reply}</p>}
          </section>
        )}

        <p className="hint muted">의뢰인이 허락해서 보여 드려요. 의뢰인 이름과 금액, 나눈 이야기는 보이지 않아요. <ReportButton type="PROFILE" id={c.profileId} label={`${c.profileName} · 외주 사례 '${c.title}'`} /></p>
      </div>
    </MarketShell>
  )
}

function days(a, b) {
  if (!a || !b) return '—'
  const n = Math.round((new Date(b) - new Date(a)) / 86400e3) + 1
  return n >= 14 ? `${Math.round(n / 7)}주` : `${n}일`
}
