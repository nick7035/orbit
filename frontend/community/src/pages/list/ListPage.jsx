import { Link, useSearchParams } from 'react-router-dom'
import { useLoginUser } from '../../../../src/auth.js'
import { listRecipes } from '../../client.js'
import { TOOLS } from '../../lib/catalog.js'
import { CATEGORIES, nameOf } from '../../lib/labels.js'
import LoadState from '../../components/LoadState.jsx'
import MoreButton from '../../components/MoreButton.jsx'
import { CardsSkeleton } from '../../components/Skeleton.jsx'
import { useCardList } from '../../lib/useCardList.js'
import CmIcon from '../../components/CmIcon.jsx'
import RecipeCard, { riseStyle } from './RecipeCard.jsx'
import Hero from './Hero.jsx'
import Popular from './Popular.jsx'
import './list.css'

// 거르기 칸에는 TOOLS 가 늘 보여요. 여기 없는 도구도 카드의 도구 이름을 누르면 거를 수 있어요

const SORTS = [
  ['new', '최신순'],
  ['popular', '인기순'],
]

/**
 * 첫 화면 · 설계도 목록. 위에서부터 소개(Hero) → 인기 설계도(Popular) → 왼쪽 거르기 + 카드.
 * 검색어(q) · 도구(tool) · 카테고리(category) · 정렬(sort) · 방식(multi=1, 멀티 에이전트만)은 주소에 남겨서 뒤로 가기와 링크 공유가 돼요.
 * 검색 결과에서는 소개와 인기 설계도를 숨겨요. 도구만 고를 때는 그대로 둬서 화면이 위로 튀지 않아요.
 */
export default function ListPage() {
  const user = useLoginUser()
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const tool = params.get('tool') ?? ''
  // 목록에 없는 값은 전체로 봐요
  const category = nameOf(CATEGORIES, params.get('category')) ? params.get('category') : ''
  const sort = params.get('sort') === 'popular' ? 'popular' : 'new'
  const multi = params.get('multi') === '1'

  /** 주소의 값을 바꿔요. 빈 값과 기본값(최신순)은 주소에서 빼요. 그대로면 뒤로 가기 기록을 쌓지 않아요 */
  const change = (patch) => {
    const next = new URLSearchParams(params)
    for (const [name, value] of Object.entries(patch)) {
      if (!value || (name === 'sort' && value === 'new')) next.delete(name)
      else next.set(name, value)
    }
    if (next.toString() !== params.toString()) setParams(next)
  }
  // 이미 고른 도구를 다시 눌러도 풀리지 않아요. 푸는 건 "전체 도구"
  const pickTool = (name) => name !== tool && change({ tool: name })
  // 주소의 값과 다를 때만 바꿔요 (고른 것을 다시 눌러도 뒤로 가기 기록이 쌓이지 않고, 모르는 값은 "전체"로 지워져요)
  const pickCategory = (value) => value !== (params.get('category') ?? '') && change({ category: value })
  /** 카드의 도구 이름으로 거를 때: 거르기 칸이 화면 위로 지나갔으면(좁은 화면) 보이게 올려요 */
  const pickFromCard = (name) => {
    pickTool(name)
    const rail = document.querySelector('.cm-rail')
    if (rail && rail.getBoundingClientRect().bottom < 0) rail.scrollIntoView({ block: 'start' })
  }

  // 제목에 쓰는 조건: "Codex · 멀티 에이전트"
  const kind = [nameOf(CATEGORIES, category), tool, multi && '멀티 에이전트'].filter(Boolean).join(' · ')
  const choices = tool && !TOOLS.includes(tool) ? [...TOOLS, tool] : TOOLS
  // 로그인이 바뀌면 좋아요 · 저장 표시가 달라져서 다시 불러요
  const key = JSON.stringify([q, tool, category, sort, multi, user?.id ?? null])

  return (
    <>
      {!q && <Hero />}
      {!q && <Popular key={user?.id ?? 'guest'} />}

      <div className="cm-browse">
        <aside className="cm-rail" aria-label="거르기">
          <div className="cm-rail-group">
            <p className="cm-rail-title" id="cm-rail-tool">도구</p>
            <div className="cm-rail-list" role="group" aria-labelledby="cm-rail-tool">
              {['', ...choices].map((name) => (
                <button key={name} type="button" aria-pressed={name === tool} onClick={() => pickTool(name)}>
                  <span>{name || '전체 도구'}</span>
                  {name === tool && <CmIcon name="check" size={18} />}
                </button>
              ))}
            </div>
          </div>
          <div className="cm-rail-multi">
            <button
              type="button"
              className="cm-rail-switch"
              role="switch"
              aria-checked={multi}
              aria-describedby="cm-rail-multi-hint"
              onClick={() => change({ multi: multi ? '' : '1' })}
            >
              멀티 에이전트만
              <span aria-hidden="true" className={multi ? 'switch on' : 'switch'}>
                <span className="switch-knob" />
              </span>
            </button>
            <p id="cm-rail-multi-hint">AI 여러 개를 나눠 쓴 설계도</p>
          </div>
        </aside>

        <div className="cm-browse-main">
          <div className="cm-browse-head">
            {q ? <h1>"{q}" 검색 결과</h1> : <h2>{kind ? `${kind} 설계도` : '모든 설계도'}</h2>}
            <div className="cm-browse-tools">
              <div className="seg" role="group" aria-label="정렬">
                {SORTS.map(([value, label]) => (
                  <button
                    key={value}
                    type="button"
                    className={sort === value ? 'seg-btn is-on' : 'seg-btn'}
                    aria-pressed={sort === value}
                    onClick={() => change({ sort: value })}
                  >
                    {label}
                  </button>
                ))}
              </div>
              {/* 첫 화면은 소개에 올리기 버튼이 있어서, 검색 결과에서만 정렬 옆에 둬요 */}
              {q && (
                <Link to="/new" className="cm-upload">
                  <CmIcon name="plus" size={16} />
                  설계도 올리기
                </Link>
              )}
            </div>
          </div>

          <div className="cm-cats" role="group" aria-label="카테고리">
            {[['', '전체'], ...CATEGORIES].map(([value, label]) => (
              <button key={value || 'all'} type="button" aria-pressed={category === value} onClick={() => pickCategory(value)}>
                {label}
              </button>
            ))}
          </div>

          {/* key: 조건이 바뀌면 "더 보기"로 불러온 쪽도 처음부터 다시 */}
          <Results
            key={key}
            name={`list/${key}`}
            q={q}
            tool={tool}
            category={category}
            sort={sort}
            multi={multi}
            onTool={pickFromCard}
            onClear={() => change({ q: '', tool: '', category: '', multi: '' })}
          />
        </div>
      </div>
    </>
  )
}

function Results({ name, q, tool, category, sort, multi, onTool, onClear }) {
  const list = useCardList((page) => listRecipes({ q, tool, category, sort, multi, page }), name)
  const { items } = list

  if (!list.ready) return <LoadState error={list.error} retry={list.retry}><CardsSkeleton /></LoadState>

  if (items.length === 0) {
    return q || tool || category || multi ? (
      <div className="cm-state cm-list-empty">
        <p>조건에 맞는 설계도가 없어요.</p>
        {q && <p className="cm-list-empty-hint">다른 낱말로 찾아보거나, 도구 이름 · 모델 이름으로 찾아보세요.</p>}
        <button type="button" className="cm-empty-btn" onClick={onClear}>전체 설계도 보기</button>
      </div>
    ) : (
      <div className="cm-state">
        <p>아직 올라온 설계도가 없어요. 첫 설계도를 올려 보세요.</p>
        <Link className="btn btn-primary" to="/new">설계도 올리기</Link>
      </div>
    )
  }

  return (
    <>
      <ul className="cm-cards">
        {items.map(({ card, i }) => (
          <li key={card.id} style={riseStyle(i)}><RecipeCard card={card} onTool={onTool} activeTool={tool} /></li>
        ))}
      </ul>
      <MoreButton list={list} />
    </>
  )
}
