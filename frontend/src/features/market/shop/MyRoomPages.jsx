import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../../api.js'
import { askConfirm } from '../../../components/AskDialog.jsx'
import Modal from '../../../components/Modal.jsx'
import { useKept } from '../common/kept.js'
import MarketShell from '../common/layout.jsx'
import { PortfolioStudio } from './Portfolio.jsx'
import { ServiceCard } from './ShopCards.jsx'
import { TeamProfileView } from './TeamProfilePage.jsx'
import './shop.css'

/**
 * 마이룸 (작업자 메뉴): 포트폴리오 · 판매 상품 · 전문가 서비스 등록하기(SellPage) · 번 돈(EarningsPage).
 * 이 파일에는 포트폴리오와 판매 상품 화면이 있어요. 둘 다 로그인해야 열려요 (MarketApp).
 */

/** 마이룸 › 포트폴리오 (/market/portfolio): 어느 프로필로 볼지 고른 뒤 갤러리를 꾸며요 */
export function PortfolioPage() {
  const [mine, setMine] = useKept('my-profiles')
  const [who, setWho] = useState('me') // 'me' | 작업팀 번호
  const [error, setError] = useState('')
  const load = useCallback(() => {
    api('/api/market/profiles/me').then(setMine).catch((e) => setError(e.message))
  }, [setMine])
  useEffect(load, [load])

  const slots = mine ? [
    { key: 'me', label: '개인', kind: '개인', profile: mine.personal, canManage: true },
    ...mine.teams.filter((t) => t.profile).map((t) => ({ key: String(t.teamId), label: t.teamName, kind: '팀', profile: t.profile, canManage: t.canManage })),
  ] : []
  const slot = slots.find((s) => s.key === who) ?? slots[0]

  return (
    <MarketShell title="포트폴리오" description="Orbit에서 진행한 프로젝트와 직접 올린 작업을 한 갤러리로 보여 줘요. 맨 앞 3개가 대표작이에요.">
      {error && <p className="error-banner">{error}</p>}
      {!mine && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {slot && (
        <section className="mk-appeal">
          <div className="mk-who" role="group" aria-label="어느 프로필">
            {slots.map((s) => (
              <button key={s.key} type="button" aria-pressed={slot.key === s.key}
                className={`mk-who-btn${slot.key === s.key ? ' on' : ''}`} onClick={() => setWho(s.key)}>
                <b>{s.label}</b>
                <small>{s.kind} 프로필 · {s.profile ? (s.profile.isPublic && s.profile.available ? '의뢰 받는 중' : '쉬는 중') : '아직 없음'}</small>
              </button>
            ))}
          </div>
          {!slot.canManage ? (
            <div className="card">
              <p className="muted">팀 포트폴리오는 팀장·관리자만 고칠 수 있어요.</p>
              {slot.profile && <Link className="btn btn-surface" to={`/market/teams/${slot.profile.id}`}>팀 프로필 보기</Link>}
            </div>
          ) : slot.profile ? <PortfolioSection key={slot.key} profile={slot.profile} /> : (
            <div className="card">
              <p className="muted">{slot.kind} 프로필을 먼저 만들면 포트폴리오를 꾸밀 수 있어요.</p>
              <Link className="btn btn-primary" to="/market/profile">프로필 만들기</Link>
            </div>
          )}
        </section>
      )}
    </MarketShell>
  )
}

/** 포트폴리오 갤러리 + 공개 화면 미리 보기 창 */
function PortfolioSection({ profile }) {
  const [previewOpen, setPreviewOpen] = useState(false)
  return (
    <>
      <PortfolioStudio profileId={profile.id} onPreview={() => setPreviewOpen(true)} />
      {previewOpen && (
        <Modal title="공개 화면 미리 보기" wide onClose={() => setPreviewOpen(false)}>
          <p className="muted small">의뢰인에게 이렇게 보여요. 비공개로 둔 작업은 의뢰인에게 보이지 않아요.</p>
          <TeamProfileView id={profile.id} preview />
        </Modal>
      )}
    </>
  )
}

/**
 * 마이룸 › 판매 상품 (/market/products): 내가 올린 서비스 (판매 중 · 작성 중 · 잠시 멈춤 상태도 같이 보여요).
 * 카드 아래에서 고치거나 감춰요. 감추기 = 잠시 멈춤(PAUSED)이라 마켓 목록에서만 빠지고, 감추기 취소를 누르면 다시 판매 중이 돼요.
 * 삭제는 되돌릴 수 없어요. 이미 주문받은 외주는 그대로 이어져요.
 */
export function ProductsPage() {
  const [cards, setCards] = useKept('my-services')
  const [error, setError] = useState('')
  const [resting, setResting] = useKept('resting-profiles') // 쉬는 중인 내 프로필 번호. 서비스가 판매 중이어도 찾기에 안 보여요
  const [busy, setBusy] = useState(null) // 상태를 바꾸는 중인 상품 번호
  const setHidden = (card, hidden) => {
    setBusy(card.id)
    setError('')
    const status = hidden ? 'PAUSED' : 'PUBLISHED'
    api(`/api/market/services/${card.id}/status`, { method: 'PATCH', body: JSON.stringify({ status }) })
      .then(() => setCards((list) => list.map((c) => (c.id === card.id ? { ...c, status } : c))))
      .catch((e) => setError(e.message))
      .finally(() => setBusy(null))
  }
  const remove = async (card) => {
    const ok = await askConfirm({
      title: `'${card.title}' 서비스를 삭제할까요?`,
      description: `삭제하면 되돌릴 수 없어요. 이미 주문받은 외주는 그대로 이어져요.${card.status === 'PUBLISHED' ? ' 잠깐 쉬는 거라면 감추기를 써 주세요.' : ''}`,
      confirmText: '삭제',
      danger: true,
    })
    if (!ok) return
    setBusy(card.id)
    setError('')
    api(`/api/market/services/${card.id}`, { method: 'DELETE' })
      .then(() => setCards((list) => list.filter((c) => c.id !== card.id)))
      .catch((e) => setError(e.message))
      .finally(() => setBusy(null))
  }
  useEffect(() => {
    const load = () => api('/api/market/services/mine').then(setCards).catch((e) => setError(e.message))
    load()
    api('/api/market/profiles/me').then((m) => setResting([m.personal, ...m.teams.map((t) => t.profile)]
      .filter((p) => p && !(p.isPublic && p.available)).map((p) => p.id))).catch(() => {})
    window.addEventListener('market:notice', load) // 관리자가 멈추거나 지우면 바로 바뀌게
    return () => window.removeEventListener('market:notice', load)
  }, [setCards, setResting])
  return (
    <MarketShell title="내 서비스" description="가격과 구성을 올려 두면 의뢰인이 바로 맡길 수 있어요."
      actions={<Link className="btn btn-primary" to="/market/sell">+ 새 서비스</Link>}>
      {error && <p className="error-banner">{error}</p>}
      {!cards && !error && <p className="muted mk-wait">불러오는 중…</p>}
      {cards?.some((c) => c.status === 'PUBLISHED' && resting?.includes(c.profileId)) && (
        <p className="mk-warn">프로필이 쉬는 중이라 판매 중인 서비스도 찾기에 안 보여요. <Link to="/market/profile">의뢰 다시 받기</Link></p>
      )}
      {cards?.length === 0 && (
        <section className="card mk-empty-card">
          <p className="muted">아직 올린 서비스가 없어요. 잘하는 일을 하나 올려 볼까요?</p>
          <Link className="btn btn-primary" to="/market/sell">첫 서비스 등록하기</Link>
        </section>
      )}
      {cards?.length > 0 && <div className="mk-grid mk-products">{cards.map((c) => (
        <article key={c.id} className="mk-product">
          <ServiceCard card={c} showStatus />
          <div className="mk-product-acts">
            <button type="button" className="btn-ghost btn-sm mk-product-del" disabled={busy != null} aria-label={`${c.title} 삭제`} onClick={() => remove(c)}>삭제</button>
            <Link className="btn btn-surface btn-sm" to={`/market/sell?edit=${c.id}`} aria-label={`${c.title} 고치기`}>고치기</Link>
            {/* 작성 중인 상품은 아직 마켓에 안 보여서 감출 게 없어요 */}
            {c.status !== 'DRAFT' && (
              <button type="button" className="btn btn-surface btn-sm" disabled={busy != null} aria-label={`${c.title} ${c.status === 'PAUSED' ? '감추기 취소' : '감추기'}`}
                onClick={() => setHidden(c, c.status !== 'PAUSED')}>
                {c.status === 'PAUSED' ? '감추기 취소' : '감추기'}
              </button>
            )}
          </div>
        </article>
      ))}</div>}
    </MarketShell>
  )
}
