import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { api, post } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import MarketShell from '../common/layout.jsx'
import { FavoriteButton } from '../common/favorites.jsx'
import { DetailPhoto, PayNote } from '../common/DetailParts.jsx'
import { ImageViewer } from '../../../components/ImageViewer.jsx'
import { Avatar } from './ShopCards.jsx'
import { mergePortfolio, PortfolioShowcase } from './Portfolio.jsx'
import { categoryLabel, ownerLabel, ratingText, STATUS, tierLabel, won } from './marketText.js'
import { askMarketLogin } from '../terms/MarketLoginAsk.jsx'
import { ReportButton, reportItem } from '../report/ReportDialog.jsx'
import './shop.css'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { usePageMenu } from '../../../components/AppContextMenu.jsx'

/**
 * 서비스 상세·구매 (/market/services/:id) — A 담당
 * 탭: 서비스(소개·구성·옵션) / 포트폴리오(작업자의 작업을 눌러서 자세히) / 후기. 탭은 주소의 ?tab= 에 남아요
 * 구성·옵션 고르기(금액 자동 계산) → 구매하기 → C 의 결제하기 화면(/market/pay/:orderId)
 */
export default function ServiceDetailPage() {
  const { id } = useParams()
  const user = useLoginUser()
  const navigate = useNavigate()
  const [s, setS] = useState(null)
  const [error, setError] = useState('')
  const [pkgId, setPkgId] = useState(null)
  const [optionIds, setOptionIds] = useState([])
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')
  const [asking, setAsking] = useState(false) // 대화방을 여는 중
  const [askError, setAskError] = useState('')
  const [viewing, setViewing] = useState(null) // 크게 보는 사진 주소
  const [maker, setMaker] = useState(null) // 작업자의 { portfolios, reviews, works, cases }: 포트폴리오·후기 탭
  const [params, setParams] = useSearchParams()
  const tab = ['portfolio', 'reviews'].includes(params.get('tab')) ? params.get('tab') : 'service'
  const buying = useRef(false) // 확인창이 떠 있거나 주문을 만드는 중이면 또 누르지 못하게 (주문이 두 개 생기지 않게)

  useEffect(() => {
    let alive = true
    // 다른 서비스로 넘어가면 고른 패키지·옵션을 처음부터
    setS(null)
    setPkgId(null)
    setOptionIds([])
    setError('')
    setActionError('')
    setAskError('')
    setAsking(false)
    setViewing(null)
    api(`/api/market/services/${id}`)
      .then((d) => { if (alive) { setS(d); setPkgId(d.packages[0]?.id ?? null) } })
      // 조회 기록 (같은 사람은 하루 한 번, 내 서비스는 서버가 빼요). 실패해도 화면은 그대로예요
      .then(() => alive && post(`/api/market/services/${id}/view`)
        .then((n) => alive && setS((cur) => cur && { ...cur, viewCount: n })).catch(() => {}))
      .catch((e) => alive && setError(e.message))
    return () => { alive = false }
  }, [id])

  // 포트폴리오와 후기는 작업자 프로필에 있는 것을 그대로 보여 줘요. 프로필을 못 보면(비공개) 서비스에 딸린 포트폴리오만
  const sellerId = s?.seller.id
  useEffect(() => {
    if (!sellerId) return undefined
    let alive = true
    setMaker(null)
    const get = (path, empty) => api(`/api/market/profiles/${sellerId}${path}`).catch(() => empty)
    Promise.all([get('', null), get('/works', []), get('/cases', null)])
      .then(([p, works, c]) => alive && setMaker({ portfolios: p?.portfolios, reviews: p?.reviews ?? [], works, cases: c?.cases ?? [] }))
    return () => { alive = false }
  }, [sellerId])

  const pkg = s?.packages.find((k) => k.id === pkgId)
  const chosen = s?.options.filter((o) => optionIds.includes(o.id)) ?? []
  const total = useMemo(() => {
    if (!pkg) return null
    return {
      amount: pkg.price + chosen.reduce((a, o) => a + o.price, 0),
      days: Math.max(1, pkg.days + chosen.reduce((a, o) => a + o.extraDays, 0)),
    }
  }, [pkg, chosen])

  usePageMenu(() => {
    if (!s) return null
    return {
      title: s.title,
      items: s.mine ? [
        { key: 'sv-edit', label: '서비스 고치기', icon: 'edit', onSelect: () => navigate(`/market/sell?edit=${s.id}`) },
        s.status !== 'PUBLISHED' && { key: 'sv-on', label: '판매 시작', icon: 'play', onSelect: () => changeStatus('PUBLISHED') },
        s.status === 'PUBLISHED' && { key: 'sv-off', label: '잠시 멈추기', icon: 'pause', onSelect: () => changeStatus('PAUSED') },
      ] : [
        { key: 'sv-buy', label: '구매하기', icon: 'check', disabled: !pkg || busy || s.status !== 'PUBLISHED' || !s.seller.available, onSelect: buy },
        { key: 'sv-ask', label: '문의하기', icon: 'chat', disabled: asking, onSelect: ask },
        reportItem({ type: 'SERVICE', id: s.id, label: s.title }),
      ],
    }
  })

  if (!s) return <MarketShell><div className="mk-page">{error ? <p className="error-banner">{error}</p> : <p className="muted mk-wait">불러오는 중…</p>}</div></MarketShell>

  const toggle = (oid) => setOptionIds((ids) => (ids.includes(oid) ? ids.filter((x) => x !== oid) : [...ids, oid]))

  const buy = async () => {
    if (!user) return askMarketLogin(`/market/services/${id}`)
    if (buying.current) return
    buying.current = true
    if (!(await askConfirm({ title: '구매 확인', confirmText: '구매하기', description: `${tierLabel(pkg)} 서비스 구성${chosen.length ? ` + 옵션 ${chosen.length}개` : ''}, ${won(total.amount)} 으로 구매할까요?\n결제하면 Orbit 이 돈을 보관하고, 전문가가 수락하면 작업이 시작돼요 (거절되면 전액 환불). 단계를 확정할 때마다 전문가에게 지급돼요.` }))) {
      buying.current = false
      return
    }
    setBusy(true)
    api(`/api/market/services/${id}/purchase`, { method: 'POST', body: JSON.stringify({ packageId: pkg.id, optionIds }) })
      .then((r) => navigate(`/market/pay/${encodeURIComponent(r.orderId)}`))
      .catch((e) => setActionError(e.message))
      .finally(() => {
        buying.current = false
        setBusy(false)
      })
  }

  // 이 서비스로 작업자와 1:1 대화방을 열어요 (전에 연 방이 있으면 그 방으로)
  const ask = async () => {
    if (!user) return askMarketLogin(`/market/services/${id}`)
    setAsking(true)
    setAskError('')
    try {
      const t = await post('/api/market/threads', { serviceId: s.id })
      navigate(`/messages?thread=${t.id}`)
    } catch (e) {
      setAskError(e.message)
      setAsking(false)
    }
  }

  const changeStatus = (status) => {
    api(`/api/market/services/${id}/status`, { method: 'PATCH', body: JSON.stringify({ status }) })
      .then((d) => { setS(d); setActionError('') })
      .catch((e) => setActionError(e.message))
  }

  const st = STATUS[s.status]
  const tiers = s.packages
  const works = maker && mergePortfolio(maker.portfolios ?? s.portfolios, maker.works, maker.cases).filter((x) => s.mine || x.isPublic)
  const tabs = [
    ['service', '서비스'],
    ['portfolio', '포트폴리오', works?.length],
    ['reviews', '리뷰', maker && maker.reviews.length],
  ]
  const openTab = (key) => setParams(key === 'service' ? {} : { tab: key }, { replace: true, preventScrollReset: true })

  return (
    <MarketShell><div className="mk-page">
      {viewing && <ImageViewer url={viewing} name={s.title} onClose={() => setViewing(null)} />}

      {s.mine && (
        <div className="mk-owner-bar">
          <span>내 서비스 · <span className={`pill ${st.tone}`}>{st.label}</span>{s.status === 'PUBLISHED' && !s.seller.available && ' · 프로필이 쉬는 중이라 찾기에 안 보여요'}</span>
          <div className="row wrap">
            <Link className="btn btn-surface" to={`/market/sell?edit=${s.id}`}>고치기</Link>
            {s.status !== 'PUBLISHED' && <button type="button" className="btn btn-primary" onClick={() => changeStatus('PUBLISHED')}>판매 시작</button>}
            {s.status === 'PUBLISHED' && <button type="button" className="btn btn-surface" onClick={() => changeStatus('PAUSED')}>잠시 멈추기</button>}
          </div>
        </div>
      )}

      <article className="dt"><div className="dt-grid">
        <div className="dt-main">
          <header className="dt-head">
            <p className="dt-path">
              <Link to="/market">서비스 찾기</Link>
              {s.category && <><span aria-hidden="true">/</span><Link to={`/market?category=${s.category}`}>{categoryLabel(s.category)}</Link></>}
            </p>
            <h1 className="dt-title">{s.title}</h1>
            <div className="dt-author">
              <Avatar url={s.seller.avatarUrl} name={s.seller.name} size="lg" />
              <Link to={`/market/teams/${s.seller.id}`}>
                <b>{s.seller.name}</b><span className="mk-owner">{ownerLabel(s.seller.ownerType)}</span>
                <small>{[ratingText(s.seller.avgRating, s.seller.reviewCount), s.seller.verifiedProjects > 0 && `Orbit 작업 ${s.seller.verifiedProjects}건`, s.orders > 0 && `${s.orders}명 구매`].filter(Boolean).join(', ')}</small>
              </Link>
              {!s.mine && <button type="button" className="btn btn-secondary btn-sm" disabled={asking} onClick={ask}>{asking ? '여는 중…' : '문의하기'}</button>}
              {!s.mine && s.status === 'PUBLISHED' && <FavoriteButton kind="services" id={s.id} name={s.title} labeled />}
              {!s.mine && <ReportButton type="SERVICE" id={s.id} label={s.title} />}
            </div>
            {askError && <p className="error-banner">{askError}</p>}
          </header>

          <div className="dt-tabs" role="tablist" aria-label="서비스 상세">
            {tabs.map(([key, label, count]) => (
              <button key={key} type="button" role="tab" aria-selected={tab === key} onClick={() => openTab(key)}>
                {label}{count > 0 && <span className="num">{count}</span>}
              </button>
            ))}
          </div>

          {tab === 'portfolio' && (
            <div className="dt-post dt-works" role="tabpanel">
              <PortfolioShowcase items={works} mine={s.mine} />
            </div>
          )}

          {tab === 'reviews' && (
            <div className="dt-post" role="tabpanel">
              {!maker ? <p className="muted mk-wait">불러오는 중…</p> : maker.reviews.length === 0 ? <p className="muted">아직 리뷰가 없어요.</p> : (
                <ul className="mk-reviews">
                  {maker.reviews.map((r) => (
                    <li key={r.id}>
                      <div className="rp-line"><p><b className="mk-stars" aria-label={`5점 만점에 ${r.rating}점`}>{'★'.repeat(r.rating)}{'☆'.repeat(5 - r.rating)}</b> <span className="muted small">{r.clientName ?? '의뢰인'}, {r.createdAt?.slice(0, 10)}</span></p><ReportButton type="REVIEW" id={r.id} label={r.content || `별점 ${r.rating}점`} icon /></div>
                      {r.content && <p>{r.content}</p>}
                      {r.reply && <p className="mk-reply"><b>전문가 답글</b> {r.reply}</p>}
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}

          {tab === 'service' && <div className="dt-post" role="tabpanel">
            {(s.description || s.thumbnailUrl) && (
              <div className="dt-intro">
                <DetailPhoto src={s.thumbnailUrl} name={s.title} onOpen={setViewing} />
                {s.description && <p className="dt-text">{s.description}</p>}
              </div>
            )}

            <section>
              <h2>구성</h2>
              <div className="dt-plans" role="radiogroup" aria-label="구성">
                {tiers.map((k) => (
                  <label key={k.id} className={`dt-plan${pkgId === k.id ? ' is-on' : ''}`}>
                    <input type="radio" name="pkg" checked={pkgId === k.id} onChange={() => setPkgId(k.id)} />
                    <b>{tierLabel(k)}</b>
                    <strong>{won(k.price)}</strong>
                    {k.includes.length > 0 && <span>{k.includes.join(', ')}</span>}
                    {k.description && <span>{k.description}</span>}
                    <span className="is-sub">{k.days}일, 무료 수정 {k.revisions}회{k.milestones?.length > 1 && `, 나눠 받기 ${k.milestones.map((m) => `${m.title} ${m.ratioPct}%`).join(', ')}`}</span>
                  </label>
                ))}
              </div>
            </section>

            {s.options.length > 0 && (
              <section className="dt-want">
                <h2>추가 옵션</h2>
                <div className="dt-options">
                  {s.options.map((o) => (
                    <label key={o.id} className="dt-opt">
                      <input type="checkbox" checked={optionIds.includes(o.id)} onChange={() => toggle(o.id)} />
                      <span>{o.title}{o.extraDays !== 0 && <small>{Math.abs(o.extraDays)}일 {o.extraDays > 0 ? '늘어남' : '줄어듦'}</small>}</span>
                      <span className="num">+{won(o.price)}</span>
                    </label>
                  ))}
                </div>
              </section>
            )}
          </div>}

          <PayNote />
        </div>

        {/* 고르는 대로 내역이 쌓이는 영수증. 좁은 화면에서는 합계와 버튼만 아래에 붙어 따라와요 */}
        {total && (
          <aside className="dt-ticket is-receipt" aria-label="주문 내역">
            <dl>
              <div><dt>{tierLabel(pkg)}</dt><dd>{won(pkg.price)}</dd></div>
              {chosen.map((o) => <div key={o.id}><dt>{o.title}</dt><dd>+{won(o.price)}</dd></div>)}
              <div><dt>예상 기간</dt><dd>{total.days}일</dd></div>
            </dl>
            <div className="dt-receipt-end">
              <p className="dt-ticket-money" aria-live="polite">{won(total.amount)}</p>
              {!s.mine && (
                <div className="dt-ticket-acts">
                  {s.seller.available
                    ? <button type="button" className="btn btn-primary" disabled={busy || s.status !== 'PUBLISHED'} onClick={buy}>{busy ? '외주 만드는 중…' : '구매하기'}</button>
                    : <p className="mk-resting">지금은 쉬고 있어요</p>}
                </div>
              )}
            </div>
            {actionError && (
              <p className="error-banner" role="alert">
                {actionError}
                {actionError.includes('진행 중인 외주') && <> <Link to="/contracts?tab=CLIENT&filter=ACTIVE">맡긴 일 보기</Link></>}
              </p>
            )}
            {!s.mine && <p className="dt-ticket-note">{s.seller.available ? '작업물을 확정할 때까지 Orbit이 돈을 보관해요.' : '새 주문은 잠시 안 받아요. 궁금한 건 문의하기로 물어볼 수 있어요.'}</p>}
          </aside>
        )}
      </div></article>
    </div></MarketShell>
  )
}
