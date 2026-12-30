import AuthorLink from '../../components/AuthorLink.jsx'
import { Link } from 'react-router-dom'
import CmIcon from '../../components/CmIcon.jsx'
import OrbitCover from '../../components/OrbitCover.jsx'
import { CATEGORIES, nameOf } from '../../lib/labels.js'
import '../contest/contest.css'

/**
 * 레시피 목록의 한 칸 (client.js 의 Card 모양). 저장한 레시피 화면도 같이 써요.
 * 카드 전체가 상세로 가는 링크예요. onTool 을 주면 도구 이름을 눌러 그 도구로 거를 수 있어요.
 */
export default function RecipeCard({ card, onTool, activeTool }) {
  const counts = [
    ['프롬프트', card.promptItemCount],
    ['MCP', card.mcpCount],
    ['스킬', card.skillCount],
  ].filter(([, n]) => n > 0)
  const tools = firstFew(card.tools, 3, activeTool)
  const models = firstFew(card.models, 2)
  const rest = [...card.tools.filter((t) => !tools.includes(t)), ...card.models.filter((m) => !models.includes(m))]

  return (
    <article className="cm-card">
      <div className="cm-card-cover">
        {card.coverUrl ? (
          <img src={card.coverUrl} alt="" loading="lazy" />
        ) : (
          <OrbitCover id={card.id} label={card.tools[0] ?? '설계도'} />
        )}
      </div>
      <div className="cm-card-text">
        <h2 className="cm-card-title">
          {/* 글자 위에 덮는 링크라 카드 어디를 눌러도 상세로 가요 */}
          <Link to={`/blueprint/${card.id}`} className="cm-card-link">{card.title}</Link>
        </h2>
        <p className="cm-card-author">
          <AuthorLink author={card.author} /> · <time dateTime={card.createdAt}>{whenText(card.createdAt)}</time>
        </p>
        {card.hidden && <span className="cm-card-hidden">숨김 · 나만 보여요</span>}
      </div>

      <CardContest card={card} />

      <ul className="cm-card-tags" aria-label="도구 · 모델 · 설계도 구성">
        {card.category && nameOf(CATEGORIES, card.category) && (
          <li><span className="cm-tag cm-tag-category">{nameOf(CATEGORIES, card.category)}</span></li>
        )}
        {card.roleCount >= 2 && <li><span className="cm-tag cm-tag-multi">멀티 에이전트</span></li>}
        {tools.map((tool) => (
          <li key={`t-${tool}`}>
            {onTool ? (
              <button type="button" className="cm-tag cm-tag-button" aria-pressed={tool === activeTool} onClick={() => onTool(tool)} title={`${tool}(으)로 거르기`}>
                {tool}
              </button>
            ) : (
              <span className="cm-tag">{tool}</span>
            )}
          </li>
        ))}
        {models.map((model) => (
          <li key={`m-${model}`}><span className="cm-tag">{model}</span></li>
        ))}
        {rest.length > 0 && (
          <li><span className="cm-tag" title={rest.join(', ')}>외 {rest.length}개<span className="sr-only">: {rest.join(', ')}</span></span></li>
        )}
        {counts.length > 0 && (
          <li><span className="cm-tag">{counts.map(([label, n]) => `${label} ${n}`).join(' · ')}</span></li>
        )}
      </ul>

      <div className="cm-card-foot">
        <span className={card.liked ? 'is-on' : undefined} title="좋아요">
          <CmIcon name="heart" size={15} filled={card.liked} />
          <span className="sr-only">좋아요{card.liked ? '(누름)' : ''}</span> {card.likeCount.toLocaleString()}
        </span>
        <span className={card.saved ? 'is-on' : undefined} title="저장">
          <CmIcon name="bookmark" size={15} filled={card.saved} />
          <span className="sr-only">저장{card.saved ? '(누름)' : ''}</span> {card.saveCount.toLocaleString()}
        </span>
        <span title="발사">
          <CmIcon name="send" size={15} />
          <span className="sr-only">발사</span> {(card.followerCount ?? 0).toLocaleString()}
        </span>
        <span className="cm-card-questions" title="질문">
          <CmIcon name="message" size={15} />
          <span className="sr-only">질문</span> {(card.commentCount ?? 0).toLocaleString()}
        </span>
      </div>
    </article>
  )
}

/** 앞에서 max 개. 하나만 남으면 "외 1개" 대신 그것도 보여요. keep(지금 거르는 도구)은 뒤에 있어도 꼭 넣어요 */
function firstFew(names, max, keep) {
  if (names.length <= max + 1) return names
  const first = names.slice(0, max)
  return keep && names.includes(keep) && !first.includes(keep) ? [...first.slice(0, -1), keep] : first
}

/** 콘테스트 표시: 받은 상, 그리고 상이 없는 최근 회차는 "참가작" (발표 전에는 상이 안 와요) */
function CardContest({ card }) {
  const awards = card.awards ?? []
  const latest = card.contest && !awards.some((a) => a.contestId === card.contest.id) ? card.contest : null
  if (awards.length === 0 && !latest) return null
  return (
    <ul className="cm-card-contest" aria-label="콘테스트">
      {awards.map((a) => (
        <li key={a.contestId}><span className="cm-contest-badge is-award"><CmIcon name="trophy" size={14} /> {a.award} · {a.contestTitle}</span></li>
      ))}
      {latest && <li><span className="cm-contest-badge">{latest.title} 참가작</span></li>}
    </ul>
  )
}

/**
 * 카드가 차례로 떠오르게 몇 번째인지 넘겨요 (motion.css 의 .cm-rise).
 * 너무 늦게 뜨지 않게 9번째부터는 같이 떠올라요
 */
export function riseStyle(i) {
  return { '--rise-i': Math.min(i, 8) }
}

/** 오늘 · 어제 · n일 전 · 12월 1일 · 2025년 12월 1일 */
export function whenText(iso) {
  const at = new Date(iso)
  if (Number.isNaN(at.getTime())) return ''
  const now = new Date()
  const day = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()
  const days = Math.round((day(now) - day(at)) / 86_400_000)
  if (days <= 0) return '오늘'
  if (days === 1) return '어제'
  if (days < 7) return `${days}일 전`
  const sameYear = at.getFullYear() === now.getFullYear()
  return at.toLocaleDateString('ko-KR', { ...(sameYear ? {} : { year: 'numeric' }), month: 'long', day: 'numeric' })
}
