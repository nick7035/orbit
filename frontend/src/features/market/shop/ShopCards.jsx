import { ViewCount } from '../common/parts.jsx'
import SafeImg from '../common/SafeImg.jsx'
import { Link, useNavigate } from 'react-router-dom'
import { categoryLabel, initial, ownerLabel, ratingText, STATUS, won } from './marketText.js'
import { menuScope } from '../../../components/AppContextMenu.jsx'

/** 서비스·프로필 카드의 우클릭 메뉴 (마켓 첫 화면 타일도 같이 써요) */
export const serviceMenu = (card, navigate) => ({
  title: card.title,
  items: [
    { key: 'sc-open', label: '서비스 보기', icon: 'eye', onSelect: () => navigate(`/market/services/${card.id}`) },
    card.category && { key: 'sc-cat', label: `${categoryLabel(card.category)} 서비스 모아 보기`, icon: 'filter', onSelect: () => navigate(`/market?category=${card.category}`) },
  ],
})
export const profileMenu = (card, navigate) => ({
  title: card.name,
  items: [
    { key: 'pf-open', label: '프로필 보기', icon: 'user', onSelect: () => navigate(`/market/teams/${card.id}`) },
    { key: 'pf-req', label: '일 맡기기', icon: 'plus', onSelect: () => navigate('/market/requests/new') },
  ],
})

/** 서비스 카드: 썸네일, 제목, "○○원부터", Orbit 작업 수 */
export function ServiceCard({ card, showStatus = false }) {
  const navigate = useNavigate()
  const status = STATUS[card.status]
  return (
    <Link to={`/market/services/${card.id}`} className="mk-card mk-service" ref={menuScope(() => serviceMenu(card, navigate))}>
      <div className={`mk-svc-thumb${card.thumbnailUrl ? ' has-img' : ''}`} data-cat={card.category ?? 'NONE'}
        style={card.thumbnailUrl ? { '--thumb': `url("${card.thumbnailUrl}")` } : undefined}>
        {card.thumbnailUrl
          ? <img key={card.thumbnailUrl} src={card.thumbnailUrl} alt="" loading="lazy" onError={(e) => { e.currentTarget.style.display = 'none' }} />
          : <span aria-hidden="true">{categoryLabel(card.category)}</span>}
        {showStatus && status && <span className={`pill ${status.tone} mk-svc-thumb-status`}>{status.label}</span>}
      </div>
      <div className="mk-service-body">
        <p className="mk-seller">
          <Avatar url={card.profileAvatarUrl} name={card.profileName} />
          {card.profileName}<span className="mk-owner">{ownerLabel(card.ownerType)}</span>
        </p>
        <h3 className="mk-service-title"><NewBadge card={card} />{card.title}</h3>
        <p className="mk-price">{card.minPrice == null ? '가격 미정' : <>{won(card.minPrice)}<small>부터</small></>}</p>
        <p className="mk-meta">
          <VerifiedBadge count={card.verifiedProjects} />
          <span>{ratingText(card.avgRating, card.reviewCount)}</span>
          {card.orders > 0 && <span>구매 {card.orders}</span>}
          <ViewCount value={card.viewCount} />
        </p>
        <ReplyLine minutes={card.firstReplyMinutes} repeat={card.repeatClients} />
      </div>
    </Link>
  )
}

/** "보통 1시간 안에 답해요 · 재의뢰 3명" (Orbit 대화 기록으로 계산) */
export function ReplyLine({ minutes, repeat }) {
  const reply = replyWithin(minutes)
  if (!reply && !repeat) return null
  return (
    <p className="mk-replytime">
      {reply && <span>{reply}</span>}
      {reply && repeat > 0 && ' · '}
      {repeat > 0 && <span>재의뢰 {repeat}명</span>}
    </p>
  )
}

export function replyWithin(min) {
  if (min == null) return null
  if (min <= 60) return '보통 1시간 안에 답해요'
  if (min <= 60 * 24) return `보통 ${Math.ceil(min / 60)}시간 안에 답해요`
  return `보통 ${Math.ceil(min / 60 / 24)}일 안에 답해요`
}

/**
 * 전문가 찾기의 한 줄 카드 (찜 목록도 같이 써요): 왼쪽 누구인지 · 가운데 대표 작업 3칸까지 · 오른쪽 금액과 평점.
 * 대표 작업 = Orbit 프로젝트(Orbit에서 진행) 먼저, 그다음 직접 등록 작업물(표지 이미지). 몇 개든 가운데 칸을 꽉 채우고,
 * 없으면 카드 보기와 같은 옅은 표지(개인 파랑 · 팀 초록)로 채워서 줄마다 칸이 맞아요.
 */
export function ProfileRow({ card }) {
  const navigate = useNavigate()
  const items = (card.showcase ?? []).slice(0, 3)
  return (
    <Link to={`/market/teams/${card.id}`} className="mk-prow" ref={menuScope(() => profileMenu(card, navigate))}>
      <div className="mk-prow-left">
        <div className="mk-prow-name">
          <Avatar url={card.avatarUrl} name={card.name} size="lg" />
          <strong>{card.name}</strong><NewBadge card={card} />
          <span className="mk-owner">{ownerLabel(card.ownerType)}</span>
          {!card.available && <span className="pill warn">쉬는 중</span>}
        </div>
        <p className="mk-prow-headline">{card.headline || '아직 소개를 쓰는 중이에요'}</p>
        {card.categories?.length > 0 && (
          <p className="mk-chips">{card.categories.map((c) => <span key={c} className="mk-chip">{categoryLabel(c)}</span>)}</p>
        )}
      </div>
      {items.length > 0 ? (
        <div className="mk-prow-works">
          {items.map((it) => (
            <div key={`${it.kind}-${it.id}`} className={`mk-show${it.coverUrl ? ' has-img' : ''}`}>
              {it.coverUrl && <img src={it.coverUrl} alt="" loading="lazy" />}
              {it.kind === 'ORBIT' && <span className="mk-show-badge orbit">Orbit에서 진행</span>}
              <span className="mk-show-title">{it.title}</span>
            </div>
          ))}
        </div>
      ) : (
        <div className="bk-cover ex-cover mk-prow-none" data-owner={card.ownerType === 'TEAM' ? 'TEAM' : 'USER'}>
          <span className="bk-chips"><span className="bk-chip">포트폴리오 없음</span></span>
        </div>
      )}
      <div className="mk-prow-end">
        {card.minPrice != null
          ? <p><span className="mk-prow-price num">{won(card.minPrice)}<small>부터</small></span>서비스 {card.serviceCount}개</p>
          : <p>판매 중인 서비스 없음</p>}
        <p className="mk-prow-facts">
          <VerifiedBadge count={card.verifiedProjects} />
          <span>{ratingText(card.avgRating, card.reviewCount)}</span>
        </p>
        <ReplyLine minutes={card.firstReplyMinutes} repeat={card.repeatClients} />
      </div>
    </Link>
  )
}

/**
 * 전문가 찾기의 카드 보기. 틀과 크기는 일거리 찾기 카드(bk-card)와 같아요.
 * 위에는 대표 작업 사진을 작게(3칸까지), 없으면 일거리 카드 같은 옅은 표지(개인 파랑 · 팀 초록). 비어 있는 값도 줄은 남겨서 카드 높이가 모두 같아요.
 */
export function ProfileTile({ card }) {
  const navigate = useNavigate()
  const items = (card.showcase ?? []).slice(0, 3)
  const reply = replyWithin(card.firstReplyMinutes)
  return (
    <Link to={`/market/teams/${card.id}`} className="bk-card ex-card" ref={menuScope(() => profileMenu(card, navigate))}>
      {items.length > 0 ? (
        <div className="ex-works">
          {items.map((it) => (
            <span key={`${it.kind}-${it.id}`} className="ex-work" title={it.title}>
              <SafeImg src={it.coverUrl} alt={it.title} loading="lazy" fallback={<span className="ex-work-name">{it.title}</span>} />
            </span>
          ))}
        </div>
      ) : (
        <div className="bk-cover is-req ex-cover" data-owner={card.ownerType === 'TEAM' ? 'TEAM' : 'USER'}>
          <span className="bk-chips"><span className="bk-chip">포트폴리오 없음</span></span>
        </div>
      )}
      <div className="bk-body">
        <div className="ex-name">
          <Avatar url={card.avatarUrl} name={card.name} size="lg" />
          <strong>{card.name}</strong><NewBadge card={card} />
          <span className="mk-owner">{ownerLabel(card.ownerType)}</span>
          {!card.available && <span className="pill warn">쉬는 중</span>}
        </div>
        <p className="ex-line">{card.headline || '아직 소개를 쓰는 중이에요'}</p>
        <p className="ex-chips">{card.categories?.map((c) => <span key={c} className="mk-chip">{categoryLabel(c)}</span>)}</p>
        <p className="ex-line is-facts">
          {[
            card.verifiedProjects > 0 && <VerifiedBadge key="v" count={card.verifiedProjects} />,
            <span key="r">{ratingText(card.avgRating, card.reviewCount)}</span>,
            card.repeatClients > 0 && <span key="p">재의뢰 {card.repeatClients}명</span>,
            reply && <span key="m">{reply}</span>,
          ]}
        </p>
        <div className="bk-foot">
          {card.minPrice != null
            ? <><span className="ex-price num">{won(card.minPrice)}<small>부터</small></span><span className="bk-muted">서비스 {card.serviceCount}개</span></>
            : <span className="bk-muted">판매 중인 서비스 없음</span>}
        </div>
      </div>
    </Link>
  )
}

/** 크루·개인(프로필) 카드 */
export function ProfileCard({ card, preview = false }) {
  const body = (
    <>
      <div className="mk-profile-head">
        <Avatar url={card.avatarUrl} name={card.name} size="lg" />
        <div className="grow">
          <p className="mk-profile-name">{card.name}<NewBadge card={card} /><span className="mk-owner">{ownerLabel(card.ownerType)}</span></p>
          <p className="mk-profile-headline">{card.headline || '아직 소개를 쓰는 중이에요'}</p>
        </div>
        {!card.available && <span className="pill warn">쉬는 중</span>}
      </div>
      {card.categories?.length > 0 && (
        <p className="mk-chips">{card.categories.map((c) => <span key={c} className="mk-chip">{categoryLabel(c)}</span>)}</p>
      )}
      {card.skills?.length > 0 && <p className="mk-skills">{card.skills.slice(0, 6).join(' · ')}</p>}
      <p className="mk-meta">
        <VerifiedBadge count={card.verifiedProjects} />
        <span>{ratingText(card.avgRating, card.reviewCount)}</span>
      </p>
      {card.minPrice != null && <p className="mk-price sm">{won(card.minPrice)}<small>부터</small></p>}
    </>
  )
  if (preview) return <div className="mk-card mk-profile">{body}</div>
  return (
    <Link to={`/market/teams/${card.id}`} className="mk-card mk-profile">{body}</Link>
  )
}

/** 프로필 사진 동그라미. 사진이 없으면 이름 첫 글자 */
export function Avatar({ url, name, size }) {
  return (
    <span className={`mk-dot mk-avatar${size ? ` ${size}` : ''}`} aria-hidden="true">
      <SafeImg src={url} alt="" loading="lazy" fallback={initial(name)} />
    </span>
  )
}

/** 올린 지(만든 지) 14일 안이면 "신규". 인기순에서도 이 기간엔 보너스를 받아 위쪽에 보여요 */
export function NewBadge({ card }) {
  if (!card?.isNew) return null
  return <span className="mk-new" title="새로 시작했어요 (14일 안)">신규</span>
}

/**
 * 별 다섯 개 (평점만큼 노랗게 채워요, 4.3 이면 네 개 + 0.3 개).
 *   <Stars value={4.3} />            작은 별
 *   <Stars value={4.3} size="lg" />  큰 별 (크루·개인 카드)
 * 후기가 없으면 회색 빈 별이에요. 숫자·후기 수는 옆에 따로 적어요
 */
export function Stars({ value, size }) {
  const pct = Math.max(0, Math.min(100, (Number(value) || 0) * 20))
  return (
    <span className={`mk-stars${size ? ` ${size}` : ''}`} role="img" aria-label={value ? `별점 ${Number(value).toFixed(1)}점` : '아직 별점 없음'}>
      <span className="mk-stars-bg" aria-hidden="true">★★★★★</span>
      <span className="mk-stars-fill" aria-hidden="true" style={{ width: `${pct}%` }}>★★★★★</span>
    </span>
  )
}

/** Orbit 작업 수: 끝낸 외주 + 공개한 프로젝트 (Orbit 안에서 진행한 기록으로만 세요). 어느 화면에서나 이 이름 하나로 불러요. 없으면 안 보여요 */
export function VerifiedBadge({ count }) {
  if (!count) return null
  return <span className="mk-verified">✓ Orbit 작업 {count}건</span>
}
