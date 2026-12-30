import { useEffect, useRef, useState } from 'react'
import { get, post, put } from '../../api.js'
import { getLoginUser } from '../../auth.js'
import { formatFull, kstShort } from '../../format.js'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import './vote.css'

/**
 * 채팅 안의 투표 카드.
 * @param vote   서버의 VoteDto
 * @param meId   지금 사용자 id (마감 버튼 표시용)
 * @param myRole 내 팀 역할. 팀 리더(LEADER)는 남이 만든 투표도 마감할 수 있어요 (서버 규칙과 같아요)
 * @param onUpdated(vote) 투표·마감 후 새 집계
 */
export default function VoteCard({ vote, meId, myRole, onUpdated, confirmClose }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const dialog = useAsk()
  const mine = new Set(vote.myOptionIds ?? [])
  // 마감 시각이 되면 화면을 다시 그려 마감으로 바꿔요 (안 그러면 누른 뒤에야 409 오류로 알게 돼요)
  const [, setTick] = useState(0)
  useEffect(() => {
    if (vote.closed || !vote.closesAt) return undefined
    const left = new Date(vote.closesAt).getTime() - Date.now()
    if (!(left > 0)) return undefined
    const id = setTimeout(() => {
      setTick((n) => n + 1)
      setError('')
    }, Math.min(left + 200, 2 ** 31 - 1))
    return () => clearTimeout(id)
  }, [vote.closed, vote.closesAt])
  const closed = vote.closed || (vote.closesAt && new Date(vote.closesAt) <= new Date())
  const closing = useRef(false) // 마감 확인창이 두 번 뜨지 않게
  const isCreator = vote.createdBy && String(vote.createdBy.id) === String(meId)
  const canClose = isCreator || myRole === 'LEADER'

  const choose = async (optionId) => {
    if (closed || busy) return
    const add = !mine.has(optionId)
    let next = add ? [optionId] : [] // 같은 걸 다시 누르면 취소
    setBusy(true)
    setError('')
    try {
      if (vote.multiple) {
        // 다른 기기에서 고른 것이 지워지지 않게, 지금 선택을 다시 받아 누른 것만 더하거나 빼요
        const fresh = await get(`/api/votes/${vote.id}`)
        if (fresh.closed) {
          onUpdated(fresh)
          return
        }
        const chosen = new Set(fresh.myOptionIds ?? [])
        if (add) chosen.add(optionId)
        else chosen.delete(optionId)
        next = [...chosen]
        // 조회하는 사이 다른 탭에서 계정을 바꿨으면 그 계정으로 저장하지 않아요
        if (String(getLoginUser()?.id) !== String(meId)) return
      }
      onUpdated(await put(`/api/votes/${vote.id}/my-choice`, { optionIds: next }))
    } catch (e) {
      setError(e.message)
      // 그사이 마감됐어요. 열린 채로 두지 않게 다시 받아요
      if (e.status === 409) get(`/api/votes/${vote.id}`).then(onUpdated).catch(() => {})
    } finally {
      setBusy(false)
    }
  }

  const close = async () => {
    if (closing.current || busy) return
    closing.current = true
    try {
      const ok = await (confirmClose ?? dialog.confirm)({
        title: '투표를 지금 마감할까요?',
        description: '마감하면 더 이상 투표할 수 없어요.',
        confirmText: '마감하기',
      })
      if (!ok) return
      setBusy(true)
      setError('')
      onUpdated(await post(`/api/votes/${vote.id}/close`))
    } catch (e) {
      setError(e.message)
    } finally {
      closing.current = false
      setBusy(false)
    }
  }

  const max = Math.max(1, ...vote.options.map((o) => o.count))

  return (
    <section className={`vote-card ${closed ? 'is-closed' : ''}`} aria-label={`투표: ${vote.title}`}>
      <header className="vote-head">
        <span className="vote-icon"><Icon name="vote" /></span>
        <div className="vote-title">
          <b>{vote.title}</b>
          <span className="muted num">
            {vote.multiple ? '복수 선택' : '하나만 선택'}
            {vote.anonymous && <> · <Icon name="lock" size={12} /> 익명</>}
            {' · '}{vote.voterCount}명 참여
          </span>
        </div>
        {closed ? <span className="vote-badge">마감</span>
          : vote.closesAt && <span className="vote-badge open" title={formatFull(vote.closesAt)}>{kstShort(vote.closesAt)} 마감</span>}
      </header>

      <ul className="vote-options">
        {vote.options.map((o) => {
          const pct = vote.voterCount ? Math.round((o.count / vote.voterCount) * 100) : 0
          const picked = mine.has(o.id)
          const leading = closed && o.count === max && o.count > 0
          return (
            <li key={o.id}>
              <button type="button" className={`vote-option ${picked ? 'picked' : ''} ${leading ? 'leading' : ''}`}
                onClick={() => choose(o.id)} disabled={closed || busy} aria-pressed={picked}>
                <span className="vote-bar" style={{ width: `${pct}%` }} aria-hidden="true" />
                <span className="vote-mark" aria-hidden="true">{picked && <Icon name="check" size={13} filled />}</span>
                <span className="vote-label">{o.label}</span>
                <span className="vote-count"><b>{o.count}표</b><small>{pct}%</small></span>
              </button>
              {!vote.anonymous && o.voters.length > 0 && (
                <p className="vote-voters">{o.voters.map((u) => u.name).join(', ')}</p>
              )}
            </li>
          )
        })}
      </ul>

      {error && <p className="bad vote-error">{error}</p>}
      <footer className="vote-foot">
        <span className="muted">
          {closed ? '투표가 끝났어요' : mine.size ? '다시 누르면 선택을 바꿀 수 있어요' : '선택지를 눌러 투표해 주세요'}
        </span>
        {!closed && canClose && (
          <button type="button" className="btn btn-ghost" onClick={close} disabled={busy}>마감하기</button>
        )}
      </footer>
      {dialog.node}
    </section>
  )
}
