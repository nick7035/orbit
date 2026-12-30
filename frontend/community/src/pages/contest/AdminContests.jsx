import { useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import {
  adminListContestEntries, adminListContests, closeContest, closeContestVote, createContest, deleteContest,
  setContestAnnounced, setContestAward, updateContest,
} from '../../client.js'
import CmIcon from '../../components/CmIcon.jsx'
import LoadState from '../../components/LoadState.jsx'
import { useLoad } from '../../lib/useLoad.js'
import NotFoundPage from '../NotFoundPage.jsx'
import DateTimeField from './DateTimeField.jsx'
import { periodText, statusName, voteText } from './contestText.js'
import './contest.css'

/** 운영자 화면의 "콘테스트" 탭: 열기 · 고치기 · 마감 · 투표 끝내기 · 상 주기 · 발표 · 지우기 */
export default function AdminContests() {
  const [turn, setTurn] = useState(0)
  const { data: fresh, error, retry } = useLoad(adminListContests, `admin-contests#${turn}`)
  const data = useKept(fresh)
  const reload = () => setTurn((n) => n + 1)
  const [making, setMaking] = useState(false)
  const [said, setSaid] = useState('')

  if (error?.status === 403 || error?.status === 404) return <NotFoundPage />
  if (!data) return <LoadState error={error} retry={retry} />

  const done = (message) => {
    setSaid(message)
    reload()
  }

  return (
    <div className="cm-admin-contests">
      <p className="cm-admin-lead">
        마감 시각이 지나면 자동으로 마감돼요. 마감하면 투표가 시작돼요.
        투표가 끝난 뒤에 참가작에 상을 주고 발표하면 모두에게 수상작이 보여요. 시각은 한국 시간이에요.
      </p>
      <p className="sr-only" role="status">{said}</p>
      {making ? (
        <ContestEditor onCancel={() => setMaking(false)} onSaved={() => { setMaking(false); done('콘테스트를 열었어요.') }} />
      ) : (
        <button type="button" className="btn btn-primary btn-sm cm-admin-new" onClick={() => setMaking(true)}>새 콘테스트 열기</button>
      )}
      {data.length === 0 ? (
        <p className="cm-admin-empty">아직 연 콘테스트가 없어요.</p>
      ) : (
        <ul className="cm-admin-list">
          {data.map((c) => <li key={c.id} className="cm-admin-card"><AdminContest contest={c} onDone={done} /></li>)}
        </ul>
      )}
    </div>
  )
}

function AdminContest({ contest: c, onDone }) {
  const [editing, setEditing] = useState(false)
  const [showEntries, setShowEntries] = useState(c.status === 'JUDGING' || c.status === 'VOTING')
  const [busy, setBusy] = useState(false)
  const [fail, setFail] = useState('')

  const act = async (run, message) => {
    setBusy(true)
    setFail('')
    try {
      await run()
      onDone(message)
    } catch (e) {
      setFail(e.message)
    } finally {
      setBusy(false)
    }
  }

  if (editing) {
    return <ContestEditor contest={c} onCancel={() => setEditing(false)} onSaved={() => { setEditing(false); onDone('고쳤어요.') }} />
  }

  return (
    <>
      <div className="cm-admin-card-head">
        <div>
          <Link to={`/contests/${c.id}`} className="cm-admin-title">{c.title}</Link>
          <p className="cm-muted">{periodText(c)}{c.voteEndsAt && ` · ${voteText(c)}`}</p>
        </div>
        <div className="cm-admin-badges">
          <span className={`cm-contest-status is-${c.status.toLowerCase()}`}>{statusName(c.status)}</span>
          <span className="cm-admin-badge">참가 {c.entryCount}</span>
          {c.voteEndsAt && <span className="cm-admin-badge">{c.voteCount ?? 0}표</span>}
          {c.awardCount > 0 && <span className="cm-admin-badge is-count">상 {c.awardCount}</span>}
        </div>
      </div>
      <div className="cm-admin-actions">
        <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={() => setEditing(true)}>수정</button>
        <button type="button" className="btn btn-secondary btn-sm" disabled={busy} aria-expanded={showEntries} onClick={() => setShowEntries(!showEntries)}>
          {c.status === 'JUDGING' ? '수상작 고르기' : c.status === 'VOTING' ? '투표 현황 보기' : '참가작 보기'}
        </button>
        {c.status === 'VOTING' && (
          <button type="button" className="btn btn-ghost btn-sm" disabled={busy}
            onClick={() => window.confirm(`"${c.title}"의 투표를 지금 끝낼까요? 끝내면 더는 투표할 수 없어요.`) && act(() => closeContestVote(c.id), '투표를 끝냈어요.')}>
            투표 끝내기
          </button>
        )}
        {c.status === 'OPEN' && (
          <button type="button" className="btn btn-ghost btn-sm" disabled={busy}
            onClick={() => window.confirm(`"${c.title}"을(를) 지금 마감할까요? 마감하면 더는 낼 수 없어요.`) && act(() => closeContest(c.id), '마감했어요.')}>
            지금 마감
          </button>
        )}
        {c.status === 'JUDGING' && c.awardCount > 0 && (
          <button type="button" className="btn btn-primary btn-sm" disabled={busy}
            onClick={() => window.confirm('결과를 발표할까요? 모두에게 수상작이 보여요.') && act(() => setContestAnnounced(c.id, true), '발표했어요.')}>
            결과 발표
          </button>
        )}
        {c.status === 'ANNOUNCED' && (
          <button type="button" className="btn btn-ghost btn-sm" disabled={busy}
            onClick={() => window.confirm('발표를 취소할까요? 수상작이 다시 숨어요.') && act(() => setContestAnnounced(c.id, false), '발표를 취소했어요.')}>
            발표 취소
          </button>
        )}
        {c.deletable && (
          <button type="button" className="btn btn-danger btn-sm" disabled={busy}
            onClick={() => window.confirm(`"${c.title}"을(를) 삭제할까요?`) && act(() => deleteContest(c.id), '삭제했어요.')}>
            삭제
          </button>
        )}
        {fail && <span className="is-bad" role="alert">{fail}</span>}
      </div>
      {showEntries && <Entries contest={c} onChanged={(message) => onDone(message ?? '상을 바꿨어요.')} />}
    </>
  )
}

/**
 * 다시 불러오는 동안에도 전에 받은 자료를 그대로 보여 줘요.
 * 비우면 목록이 통째로 다시 그려져서, 다른 칸에 써 두고 저장 안 한 상 이름이 사라져요
 */
function useKept(data) {
  const last = useRef(data)
  if (data !== undefined) last.current = data
  return last.current
}

/** 참가작과 상. 심사 중 · 발표 전에만 상을 붙이고 바꿔요 */
function Entries({ contest: c, onChanged }) {
  const [turn, setTurn] = useState(0)
  const { data: fresh, error, retry } = useLoad(() => adminListContestEntries(c.id), `admin-entries/${c.id}/${c.status}/${c.awardCount}/${turn}`)
  const data = useKept(fresh)
  const [busy, setBusy] = useState(false)
  const [awarding, setAwarding] = useState(false)
  const [fail, setFail] = useState('')
  if (!data) return <LoadState error={error} retry={retry} />
  if (data.length === 0) return <p className="cm-muted">아직 낸 설계도가 없어요.</p>
  // 수상작은 상을 준 순서대로 보여요. 새 상은 지금 있는 상 다음 번호예요
  const nextOrder = Math.min(100, Math.max(0, ...data.map((e) => (e.award ? e.awardOrder ?? 0 : 0))) + 1)
  const judging = c.status === 'JUDGING'
  const voted = c.voteEndsAt
  const changed = (message) => {
    setTurn((n) => n + 1)
    onChanged(message)
  }

  const fillAwards = async () => {
    setBusy(true)
    setFail('')
    try {
      const entries = await adminListContestEntries(c.id)
      const ranked = /^(공동 )?\d+등$/
      const winners = awardPlan(entries)
      if (winners.length === 0) {
        setFail('아직 순위를 정할 표가 없어요.')
        return
      }
      const plan = winners.filter(({ entry }) => !entry.award || ranked.test(entry.award))
      const awards = new Map(plan.map((p) => [p.entry.recipeId, p.award]))
      const remove = entries.filter((e) => ranked.test(e.award) && awards.get(e.recipeId) !== e.award)
      if (!plan.length && !remove.length) {
        setFail('순위에 든 작품에 모두 직접 쓴 상이 있어요.')
        return
      }
      const lines = [
        ...plan.map((p) => `${p.award}: ${p.entry.recipeTitle}`),
        ...remove.filter((e) => !awards.has(e.recipeId)).map((e) => `등수 상을 빼는 작품: ${e.recipeTitle}`),
      ].join('\n')
      if (!window.confirm(`순위대로 이렇게 상을 줄까요? 준 뒤에도 고칠 수 있어요.\n\n${lines}`)) return
      setAwarding(true)
      for (const e of remove) await setContestAward(c.id, e.recipeId, null)
      for (const p of plan) await setContestAward(c.id, p.entry.recipeId, { award: p.award, order: p.order })
      changed('순위대로 상을 줬어요.')
    } catch (err) {
      setFail(err.message)
      changed('')
    } finally {
      setAwarding(false)
      setBusy(false)
    }
  }

  return (
    <>
      {c.status === 'OPEN' && <p className="cm-muted cm-admin-hint">{voted ? '마감하면 투표가 시작돼요. 투표가 끝난 뒤에 상을 줄 수 있어요.' : '마감한 뒤에 상을 줄 수 있어요.'}</p>}
      {c.status === 'VOTING' && <p className="cm-muted cm-admin-hint">투표 중이에요. 순위는 실시간이고, 투표가 끝난 뒤에 상을 줄 수 있어요.</p>}
      {c.status === 'ANNOUNCED' && <p className="cm-muted cm-admin-hint">발표한 뒤에는 상을 바꿀 수 없어요. 바꾸려면 발표를 취소해 주세요.</p>}
      {voted && judging && (
        <div className="cm-admin-actions">
          <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={fillAwards}>
            {awarding ? '상 주는 중…' : busy ? '확인하는 중…' : '순위대로 상 주기'}
          </button>
          <span className="cm-muted cm-admin-hint">
            표를 받은 1 · 2 · 3등에게 상을 줘요. 동점이면 "공동 1등"처럼 같이 줘요.
          </span>
          {fail && <span className="is-bad" role="alert">{fail}</span>}
        </div>
      )}
      <ul className="cm-admin-entries">
        {/* key 에 상을 넣어요: "순위대로 상 주기"로 받은 상이 상 이름 칸에도 바로 보이게 */}
        {data.map((e) => (
          <Entry key={`${e.recipeId}/${e.award ?? ''}`} contest={c} rank={voted && e.wins > 0 ? rankOf(data, e) : null} entry={e} editable={judging}
            nextOrder={nextOrder} onChanged={changed} />
        ))}
      </ul>
    </>
  )
}

/** 표 수로 매긴 순위. 동점은 같은 순위이고, 공동 1위가 둘이면 다음은 3위예요 (숨긴 작품은 0표로 와요) */
function rankOf(entries, entry) {
  const place = entries.filter((e) => e.wins > entry.wins).length + 1
  const tied = entries.filter((e) => e.wins === entry.wins).length > 1
  return { place, name: tied ? `공동 ${place}` : `${place}` }
}

/** 순위대로 줄 상 (3등까지, 동점은 모두). 숨긴 작품과 표가 없는 작품은 빼요 */
function awardPlan(entries) {
  return entries.filter((e) => !e.hidden && e.wins > 0)
    .map((entry) => ({ entry, ...rankOf(entries, entry) }))
    .filter((p) => p.place <= 3)
    .map(({ entry, name }, i) => ({ entry, award: `${name}등`, order: Math.min(100, i + 1) }))
}

function Entry({ contest: c, rank, entry: e, editable, nextOrder, onChanged }) {
  const contestId = c.id
  const [award, setAward] = useState(e.award ?? '')
  const [busy, setBusy] = useState(false)
  const [fail, setFail] = useState('')

  const save = async (value) => {
    setBusy(true)
    setFail('')
    try {
      await setContestAward(contestId, e.recipeId, value)
      if (!value) setAward('')
      onChanged()
    } catch (err) {
      setFail(err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <li>
      <div className="cm-admin-entry-head">
        <Link to={`/blueprint/${e.recipeId}`} className="cm-admin-sub">{e.recipeTitle}</Link>
        <span className="cm-muted"> · {e.author.nickname}</span>
        {e.hidden && <span className="cm-admin-badge is-hidden">숨김</span>}
        {e.editedAfterClose && <span className="cm-admin-badge">마감 뒤 고침</span>}
        {!editable && e.award && <span className="cm-contest-badge is-award"><CmIcon name="trophy" size={14} /> {e.award}</span>}
      </div>
      {c.voteEndsAt && (
        <div className="cm-admin-scores">
          {rank != null && <span className="cm-admin-rank">{rank.name}위</span>}
          <span>{e.wins}표</span>
        </div>
      )}
      {editable && e.hidden && (
        // 숨긴 설계도는 발표해도 수상작에 안 보여서 상을 못 줘요 (서버도 막아요). 숨기기 전에 붙인 상은 뺄 수 있어요
        <div className="cm-admin-award">
          <span className="cm-muted">숨긴 설계도에는 상을 줄 수 없어요. 주려면 먼저 되살려 주세요.</span>
          {e.award && <button type="button" className="btn btn-ghost btn-sm" disabled={busy} onClick={() => save(null)}>상 빼기</button>}
          {fail && <span className="is-bad" role="alert">{fail}</span>}
        </div>
      )}
      {editable && !e.hidden && (
        <form className="cm-admin-award" onSubmit={(ev) => { ev.preventDefault(); save({ award: award.trim(), order: e.awardOrder ?? nextOrder }) }}>
          <input aria-label={`${e.recipeTitle} 상 이름`} placeholder="상 이름 (예: 대상)" maxLength={20} value={award} disabled={busy} onChange={(ev) => setAward(ev.target.value)} />
          <button type="submit" className="btn btn-primary btn-sm" disabled={busy || !award.trim()}>{e.award ? '바꾸기' : '상 주기'}</button>
          {e.award && <button type="button" className="btn btn-ghost btn-sm" disabled={busy} onClick={() => save(null)}>상 빼기</button>}
          {fail && <span className="is-bad" role="alert">{fail}</span>}
        </form>
      )}
    </li>
  )
}

/** ISO → datetime-local 칸의 값 (한국 시간) */
const toLocal = (iso) => (iso ? new Date(iso).toLocaleString('sv-SE', { timeZone: 'Asia/Seoul' }).slice(0, 16).replace(' ', 'T') : '')
/** datetime-local 칸의 값(한국 시간) → ISO */
const fromLocal = (value) => (value ? new Date(`${value}:00+09:00`).toISOString() : null)
/** 지금(한국 시간)을 10분 단위로 올림: 21:53 → 22:00 */
const nowCeil10 = () => toLocal(new Date(Math.ceil(Date.now() / 600_000) * 600_000).toISOString())
/** 한국 시간 값에 n일 더하기 */
const plusDays = (value, n) => toLocal(new Date(Date.parse(`${value}:00+09:00`) + n * 86_400_000).toISOString())
const STEP = 10 / (24 * 60) // 시각 고르기 한 칸(10분)
const MIN_DAYS = 1 // 시작과 마감은 적어도 하루(24시간) 떨어져야 해요 (열자마자 끝나지 않게)
const SUBMIT_DAYS = 7 // 시작을 고르면 마감은 일주일 뒤로 맞춰요 (투표 끝 기본값도 마감 일주일 뒤)

function ContestEditor({ contest, onCancel, onSaved }) {
  const [title, setTitle] = useState(contest?.title ?? '')
  const [description, setDescription] = useState(contest?.description ?? '')
  // 새 콘테스트는 지금(10분 단위 올림)부터 일주일
  const [startsAt, setStartsAt] = useState(() => (contest ? toLocal(contest.startsAt) : nowCeil10()))
  const [endsAt, setEndsAt] = useState(() => (contest ? toLocal(contest.endsAt) : plusDays(nowCeil10(), SUBMIT_DAYS)))
  // 투표 끝은 비어 있으면 마감 일주일 뒤로 채워 둬요
  const [voteEndsAt, setVoteEndsAt] = useState(() => toLocal(contest?.voteEndsAt) || plusDays(endsAt, SUBMIT_DAYS))
  const [busy, setBusy] = useState(false)
  const [fail, setFail] = useState('')
  const started = contest && contest.status !== 'UPCOMING'
  const ended = contest && (contest.status === 'VOTING' || contest.status === 'JUDGING' || contest.status === 'ANNOUNCED')
  const voteEnded = contest && (contest.status === 'JUDGING' || contest.status === 'ANNOUNCED')
  const [startMin] = useState(nowCeil10) // 시작은 지난 시각을 못 골라요

  // 마감이 움직였는데 투표 끝이 그보다 앞이거나 같으면 투표 끝도 마감 일주일 뒤로 밀어요
  const changeEnd = (v) => {
    setEndsAt(v)
    if (!voteEnded && voteEndsAt <= v) setVoteEndsAt(plusDays(v, SUBMIT_DAYS))
  }
  const changeStart = (v) => {
    setStartsAt(v)
    if (!ended) changeEnd(plusDays(v, SUBMIT_DAYS))
  }

  const submit = async (e) => {
    e.preventDefault()
    if (!started && Date.parse(fromLocal(startsAt)) < Date.now()) {
      setFail('제출 시작이 이미 지났어요. 시작 시각을 다시 골라 주세요.')
      return
    }
    if (!ended && endsAt < plusDays(startsAt, MIN_DAYS)) {
      setFail('마감은 시작보다 적어도 하루 뒤여야 해요.')
      return
    }
    if (!voteEnded && (!contest || contest.voteEndsAt) && voteEndsAt <= endsAt) {
      setFail('투표는 마감보다 뒤에 끝나야 해요.')
      return
    }
    setBusy(true)
    setFail('')
    // 바꿀 수 없는 시각은 서버가 준 값 그대로 보내요 (분 아래가 잘리지 않게)
    const form = {
      title, description,
      startsAt: started ? contest.startsAt : fromLocal(startsAt),
      endsAt: ended ? contest.endsAt : fromLocal(endsAt),
      voteEndsAt: voteEnded || (contest && !contest.voteEndsAt) ? contest.voteEndsAt : fromLocal(voteEndsAt),
    }
    try {
      await (contest ? updateContest(contest.id, form) : createContest(form))
      onSaved()
    } catch (err) {
      setFail(err.fields?.map((f) => f.reason).join(' · ') || err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <form className="cm-admin-card cm-contest-editor" onSubmit={submit}>
      <h3>{contest ? '콘테스트 수정' : '새 콘테스트'}</h3>
      <label>
        <span>주제 (제목)</span>
        <input required maxLength={80} value={title} disabled={busy} placeholder="예: 12월 · AI티 안 나는 UI" onChange={(e) => setTitle(e.target.value)} />
      </label>
      <label>
        <span>설명</span>
        <textarea rows={4} maxLength={2000} value={description} disabled={busy} placeholder="주제 설명, 참가 방법, 상 안내" onChange={(e) => setDescription(e.target.value)} />
      </label>
      <div className="cm-contest-editor-times">
        <div className="cm-dt-field">
          <span id="cm-contest-starts">제출 시작</span>
          <DateTimeField labelId="cm-contest-starts" value={startsAt} min={started ? null : startMin} disabled={busy || started} onChange={changeStart} />
        </div>
        <div className="cm-dt-field">
          <span id="cm-contest-ends">마감 <small>시작을 고르면 일주일 뒤로 맞춰져요 · 시작보다 하루 이상 뒤</small></span>
          <DateTimeField labelId="cm-contest-ends" value={endsAt} min={startsAt ? plusDays(startsAt, MIN_DAYS) : null} disabled={busy || ended} onChange={changeEnd} />
        </div>
      </div>
      {started && !ended && <p className="cm-muted cm-admin-hint">이미 시작해서 시작 시각은 바꿀 수 없어요. 마감은 미룰 수 있어요.</p>}
      {ended && <p className="cm-muted cm-admin-hint">마감한 콘테스트는 제목 · 설명{contest.status === 'VOTING' && '과 투표 끝 시각'}만 고칠 수 있어요.</p>}
      {(!contest || contest.voteEndsAt) && (
        <div className="cm-contest-editor-times">
          <div className="cm-dt-field">
            <span id="cm-contest-vote-ends">투표 끝 (마감 뒤)</span>
            <DateTimeField labelId="cm-contest-vote-ends" value={voteEndsAt} min={endsAt ? plusDays(endsAt, STEP) : null} disabled={busy || voteEnded} onChange={setVoteEndsAt} />
          </div>
        </div>
      )}
      <div className="cm-admin-actions">
        <button type="submit" className="btn btn-primary btn-sm" disabled={busy}>{busy ? '저장하는 중…' : contest ? '저장' : '열기'}</button>
        <button type="button" className="btn btn-ghost btn-sm" disabled={busy} onClick={onCancel}>취소</button>
        {fail && <span className="is-bad" role="alert">{fail}</span>}
      </div>
    </form>
  )
}
