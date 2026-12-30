import { useEffect } from 'react'
import { listContests } from '../../client.js'
import { useLoad } from '../../lib/useLoad.js'
import { blockedReason, openEntryOf, SITE_GUIDE } from './ContestEntry.jsx'
import './contest.css'

/**
 * 올리기 · 고치기 화면의 "콘테스트에 내기". 진행 중인 콘테스트가 있을 때만 보여요.
 * value: 고른 콘테스트 id (안 내면 null). 저장한 다음 syncContest 로 반영해요.
 */
export default function ContestPick({ recipe, value, onChange, disabled }) {
  const { data: contests, error, retry } = useLoad(listContests, 'contests')
  const open = (contests ?? []).filter((c) => c.status === 'OPEN')
  const entered = openEntryOf(recipe)
  // 미리 골라 온 콘테스트가 그 사이 마감됐거나 없는 번호면 원래 회차로 돌려요.
  // (이미 나가 있는 회차는 건드리지 않아요. "내지 않기"가 되면 저장할 때 빼기를 부르니까요)
  const stale = contests && value != null && value !== entered?.id && !open.some((c) => c.id === value)
  useEffect(() => {
    if (stale) onChange(entered?.id ?? null)
  }, [stale, entered?.id, onChange])
  if (error && value != null && value !== entered?.id) {
    // 고른 콘테스트가 있으면 사이트 주소가 꼭 있어야 해서, 목록을 못 받아도 무를 수 있게 해요
    return (
      <div className="cm-contest-pick">
        <p role="alert">콘테스트 목록을 불러오지 못했어요. {error.message}</p>
        <div className="cm-contest-entry-row">
          <button type="button" className="btn btn-secondary btn-sm" disabled={disabled} onClick={retry}>다시 불러오기</button>
          <button type="button" className="btn btn-ghost btn-sm" disabled={disabled} onClick={() => onChange(entered?.id ?? null)}>
            {entered ? '원래 콘테스트로 두기' : '콘테스트에 내지 않기'}
          </button>
        </div>
      </div>
    )
  }
  if (!contests || open.length === 0) return null

  const blocked = !entered && blockedReason(recipe)
  if (blocked) {
    return (
      <div className="cm-contest-pick is-quiet">
        <p>{blocked}</p>
      </div>
    )
  }

  return (
    <div className="cm-contest-pick">
      <label htmlFor="cm-contest-pick">콘테스트에 내기</label>
      <select id="cm-contest-pick" value={value ?? ''} disabled={disabled} onChange={(e) => onChange(e.target.value ? Number(e.target.value) : null)}>
        <option value="">내지 않기</option>
        {open.map((c) => <option key={c.id} value={c.id}>{c.title}</option>)}
      </select>
      {value != null && value !== entered?.id && <p>{SITE_GUIDE}</p>}
      <p>{entered ? '마감 전까지 빼거나 다른 콘테스트로 바꿀 수 있어요.' : '한 콘테스트에 한 사람당 설계도 1개를 낼 수 있어요.'}</p>
    </div>
  )
}
