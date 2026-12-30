import AuthorLink from '../../components/AuthorLink.jsx'
import { useCallback, useState } from 'react'
import { Link } from 'react-router-dom'
import { getRecipe, listRecipes } from '../../client.js'
import CmIcon from '../../components/CmIcon.jsx'
import OrbitCover from '../../components/OrbitCover.jsx'
import { useLoad } from '../../lib/useLoad.js'

function CardPhoto({ src }) {
  const [loaded, setLoaded] = useState(false)

  // 캐시에서 먼저 읽은 사진도 원래 비율로 보여 줘요
  const checkPhoto = useCallback((img) => {
    if (img?.complete && img.naturalWidth > 0) setLoaded(true)
  }, [])

  return (
    <div className={loaded ? 'cm-feature-cover is-loaded' : 'cm-feature-cover'}>
      <img ref={checkPhoto} src={src} alt="" loading="lazy" onLoad={() => setLoaded(true)} onError={() => setLoaded(false)} />
    </div>
  )
}

/**
 * 첫 화면의 이번 주 인기 설계도 띠: 최근 7일 좋아요 + 발사(×2) 1~3위.
 * 서버가 활동 있는 설계도만 순서대로 주고, 없거나 불러오지 못하면 띠를 통째로 숨겨요 (목록은 아래에 따로 있어서요).
 */
export default function Popular() {
  const { data, error } = useLoad(() => listRecipes({ sort: 'weekly', page: 0 }), 'weekly')
  if (error) return null
  const top = data?.items.slice(0, 3)
  if (top && top.length === 0) return null

  return (
    <section className="cm-popular" aria-labelledby="cm-popular-title" aria-busy={!top}>
      <div className="cm-popular-head">
        <h2 id="cm-popular-title">이번 주 인기 설계도</h2>
        <span>최근 7일 동안 좋아요와 발사를 많이 받은 순서예요</span>
      </div>
      <ol className="cm-popular-list">
        {top
          ? top.map((card, i) => (
              <li key={card.id} style={{ '--rise-i': i }}>
                {i === 0 ? <Featured card={card} /> : <RunnerUp card={card} rank={i + 1} />}
              </li>
            ))
          : [0, 1, 2].map((i) => <li key={i} className="cm-popular-ghost" />)}
      </ol>
    </section>
  )
}

function Featured({ card }) {
  const { data } = useLoad(() => getRecipe(card.id), card.id)
  const prompt = data?.prompts?.[0]?.body?.trim()
  const path = `/blueprint/${card.id}`

  return (
    <div className="cm-feature">
      <Link className="cm-feature-photo" to={path} tabIndex={-1} aria-hidden="true">
        {card.coverUrl ? (
          <CardPhoto key={card.coverUrl} src={card.coverUrl} />
        ) : (
          <div className="cm-feature-cover"><OrbitCover id={card.id} /></div>
        )}
      </Link>
      <div className="cm-feature-info">
        <h3>
          <span className="cm-popular-rank" aria-hidden="true">1</span>
          <Link to={path}>{card.title}</Link>
        </h3>
        {prompt && <blockquote>“{prompt}”</blockquote>}
        <div className="cm-feature-author"><AuthorLink author={card.author} />
          <span>{[...card.tools, ...card.models].map((name) => ' · ' + name).join('')}</span></div>
        <div className="cm-popular-meta"><PopularCounts card={card} /></div>
        <div className="cm-feature-actions">
          <Link className="cm-launch" to={path} state={{ follow: true }}>
            <CmIcon name="send" size={18} />
            내 Orbit 으로 발사
          </Link>
          <Link className="cm-feature-view" to={path}>설계도 보기</Link>
        </div>
      </div>
    </div>
  )
}

function RunnerUp({ card, rank }) {
  return (
    <Link to={`/blueprint/${card.id}`} className="cm-popular-item">
      <span className="cm-popular-rank" aria-hidden="true">{rank}</span>
      <span className="cm-popular-thumb">
        {card.coverUrl ? <img src={card.coverUrl} alt="" loading="lazy" /> : <OrbitCover id={card.id} />}
      </span>
      <span className="cm-popular-text">
        <strong>{card.title}</strong>
        <span className="cm-popular-meta">
          {card.tools[0] && <span>{card.tools[0]}</span>}
          <PopularCounts card={card} />
        </span>
      </span>
    </Link>
  )
}

function PopularCounts({ card }) {
  return (
    <>
      {card.likeCount > 0 && (
        <span className="cm-popular-like">
          <CmIcon name="heart" size={13} filled />
          <span className="sr-only">좋아요</span>{card.likeCount.toLocaleString()}
        </span>
      )}
      {card.followerCount > 0 && (
        <span className="cm-popular-launch">
          <CmIcon name="send" size={13} />
          <span className="sr-only">발사</span>{card.followerCount.toLocaleString()}
        </span>
      )}
      {card.saveCount > 0 && <span>저장 {card.saveCount.toLocaleString()}</span>}
    </>
  )
}
