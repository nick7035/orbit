import { useEffect, useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom'
import { useLoginUser } from '../../../../src/auth.js'
import { getContest, listContestEntries } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import MoreButton from '../../components/MoreButton.jsx'
import { loginUrl } from '../../lib/links.js'
import { useCardList } from '../../lib/useCardList.js'
import { useLoad } from '../../lib/useLoad.js'
import RecipeCard from '../list/RecipeCard.jsx'
import NotFoundPage from '../NotFoundPage.jsx'
import { dateText, leftText, periodText, statusName, voteText } from './contestText.js'
import '../list/list.css'
import './contest.css'

/** 콘테스트 상세: 주제 · 기간, 발표 뒤 수상작, 참가작 */
export default function ContestPage() {
  const { id } = useParams()
  const user = useLoginUser()
  const key = `${id}/${user?.id}`
  const { data, error, retry } = useLoad(() => getContest(id), key)
  const location = useLocation()
  const navigate = useNavigate()
  const [fresh, setFresh] = useState(null) // 알림을 눌러 새로 받은 것 { base: 그때 보던 자료, contest }

  // 보던 콘테스트의 알림을 누르면 화면을 비우지 않고 새로 받아요. 처음 불러오는 중이면 그대로 둬요
  useEffect(() => {
    if (!location.state?.notice) return
    const { pathname, search, hash } = location
    const state = { ...location.state }
    delete state.notice
    navigate({ pathname, search, hash }, { replace: true, state })
    if (data) getContest(id).then((contest) => setFresh({ base: data, contest }), () => {})
  }, [location, navigate, data, id])

  if (error?.status === 404 || error?.status === 400) return <NotFoundPage what="콘테스트예요" />
  if (!data) return <LoadState error={error} retry={retry} />
  return <Contest key={key} name={`entries/${key}`} contest={fresh?.base === data ? fresh.contest : data} loggedIn={!!user} />
}

function Contest({ name, contest: c, loggedIn }) {
  const left = leftText(c)
  return (
    <article className="cm-contest">
      <nav className="cm-crumb" aria-label="위치">
        <Link to="/contests">콘테스트</Link> <span aria-hidden="true">›</span> <span>{c.title}</span>
      </nav>

      <header className="cm-panel cm-contest-head">
        <p className="cm-contest-top">
          <span className={`cm-contest-status is-${c.status.toLowerCase()}`}>{statusName(c.status)}</span>
          {left && <span className="cm-contest-left">{left}</span>}
        </p>
        <h1>{c.title}</h1>
        <p className="cm-contest-period">
          {periodText(c)}{c.voteEndsAt && ` · ${voteText(c)}`} · 참가작 {c.entryCount.toLocaleString()}개
        </p>
        <p className="cm-contest-period">수상작은 {c.voteEndsAt ? '유저 투표로 정해요' : '운영자가 골랐어요'}</p>
        {c.description && <p className="cm-contest-desc">{c.description}</p>}
        <Join contest={c} loggedIn={loggedIn} />
      </header>

      {c.status === 'ANNOUNCED' && c.winners.length > 0 && (
        <section className="cm-contest-section" aria-labelledby="cm-contest-winners">
          <h2 id="cm-contest-winners">수상작</h2>
          {c.announcedAt && <p className="cm-muted cm-contest-sub">{dateText(c.announcedAt, { time: false })} 발표</p>}
          <ul className="cm-cards">
            {c.winners.map((w) => (
              <li key={w.recipe.id} className="cm-winner">
                <p className="cm-winner-award">
                  {w.award}
                  {w.wins != null && <span className="cm-winner-wins"> · {w.wins.toLocaleString()}표</span>}
                </p>
                <RecipeCard card={w.recipe} />
              </li>
            ))}
          </ul>
        </section>
      )}

      <section className="cm-contest-section" aria-labelledby="cm-contest-entries">
        <h2 id="cm-contest-entries">참가작</h2>
        {c.status === 'UPCOMING' ? <p className="cm-state">시작하면 여기에 참가작이 보여요.</p> : (
          <>
            <p className="cm-muted cm-contest-sub">{c.status === 'VOTING' ? '사람마다 다른 순서로 보여요.' : '낸 순서대로, 최근에 낸 것이 먼저예요.'}</p>
            <Entries name={name} contestId={c.id} myVote={c.myVote} />
          </>
        )}
      </section>
    </article>
  )
}

/** 참가 안내. 눌러도 안 되는 버튼은 두지 않아요 */
function Join({ contest: c, loggedIn }) {
  if (c.status === 'UPCOMING') {
    return <p className="cm-contest-join">시작하면 사이트 주소가 있는 설계도만 낼 수 있어요.</p>
  }
  if (c.status === 'VOTING') {
    return (
      <div className="cm-contest-join is-vote">
        {!c.myVote ? (
          <p>참가작에 들어가 직접 해 보고, 가장 마음에 드는 작품에 투표해 주세요. 한 사람 1표예요.</p>
        ) : c.myVoteTitle == null ? (
          <p>투표한 작품을 지금은 볼 수 없어요. 다른 작품에 투표할 수 있어요.</p>
        ) : (
          <>
            <p>‘{c.myVoteTitle}’에 투표했어요. 투표가 끝나기 전까지 바꿀 수 있어요.</p>
            <Link className="btn btn-secondary" to={`/blueprint/${c.myVote}`}>투표한 작품 보기</Link>
          </>
        )}
      </div>
    )
  }
  if (c.status === 'JUDGING') {
    return <p className="cm-contest-join">{c.voteEndsAt ? '투표가 끝났어요. 운영자가 결과를 정리하고 있어요.' : '마감했어요. 운영자가 수상작을 고르고 있어요.'}</p>
  }
  if (c.status !== 'OPEN') return null
  if (!loggedIn) {
    return (
      <div className="cm-contest-join">
        <p>로그인하면 내 설계도를 낼 수 있어요. 한 사람당 1개예요. 사이트 주소가 있는 설계도만 낼 수 있어요.</p>
        <a className="btn btn-primary" href={loginUrl()}>로그인하고 참가하기</a>
      </div>
    )
  }
  if (c.myEntry) {
    return (
      <div className="cm-contest-join">
        <p>이 콘테스트에 설계도를 냈어요. 마감 전까지 설계도 화면에서 뺄 수 있어요.</p>
        <Link className="btn btn-secondary" to={`/blueprint/${c.myEntry}`}>내 참가작 보기</Link>
      </div>
    )
  }
  return (
    <div className="cm-contest-join">
      <p>새로 올리거나, 이미 올린 내 설계도 화면에서 "콘테스트에 내기"를 누르면 돼요. 한 사람당 1개예요. 사이트 주소가 있는 설계도만 낼 수 있어요.</p>
      {/* 올리기 화면에서 이 콘테스트가 미리 골라져 있어요 (바꾸거나 "내지 않기"로 돌릴 수 있어요) */}
      <Link className="btn btn-primary" to={`/new?contest=${c.id}`}>설계도 올리고 참가하기</Link>
    </div>
  )
}

function Entries({ name, contestId, myVote }) {
  const list = useCardList((page) => listContestEntries(contestId, page), name)
  const items = list.items.map(({ card }) => card)

  if (!list.ready) return <LoadState error={list.error} retry={list.retry} />
  if (items.length === 0) return <p className="cm-state">아직 낸 설계도가 없어요.</p>
  return (
    <>
      <ul className="cm-cards">
        {items.map((card) => (
          <li key={card.id} className={card.id === myVote ? 'cm-winner' : undefined}>
            {card.id === myVote && <p className="cm-winner-award">내가 투표한 작품</p>}
            <RecipeCard card={card} />
          </li>
        ))}
      </ul>
      <MoreButton list={list} />
    </>
  )
}
