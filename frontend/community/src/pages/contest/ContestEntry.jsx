import { useState } from 'react'
import { Link } from 'react-router-dom'
import { enterContest, getRecipe, listContests, withdrawContest } from '../../client.js'
import { useLoad } from '../../lib/useLoad.js'
import { dateText } from './contestText.js'
import './contest.css'

export const SITE_GUIDE = '투표하는 사람이 직접 해 볼 수 있게 사이트 주소가 필요해요. Vercel 같은 곳에 올리면 주소가 생겨요.'

/** 진행 중인 콘테스트에 나가 있으면 그 회차 */
export const openEntryOf = (recipe) => (recipe?.contests ?? []).find((c) => c.status === 'OPEN') ?? null

/** 새 회차에 낼 수 없는 이유. 낼 수 있으면 null (진행 중인 회차에 이미 나가 있으면 그건 따로 봐요) */
export function blockedReason(recipe) {
  if (!recipe) return null
  if (recipe.hidden) return '운영자가 숨긴 설계도는 콘테스트에 낼 수 없어요.'
  const list = recipe.contests ?? []
  if (list.some((c) => c.award)) return '상을 받은 설계도는 다시 낼 수 없어요.'
  if (list.some((c) => c.status === 'JUDGING' || c.status === 'VOTING')) return '투표 · 심사 중인 콘테스트에 나가 있어요. 발표가 끝나면 다른 콘테스트에 낼 수 있어요.'
  return null
}

/** 고르기 전 → 고른 뒤. 다른 진행 중 회차로 바꾸면 먼저 빼고 내요 */
export async function syncContest(recipeId, before, after) {
  if ((before ?? null) === (after ?? null)) return
  try {
    if (before) await withdrawContest(recipeId, before)
  } catch (e) {
    return `콘테스트에서 못 뺐어요. ${e.message}`
  }
  if (!after) return
  try {
    await enterContest(recipeId, after)
  } catch (e) {
    if (!before) return `콘테스트에 못 냈어요. ${e.message}`
    try {
      await enterContest(recipeId, before)
      return `새 콘테스트에 못 내서 원래 콘테스트에 그대로 뒀어요. ${e.message}`
    } catch (restore) {
      return `새 콘테스트에 못 냈어요. ${e.message} 원래 콘테스트에도 다시 내지 못했어요. ${restore.message}`
    }
  }
}

/** 레시피 상세 요약 카드의 "콘테스트에 내기 / 빼기" (내 글만). 할 수 있는 게 없으면 아무것도 안 보여요 */
export default function ContestEntry({ recipe, onChanged }) {
  const { data: contests } = useLoad(listContests, 'contests')
  const open = (contests ?? []).filter((c) => c.status === 'OPEN')
  const entered = openEntryOf(recipe)
  const blocked = blockedReason(recipe)
  const [pick, setPick] = useState('')
  const [busy, setBusy] = useState(false)
  const [fail, setFail] = useState('')

  if (!contests) return null
  if (!entered && open.length === 0) return null

  const run = async (action) => {
    setBusy(true)
    setFail('')
    try {
      await action()
      const fresh = await getRecipe(recipe.id)
      onChanged(fresh.contests)
    } catch (e) {
      if (e.status !== 401) setFail(e.message)
    } finally {
      setBusy(false)
    }
  }

  const chosen = pick || String(open[0]?.id ?? '')
  const endsOf = (id) => open.find((c) => c.id === id)?.endsAt

  return (
    <div className="cm-contest-entry">
      <h3>콘테스트</h3>
      {entered ? (
        <>
          <p>
            <Link to={`/contests/${entered.id}`}>{entered.title}</Link>에 냈어요.
            {endsOf(entered.id) && <> {dateText(endsOf(entered.id))} 마감 전까지 뺄 수 있어요.</>}
          </p>
          <div className="cm-contest-entry-row">
            <button type="button" className="cm-toggle is-quiet" disabled={busy} onClick={() => run(() => withdrawContest(recipe.id, entered.id))}>
              {busy ? '빼는 중…' : '콘테스트에서 빼기'}
            </button>
          </div>
        </>
      ) : blocked ? (
        <p>{blocked}</p>
      ) : !recipe.siteUrl?.trim() ? (
        <>
          <p>{SITE_GUIDE}</p>
          <Link className="btn btn-secondary btn-sm" to={`/blueprint/${recipe.id}/edit`}>사이트 주소 넣기</Link>
        </>
      ) : (
        <>
          <p>한 콘테스트에 한 사람당 설계도 1개를 낼 수 있어요.</p>
          <div className="cm-contest-entry-row">
            {open.length > 1 && (
              <select aria-label="낼 콘테스트" value={chosen} disabled={busy} onChange={(e) => setPick(e.target.value)}>
                {open.map((c) => <option key={c.id} value={c.id}>{c.title}</option>)}
              </select>
            )}
            <button type="button" className="cm-toggle" disabled={busy} onClick={() => run(() => enterContest(recipe.id, Number(chosen)))}>
              {busy ? '내는 중…' : open.length > 1 ? '내기' : `${open[0].title}에 내기`}
            </button>
          </div>
        </>
      )}
      {fail && <p className="cm-error" role="alert">{fail}</p>}
    </div>
  )
}
