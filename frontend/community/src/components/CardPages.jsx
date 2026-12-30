import { useNavigate } from 'react-router-dom'
import { useLoginUser } from '../../../src/auth.js'
import LoadState from './LoadState.jsx'
import MoreButton from './MoreButton.jsx'
import { CardsSkeleton } from './Skeleton.jsx'
import { useCardList } from '../lib/useCardList.js'
import RecipeCard, { riseStyle } from '../pages/list/RecipeCard.jsx'
import '../pages/list/list.css'

/**
 * name: 목록마다 다른 이름 (뒤로 가기로 돌아오면 이 이름으로 보던 목록을 찾아요)
 * load(쪽 번호, 앞쪽의 마지막 줄): 마지막 줄은 두 번째 쪽부터 와요
 */
export default function CardPages({ name, load, empty, renderItem }) {
  const user = useLoginUser()
  // 계정이 바뀌면 앞 계정의 숨긴 글이 남지 않게 처음부터 다시 읽어요.
  const id = `${name}/${user?.id ?? 'none'}`
  return <Pages key={id} name={id} load={load} empty={empty} renderItem={renderItem} />
}

function Pages({ name, load, empty, renderItem }) {
  const navigate = useNavigate()
  const list = useCardList(load, name)
  const { items } = list

  if (!list.ready) return <LoadState error={list.error} retry={list.retry}><CardsSkeleton /></LoadState>

  if (items.length === 0) return empty

  return (
    <>
      <ul className="cm-cards">
        {items.map(({ card, i }) => (
          <li key={card.id} style={riseStyle(i)}>
            {renderItem ? renderItem(card) : <RecipeCard card={card} onTool={(tool) => navigate(`/?${new URLSearchParams({ tool })}`)} />}
          </li>
        ))}
      </ul>
      <MoreButton list={list} />
    </>
  )
}
