import { useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { getContest, voteContest } from '../../client.js'
import { loginUrl, safeHref } from '../../lib/links.js'
import { useLoad } from '../../lib/useLoad.js'
import DraftDialog from '../edit/DraftDialog.jsx'
import { leftText } from './contestText.js'

export default function VotePanel({ contestId, recipe, loggedIn }) {
  const { data, error, retry } = useLoad(() => getContest(contestId), contestId)
  const [updated, setUpdated] = useState(null)
  const [asking, setAsking] = useState(false)
  const [busy, setBusy] = useState(false)
  const [ended, setEnded] = useState(false)
  const [fail, setFail] = useState('')
  const change = useRef(null)
  const c = updated ?? data
  if (error) return (
    <div className="cm-panel cm-vote-panel">
      <button type="button" className="btn btn-secondary" onClick={retry}>다시 시도</button>
    </div>
  )
  if (c?.status !== 'VOTING') return null

  const left = leftText(c)
  const site = safeHref(recipe.siteUrl)
  const selected = c.myVote === recipe.id
  const back = `/contests/${contestId}`
  const cancel = () => {
    setAsking(false)
    requestAnimationFrame(() => change.current?.focus())
  }
  const save = async () => {
    setAsking(false)
    setBusy(true)
    setFail('')
    try {
      await voteContest(contestId, recipe.id)
      // 다시 읽지 못해도 방금 저장한 표는 그대로 보여 줘요.
      setUpdated({ ...c, myVote: recipe.id, myVoteTitle: recipe.title })
      getContest(contestId).then(setUpdated, () => {})
    } catch (e) {
      if (e.status === 409) setEnded(true)
      else if (e.status !== 401) setFail(e.message)
    } finally {
      setBusy(false)
    }
  }

  if (ended) return (
    <section className="cm-panel cm-vote-panel">
      <p role="alert">투표가 끝났어요. 이번 선택은 저장되지 않았어요.</p>
      <Link className="btn btn-secondary" to={back}>콘테스트 보기</Link>
    </section>
  )

  return (
    <section className="cm-panel cm-vote-panel" aria-label="콘테스트 투표">
      <strong>‘{c.title}’ 투표 중{left && ` · ${left}`}</strong>
      <p role="status">
        {recipe.mine ? '내 작품이라 투표할 수 없어요. 다른 참가작을 해 보고 투표해 주세요.'
          : selected ? '이 작품에 투표했어요. 투표가 끝나기 전까지 다른 작품으로 바꿀 수 있어요.'
          : c.myVote ? (c.myVoteTitle == null ? '전에 투표한 작품은 지금 볼 수 없어요.' : `지금은 ‘${c.myVoteTitle}’에 투표했어요.`)
          : site && '직접 해 보고 마음에 들면 투표해 주세요. 한 사람 1표예요.'}
      </p>
      {!site && <p>사이트 주소가 없는 작품이에요. 아래 내용을 보고 골라 주세요.</p>}
      <div className="cm-vote-actions">
        {!recipe.mine && site && (
          <a className="btn btn-secondary" href={site} target="_blank" rel="noopener noreferrer nofollow">직접 해 보기 ↗</a>
        )}
        {recipe.mine || selected ? (
          <Link className="btn btn-secondary" to={back}>다른 참가작 보기</Link>
        ) : !loggedIn ? (
          <a className="btn btn-primary" href={loginUrl()}>로그인하고 투표하기</a>
        ) : (
          <button type="button" ref={change} className="btn btn-primary" disabled={busy}
            onClick={() => c.myVote ? setAsking(true) : save()}>
            {busy ? '저장하는 중…' : c.myVote ? '이 작품으로 바꾸기' : '이 작품에 투표'}
          </button>
        )}
      </div>
      {fail && <p className="cm-error" role="alert">{fail}</p>}
      {asking && (
        <DraftDialog title="투표 바꾸기" onEscape={cancel}
          message={`${c.myVoteTitle == null ? '전에 고른 작품' : `‘${c.myVoteTitle}’`} 대신 이 작품에 투표할까요?`}
          buttons={[{ label: '취소', onClick: cancel }, { label: '바꾸기', onClick: save, primary: true }]} />
      )}
    </section>
  )
}
