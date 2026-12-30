import { Link } from 'react-router-dom'
import { listContests } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import { CardsSkeleton } from '../../components/Skeleton.jsx'
import { useLoad } from '../../lib/useLoad.js'
import { leftText, periodText, statusName, voteText } from './contestText.js'
import './contest.css'

const GROUPS = [
  ['진행 중', (c) => c.status === 'OPEN' || c.status === 'VOTING'],
  ['예정', (c) => c.status === 'UPCOMING'],
  ['지난 콘테스트', (c) => c.status === 'JUDGING' || c.status === 'ANNOUNCED'],
]

/** 콘테스트 목록: 진행 중 · 예정 · 지난 것 */
export default function ContestListPage() {
  const { data, error, retry } = useLoad(listContests, 'contests')

  return (
    <div className="cm-contests">
      <div className="cm-contests-intro">
        <h1>콘테스트</h1>
        <p>한 달에 한 번 주제를 정해 설계도를 모아요. 한 사람당 설계도 1개를 낼 수 있고, 수상작은 유저 투표로 정해요.</p>
      </div>
      {!data ? (
        <LoadState error={error} retry={retry}><CardsSkeleton count={3} /></LoadState>
      ) : data.length === 0 ? (
        <p className="cm-state">아직 열린 콘테스트가 없어요. 곧 첫 콘테스트를 열 거예요.</p>
      ) : (
        GROUPS.map(([title, pick]) => {
          const list = data.filter(pick)
          if (list.length === 0) return null
          return (
            <section key={title} className="cm-contest-group" aria-label={title}>
              <h2>{title}</h2>
              <ul className={title === '진행 중' ? 'cm-contest-list is-big' : 'cm-contest-list'}>
                {list.map((c) => <li key={c.id}><ContestCard contest={c} /></li>)}
              </ul>
            </section>
          )
        })
      )}
    </div>
  )
}

function ContestCard({ contest: c }) {
  const left = leftText(c)
  return (
    <article className="cm-contest-card">
      <p className="cm-contest-top">
        <span className={`cm-contest-status is-${c.status.toLowerCase()}`}>{statusName(c.status)}</span>
        {left && <span className="cm-contest-left">{left}</span>}
      </p>
      <h3><Link to={`/contests/${c.id}`} className="cm-contest-link">{c.title}</Link></h3>
      <p className="cm-contest-period">{periodText(c)}</p>
      {c.voteEndsAt && <p className="cm-contest-period">{voteText(c)}</p>}
      <p className="cm-contest-count">참가작 {c.entryCount.toLocaleString()}개</p>
    </article>
  )
}
