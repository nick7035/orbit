import { useRef, useState } from 'react'
import CmIcon from '../../components/CmIcon.jsx'
import { importFromTeam, listImportTeams } from '../../client.js'
import { nameOf } from '../../lib/labels.js'
import { fillEmpty } from './aiFill.js'
import { SETUP_KINDS, labelOf } from './form.js'
import { importValues, periodText, workflowOf } from './orbitImport.js'

const toggled = (set, value) => {
  const next = new Set(set)
  if (!next.delete(value)) next.add(value)
  return next
}

/** 처음 고른 상태: 스택 · 걸린 시간은 켜고, 저장소 주소는 공개일 때만, 설정 · 카드는 비워 둬요 */
const firstPicks = (data) => ({
  repo: data.repo?.isPrivate === false,
  stacks: new Set(data.stacks),
  setups: new Set(),
  cards: new Set(),
  useSteps: null,
  period: true,
})

/**
 * 올리기 화면의 "Orbit 팀에서 가져오기". 팀을 고르고 불러온 뒤, 고른 것만 빈 칸에 채워요.
 * onFill(새 글, 알림 문구): RecipeForm 이 글을 바꾸고 "되돌리기"를 띄워요
 */
export default function OrbitImport({ form, onFill, disabled }) {
  const [teams, setTeams] = useState(null)
  const [teamsError, setTeamsError] = useState('')
  const [teamId, setTeamId] = useState('')
  const [milestoneId, setMilestoneId] = useState('')
  const [repoId, setRepoId] = useState('')
  const [loading, setLoading] = useState(false)
  const [data, setData] = useState(null)
  const [picked, setPicked] = useState(null)
  const [error, setError] = useState('')
  const [result, setResult] = useState(null) // { ok, message }
  const asked = useRef(false)
  const turn = useRef(0) // 마지막 요청의 답만 써요

  const team = teams?.find((t) => String(t.teamId) === teamId)

  const loadTeams = async () => {
    asked.current = true
    setTeamsError('')
    try {
      setTeams(await listImportTeams())
    } catch (err) {
      asked.current = false
      setTeamsError(err.message)
    }
  }

  /** 고른 것이 바뀌면 이전 결과와 오고 있는 답을 버려요 */
  const reset = () => {
    turn.current++
    setLoading(false)
    setData(null)
    setError('')
    setResult(null)
  }

  const load = async () => {
    reset()
    const mine = turn.current
    setLoading(true)
    try {
      const next = await importFromTeam({ teamId, milestoneId, repoId })
      if (mine !== turn.current) return
      setData(next)
      setPicked(firstPicks(next))
    } catch (err) {
      if (mine !== turn.current) return
      setError(err.status === 429 ? '너무 자주 불러왔어요. 잠시 뒤에 다시 해 주세요.' : err.message)
    }
    setLoading(false)
  }

  const pick = (changes) => {
    setPicked((p) => ({ ...p, ...changes }))
    setResult(null)
  }

  const fill = () => {
    const values = importValues(data, picked)
    const { form: next, filled, kept } = fillEmpty(form, values)
    if (filled.length === 0) {
      setResult({
        ok: false,
        message: values.setups.length > 0
          ? '고른 설정이 이미 있거나 설정이 30개라 더 넣지 못했어요.'
          : '채울 빈 칸이 없어요. 이미 쓴 칸은 그대로 뒀어요.',
      })
      return
    }
    onFill(next, `Orbit 팀에서 ${filled.length}가지를 채웠어요.`)
    setResult({
      ok: true,
      message: [
        `채운 칸: ${filled.join(', ')}.`,
        kept > 0 && `이미 쓴 ${kept}칸은 그대로 뒀어요.`,
        filled.includes(labelOf('workflow')) && workflowOf(data.cards, picked).note,
        '올리기 전에 꼭 확인해 주세요.',
      ].filter(Boolean).join(' '),
    })
  }

  const chosen = data && picked && ((picked.repo && data.repo) || picked.stacks.size > 0 || picked.setups.size > 0
    || picked.cards.size > 0 || (picked.period && data.period))

  return (
    <details
      className="cm-import"
      onToggle={(e) => {
        if (e.target === e.currentTarget && e.currentTarget.open && !asked.current) loadTeams()
      }}
    >
      <summary className="cm-quick-head">
        <span className="cm-quick-icon" aria-hidden="true"><CmIcon name="users" size={20} /></span>
        <span className="cm-quick-text">
          <span className="cm-quick-title">Orbit 팀에서 가져오기</span>
          <span className="cm-quick-desc">저장소 · 설정 파일 · 끝낸 카드를 읽어 와요</span>
        </span>
        <span className="cm-quick-go" aria-hidden="true">팀 고르기 <CmIcon name="chevronDown" size={14} /></span>
      </summary>

      {!teams && !teamsError && <p className="cm-muted" role="status">팀을 불러오는 중이에요…</p>}
      {teamsError && (
        <div className="cm-import-row">
          <p className="cm-import-result is-bad" role="alert">{teamsError}</p>
          <button type="button" className="btn btn-secondary btn-sm" onClick={loadTeams}>다시 불러오기</button>
        </div>
      )}
      {teams?.length === 0 && <p>아직 Orbit 팀이 없어요. <a href="/app">Orbit 으로 가기</a></p>}

      {teams?.length > 0 && (
        <div className="cm-import-row cm-import-choose">
          <label>
            <span>팀</span>
            <select
              value={teamId}
              onChange={(e) => {
                setTeamId(e.target.value)
                setMilestoneId('')
                setRepoId('')
                reset()
              }}
            >
              <option value="">팀을 골라 주세요</option>
              {teams.map((t) => <option key={t.teamId} value={t.teamId}>{t.name}{t.archived ? ' (보관됨)' : ''}</option>)}
            </select>
          </label>
          {team && (
            <label>
              <span>마일스톤</span>
              <select
                value={milestoneId}
                onChange={(e) => {
                  setMilestoneId(e.target.value)
                  reset()
                }}
              >
                <option value="">팀 전체</option>
                {team.milestones.map((m) => <option key={m.id} value={m.id}>{m.title}</option>)}
              </select>
            </label>
          )}
          {team?.repos.length > 1 && (
            <label>
              <span>저장소</span>
              <select
                value={repoId}
                onChange={(e) => {
                  setRepoId(e.target.value)
                  reset()
                }}
              >
                <option value="">저장소를 골라 주세요</option>
                {team.repos.map((r) => <option key={r.id} value={r.id}>{r.fullName}</option>)}
              </select>
            </label>
          )}
          <button type="button" className="btn btn-secondary btn-sm" disabled={!team || loading} onClick={load}>
            {loading ? '불러오는 중…' : '불러오기'}
          </button>
        </div>
      )}
      {error && <p className="cm-import-result is-bad" role="alert">{error}</p>}

      {data && picked && (
        <>
          <Notice data={data} team={team} />
          {data.partial && <p className="cm-import-note">저장소가 커서 파일 일부만 살펴봤어요.</p>}

          {data.repo && (
            <Part title="저장소">
              <Check checked={picked.repo} onChange={() => pick({ repo: !picked.repo })}>
                주소 넣기 <span className="cm-muted">{data.repo.url}</span>
              </Check>
              {data.repo.isPrivate === true && <p className="cm-import-note">비공개 저장소라 보는 사람은 열 수 없어요.</p>}
              {data.repo.isPrivate == null && <p className="cm-import-note">공개 여부를 확인하지 못했어요.</p>}
            </Part>
          )}

          {data.stacks.length > 0 && (
            <Part title="기술 스택">
              <div className="cm-import-row">
                {data.stacks.map((stack) => (
                  <Check key={stack} checked={picked.stacks.has(stack)} onChange={() => pick({ stacks: toggled(picked.stacks, stack) })}>
                    {stack}
                  </Check>
                ))}
              </div>
            </Part>
          )}

          {data.setups.length > 0 && (
            <Part title="설정 파일">
              {data.repo?.isPrivate !== false && (
                <p className="cm-import-note">비공개 저장소의 파일이에요. 올리면 누구나 볼 수 있어요. 쓰는 중인 글은 이 브라우저에 임시 저장돼요.</p>
              )}
              <ul className="cm-import-list">
                {data.setups.map((setup) => (
                  <li key={setup.path}>
                    {setup.tooLarge ? (
                      <p>{setup.path} <span className="cm-muted">{nameOf(SETUP_KINDS, setup.kind)} · 30,000자가 넘어서 가져올 수 없어요</span></p>
                    ) : (
                      <>
                        <Check checked={picked.setups.has(setup.path)} onChange={() => pick({ setups: toggled(picked.setups, setup.path) })}>
                          {setup.path} <span className="cm-muted">{nameOf(SETUP_KINDS, setup.kind)}</span>
                        </Check>
                        {setup.secrets > 0 && (
                          <p className="cm-import-note is-bad">비밀 키로 보이는 값이 {setup.secrets}개 있어요. 그대로 올리면 막혀요. 붙인 뒤 지워 주세요.</p>
                        )}
                        {setup.secrets === 0 && setup.warnings > 0 && (
                          <p className="cm-import-note">비밀 값일 수도 있는 부분이 {setup.warnings}개 있어요. 올리기 전에 확인해 주세요.</p>
                        )}
                        <details className="cm-import-preview">
                          <summary>미리보기</summary>
                          <pre className="cm-code">{setup.content}</pre>
                        </details>
                      </>
                    )}
                  </li>
                ))}
              </ul>
              {data.moreSetups > 0 && <p className="cm-muted">{data.moreSetups}개 더 있어요.</p>}
            </Part>
          )}

          {data.cards.length > 0 && <Cards cards={data.cards} picked={picked} onPick={pick} />}

          {data.period && (
            <Part title="걸린 시간">
              <Check checked={picked.period} onChange={() => pick({ period: !picked.period })}>{periodText(data.period)}</Check>
            </Part>
          )}

          <div className="cm-import-row">
            <button type="button" className="btn btn-primary btn-sm" disabled={disabled || !chosen} onClick={fill}>빈 칸에 채우기</button>
          </div>
        </>
      )}
      {result && <p className={result.ok ? 'cm-import-result' : 'cm-import-result is-bad'} role="status">{result.message}</p>}
    </details>
  )
}

/** GitHub 에서 읽지 못했을 때의 안내 한 줄 */
function Notice({ data, team }) {
  if (data.github === 'NOT_CONNECTED') {
    return <p className="cm-import-note">GitHub 를 연결하면 설정 파일과 기술 스택도 찾아요. <a href="/me">내 정보</a></p>
  }
  if (data.github === 'NO_REPO') {
    return team?.repos.length > 0
      ? <p className="cm-import-note">저장소를 고르면 설정 파일도 찾아요.</p>
      : <p className="cm-import-note">이 팀에 연결된 저장소가 없어요. <a href={`/teams/${team?.teamId}/settings?tab=repos`}>저장소 연결하기</a></p>
  }
  if (data.github === 'NO_ACCESS') return <p className="cm-import-note">내 GitHub 계정으로 이 저장소를 열 수 없어요.</p>
  if (data.github === 'FAILED') return <p className="cm-import-note">GitHub 에서 읽지 못했어요. 잠시 뒤에 다시 해 주세요.</p>
  return null
}

function Cards({ cards, picked, onPick }) {
  const { text, note, hasSteps, useSteps } = workflowOf(cards, picked)
  const pickCards = (next) => onPick({ cards: next, useSteps: next.size ? picked.useSteps : null })
  return (
    <Part title="끝낸 카드">
      <div className="cm-import-row">
        <button type="button" className="btn btn-ghost btn-sm" onClick={() => pickCards(new Set(cards.map((c) => c.number)))}>모두 고르기</button>
      </div>
      <ul className="cm-import-list cm-import-cards">
        {cards.map((card) => (
          <li key={card.number}>
            <Check checked={picked.cards.has(card.number)} onChange={() => pickCards(toggled(picked.cards, card.number))}>
              <span className="cm-muted">#{card.number}</span> {card.title}
              {card.steps?.length > 0 && <span className="cm-muted"> 체크리스트 {card.steps.length}개</span>}
            </Check>
          </li>
        ))}
      </ul>
      {hasSteps && (
        <div className="cm-import-row">
          <Check checked={useSteps} onChange={() => onPick({ useSteps: !useSteps })}>체크리스트를 작업 순서로 넣기</Check>
        </div>
      )}
      {picked.cards.size > 0 && (
        <>
          <p className="cm-muted">작업 순서에 들어갈 글</p>
          <pre className="cm-code cm-import-workflow">{text}</pre>
          {note && <p className="cm-import-note">{note}</p>}
        </>
      )}
    </Part>
  )
}

const Part = ({ title, children }) => (
  <section className="cm-import-part" aria-label={title}>
    <h3>{title}</h3>
    {children}
  </section>
)

const Check = ({ checked, onChange, children }) => (
  <label className="cm-import-check">
    <input type="checkbox" checked={checked} onChange={onChange} />
    <span>{children}</span>
  </label>
)
