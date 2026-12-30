import { ViewCount } from '../common/parts.jsx'
import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import Icon from '../../../components/Icon.jsx'
import { Avatar, NewBadge, serviceMenu } from './ShopCards.jsx'
import { categoryLabel } from './marketText.js'
import './store.css'
import { WithFavorite } from '../common/favorites.jsx'
import { ServicePoster } from './MarketArt.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'

/**
 * 서비스 찾기 조각들 (시안 A "기록으로 고르는 외주").
 *   - StoreRow: "제목 · 전체 보기" + 가로로 넘기는 타일 한 줄
 *   - ServiceTile: 표지 + 글 (맨 아랫줄에 기록과 가격)
 */


/** 사진을 자르지 않고 보여 줄 때 뒤에 흐리게 깔 같은 사진 (CSS 의 ::before 가 --thumb 을 써요) */
const thumbStyle = (url) => (url ? { '--thumb': `url("${url}")` } : undefined)

/**
 * 목록 표지에 사진을 맞추는 법: 보통은 칸을 꽉 채우고, 세로로 긴 사진은 윗부분부터 보여 줘요.
 * 아주 넓은 배너(가로가 세로의 2.2배 넘게)만 양옆이 많이 잘려서 통째로 보여 줘요 (통째로는 상세 화면에서 봐요).
 */
const fitOf = (img) => {
  const ratio = img.naturalWidth / (img.naturalHeight || 1)
  return ratio > 2.2 ? 'whole' : ratio < 0.9 ? 'top' : ''
}

/** 서비스 표지: 사진이 있으면 사진(칸에 꽉 차게), 없으면 옅은 분야 색 바탕 + 큰 첫 글자. 왼쪽 위에 분야 이름표 */
function Cover({ card, big }) {
  const [fit, setFit] = useState('')
  return (
    <div className={`st-cover${big ? ' is-big' : ''}${card.thumbnailUrl ? ' has-img' : ''}`} data-cat={card.category ?? 'NONE'} data-fit={fit || undefined}
      style={thumbStyle(card.thumbnailUrl)}>
      {card.thumbnailUrl
        ? <img key={card.thumbnailUrl} src={card.thumbnailUrl} alt="" loading="lazy" onLoad={(e) => setFit(fitOf(e.currentTarget))} onError={(e) => { e.currentTarget.style.display = 'none' }} />
        : <ServicePoster category={card.category} />}
      <span className="st-cover-label" aria-hidden="true">{categoryLabel(card.category)}</span>
    </div>
  )
}

/**
 * 서비스 타일 (상자 없이 표지 + 글): 표지 → 제목 → 작업자 · ✓ 인증 → 선 → 별점 · 구매 | 시작 가격.
 * 맨 아랫줄이 고르는 기준(기록)과 가격이라 가장 또렷하게 써요
 */
export function ServiceTile({ card }) {
  const navigate = useNavigate()
  const reviewed = card.reviewCount > 0
  return (
    <WithFavorite kind="services" id={card.id} name={card.title}>
    <Link to={`/market/services/${card.id}`} className="st-tile" ref={menuScope(() => serviceMenu(card, navigate))}>
      <Cover card={card} />
      <p className="st-tile-title"><NewBadge card={card} />{card.title}</p>
      <p className="st-tile-who">
        <Avatar url={card.profileAvatarUrl} name={card.profileName} />
        <span className="st-tile-name">{card.profileName}</span>
        {card.verifiedProjects > 0 && <span className="st-vf" title="Orbit에서 실제로 끝낸 외주와 공개한 프로젝트 수예요">✓ Orbit 작업 {card.verifiedProjects}건</span>}
        <ViewCount value={card.viewCount} className="st-tile-views" />
      </p>
      <p className="st-tile-rec">
        <span className="st-rec">
          {reviewed
            ? <><span className="st-star" aria-hidden="true">★</span> <b className="num">{Number(card.avgRating).toFixed(1)}</b>{card.orders > 0 && <> · 구매 <span className="num">{card.orders}</span>건</>}</>
            : '첫 리뷰를 기다려요'}
        </span>
        <span className="st-price num">{card.minPrice == null ? '가격 문의' : <>{Number(card.minPrice).toLocaleString()}<small>원~</small></>}</span>
      </p>
    </Link>
    </WithFavorite>
  )
}

/** 한 줄: 제목 + 전체 보기, 가로로 넘기는 타일 (좌우 버튼으로도 넘겨요) */
export function StoreRow({ title, hint, onAll, children }) {
  const track = useRef(null)
  const [edge, setEdge] = useState({ start: true, end: true }) // 맨 앞·맨 끝인지 (넘길 게 없으면 둘 다 true)

  // 한 칸(카드 + 간격) 너비. 칸 수는 CSS 가 화면 폭에 맞춰 정해요 (5·4·3·2개가 딱 맞게)
  const step = () => {
    const el = track.current
    const first = el?.firstElementChild
    if (!first) return 0
    return first.getBoundingClientRect().width + parseFloat(getComputedStyle(el).columnGap || 0)
  }
  // 버튼: 한 화면(보이는 카드 수)만큼 넘겨요
  const page = (dir) => {
    const el = track.current
    const w = step()
    if (!el || !w) return
    const per = Math.max(1, Math.round((el.clientWidth + 1) / w))
    el.scrollBy({ left: dir * per * w, behavior: 'smooth' })
  }

  useEffect(() => {
    const el = track.current
    if (!el) return undefined
    const update = () => setEdge({ start: el.scrollLeft <= 2, end: el.scrollLeft + el.clientWidth >= el.scrollWidth - 2 })
    update()
    el.addEventListener('scroll', update, { passive: true })
    const ro = new ResizeObserver(update)
    ro.observe(el)

    // 마우스 휠: 줄 위에서 위아래로 굴리면 옆으로 한 칸씩. 맨 끝에 닿으면 페이지가 그대로 내려가요
    let wheelLock = 0
    const onWheel = (e) => {
      if (Math.abs(e.deltaX) >= Math.abs(e.deltaY) || e.ctrlKey) return // 트랙패드 가로 밀기·확대는 브라우저에 맡겨요
      const dir = Math.sign(e.deltaY)
      const atStart = el.scrollLeft <= 2
      const atEnd = el.scrollLeft + el.clientWidth >= el.scrollWidth - 2
      if ((dir < 0 && atStart) || (dir > 0 && atEnd)) return
      e.preventDefault()
      const now = Date.now()
      if (now < wheelLock) return
      wheelLock = now + 220
      el.scrollBy({ left: dir * step(), behavior: 'smooth' })
    }
    el.addEventListener('wheel', onWheel, { passive: false })

    // 마우스로 잡아당기기: 끌면 따라 움직이고, 놓으면 가까운 카드에 맞춰요. 끌었으면 카드 클릭은 무시해요
    let drag = null
    const onDown = (e) => {
      if (e.pointerType !== 'mouse' || e.button !== 0) return
      drag = { x: e.clientX, left: el.scrollLeft, moved: false, id: e.pointerId }
    }
    const onMove = (e) => {
      if (!drag) return
      const dx = e.clientX - drag.x
      if (!drag.moved && Math.abs(dx) < 6) return
      if (!drag.moved) {
        drag.moved = true
        el.classList.add('is-dragging')
        el.setPointerCapture?.(drag.id)
      }
      el.scrollLeft = drag.left - dx
    }
    const onUp = () => {
      if (!drag) return
      const moved = drag.moved
      drag = null
      if (!moved) return
      el.classList.remove('is-dragging')
      const w = step()
      if (w) el.scrollTo({ left: Math.round(el.scrollLeft / w) * w, behavior: 'smooth' })
      // 놓는 순간 생기는 클릭(카드 열기)을 한 번만 막아요
      const stop = (ev) => { ev.preventDefault(); ev.stopPropagation() }
      el.addEventListener('click', stop, { capture: true, once: true })
      setTimeout(() => el.removeEventListener('click', stop, { capture: true }), 0)
    }
    const noNativeDrag = (e) => e.preventDefault() // 링크·사진이 끌려가지 않게
    el.addEventListener('pointerdown', onDown)
    el.addEventListener('pointermove', onMove)
    el.addEventListener('pointerup', onUp)
    el.addEventListener('pointercancel', onUp)
    el.addEventListener('dragstart', noNativeDrag)
    return () => {
      el.removeEventListener('scroll', update)
      ro.disconnect()
      el.removeEventListener('wheel', onWheel)
      el.removeEventListener('pointerdown', onDown)
      el.removeEventListener('pointermove', onMove)
      el.removeEventListener('pointerup', onUp)
      el.removeEventListener('pointercancel', onUp)
      el.removeEventListener('dragstart', noNativeDrag)
    }
  }, [])

  const many = !(edge.start && edge.end) // 한 화면에 다 들어오면 좌우 버튼을 숨겨요
  return (
    <section className="st-row">
      <header className="st-row-head">
        <h2>{title}{hint && <small>{hint}</small>}</h2>
        <div className="st-row-tools">
          {onAll && <button type="button" className="st-all" onClick={onAll}>전체 보기 <Icon name="chevron" size={14} /></button>}
          {many && <button type="button" className="st-arrow" aria-label="이전" disabled={edge.start} onClick={() => page(-1)}><Icon name="chevronLeft" size={16} /></button>}
          {many && <button type="button" className="st-arrow" aria-label="다음" disabled={edge.end} onClick={() => page(1)}><Icon name="chevron" size={16} /></button>}
        </div>
      </header>
      <div className="st-track" ref={track}>{children}</div>
    </section>
  )
}
