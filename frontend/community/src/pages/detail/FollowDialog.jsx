import { useEffect, useRef, useState } from 'react'
import { followRecipe, getFollowPreview } from '../../client.js'
import { boardHref } from '../../lib/links.js'
import LaunchButton from '../../components/LaunchButton.jsx'
import StartWithAi, { canStartInApp } from './StartWithAi.jsx'

/** 12/17 처럼 */
const day = (iso) => {
  const [, m, d] = iso.split('-')
  return `${Number(m)}/${Number(d)}`
}

function latest(cards, files) {
  if (!cards) return files
  return files && files.date > cards.date ? files : cards
}

function when(item) {
  return `${item.mine ? '' : '팀원이 '}${day(item.date)}에`
}

const SKIP_REASONS = {
  REVIEW: '운영자가 공개하지 않은 설정',
  SECRET: '비밀 키로 보이는 값이 있어요',
  HIDDEN: '보이지 않는 글자가 있어요',
}

/**
 * 발사 창: 생길 할 일 카드와 클라우드 파일을 미리 보고(따로 켜고 꺼요), 넣을 곳(개인 공간 · 내가 팀장 · 관리자인 팀)을 골라 발사해요.
 * 성공하면 onDone(결과, 개인 공간을 골랐는지, 창이 닫혔는지)을 부르고 창 안에서 완료 단계(AI 로 시작)를 보여 줘요.
 * 창이 이미 닫혔으면 알림은 상세 화면이 띄워요.
 * 발사 중 · 앱이 여는 중에는 창을 닫거나 고른 것을 바꿀 수 없어요. 그래도 창이 닫혔다면 실패를 onFail 로 알려요.
 */
export default function FollowDialog({ recipeId, onDone, onFail, onClose }) {
  const dialog = useRef(null)
  const [preview, setPreview] = useState(null)
  const [loadError, setLoadError] = useState('')
  const [target, setTarget] = useState('personal') // 'personal' | 팀 id
  const [error, setError] = useState('')
  const [wantCards, setWantCards] = useState(true)
  const [wantFiles, setWantFiles] = useState(true)
  const [busy, setBusy] = useState(false)
  const [refreshing, setRefreshing] = useState(false)
  const [starting, setStarting] = useState(false) // 앱이 AI 를 여는 중
  const [finished, setFinished] = useState(null) // 발사 성공: { result, toPersonal }
  const locked = busy || refreshing || starting
  const mounted = useRef(true)
  const heading = useRef(null)

  // 누른 단추가 사라지니 완료 제목으로 옮겨서 읽어 줘요
  useEffect(() => {
    if (finished) heading.current?.focus()
  }, [finished])

  useEffect(() => {
    mounted.current = true
    const el = dialog.current
    if (!el.open) el.showModal()
    return () => { mounted.current = false }
  }, [])

  useEffect(() => {
    let alive = true
    getFollowPreview(recipeId)
      .then((data) => alive && setPreview(data))
      .catch((e) => alive && e.status !== 401 && setLoadError(e.message))
    return () => { alive = false }
  }, [recipeId])

  const existing = new Map(preview?.existing?.map((entry) => [entry.teamId, entry]))
  const personal = existing.get(preview?.personal?.teamId)
  const teamId = target === 'personal' ? preview?.personal?.teamId : target
  const current = existing.get(teamId)
  const cardMatch = wantCards && current?.cards
  const fileMatch = wantFiles && current?.files
  const match = latest(cardMatch, fileMatch)
  // 하나만 남아 있으면(폴더를 지웠거나 하나만 넣은 때) 무엇이 겹치는지 알려 줘요. 번호는 같은 이름이 있을 때만 붙어요
  const againText = cardMatch && wantFiles && !current.files
    ? '할 일 카드만 남아 있어요. 다시 넣으면 카드가 하나 더 생기고 파일은 새로 들어가요. 파일만 필요하면 아래에서 할 일 카드를 꺼 주세요.'
    : fileMatch && wantCards && !current.cards
      ? '클라우드 파일만 남아 있어요. 다시 넣으면 폴더가 하나 더 생기고 카드는 새로 들어가요. 카드만 필요하면 아래에서 파일을 꺼 주세요.'
      : '다시 넣으면 기존 것은 그대로 두고 하나 더 만들어요. 같은 이름이 있으면 뒤에 (2)처럼 번호가 붙어요.'
  // Orbit 화면은 새 창으로 열어서 보던 설계도가 그대로 남아요
  const openOrbit = (href) => window.open(href, '_blank', 'noopener')
  const openFiles = () => openOrbit(`/teams/${teamId}/cloud?folder=${fileMatch.folderId}`)
  const openExisting = () => cardMatch
    ? openOrbit(boardHref(teamId, cardMatch.milestoneId, cardMatch.taskId))
    : openFiles()

  const launch = () => {
    setError('')
    return followRecipe(recipeId, target === 'personal' ? null : target, {
      cards: wantCards, files: wantFiles, after: match ? current.lastId : undefined,
    })
  }

  const done = (result) => {
    const closed = !mounted.current || !dialog.current?.open
    const toPersonal = target === 'personal'
    onDone(result, toPersonal, closed)
    if (!closed) setFinished({ result, toPersonal })
  }

  const fail = async (e) => {
    if (e.status === 401) return // needLogin 이 로그인 화면으로 보내요
    // 브라우저는 Esc 를 연달아 누르면 막아도 닫을 수 있어요. 창이 없으면 상세 화면이 알려요
    if (!mounted.current || !dialog.current?.open) {
      onFail?.(e)
      return
    }
    setError(e.message)
    if (e.status === 429) setPreview((cur) => cur && { ...cur, remainingToday: 0 })
    if (e.status !== 409) return
    setRefreshing(true)
    try {
      const next = await getFollowPreview(recipeId)
      if (!mounted.current || !dialog.current?.open) return
      setPreview(next)
      if (!next.teams.some((t) => t.teamId === target)) setTarget('personal')
    } catch (err) {
      if (err.status !== 401 && mounted.current && dialog.current?.open) setError(err.message)
    } finally {
      if (mounted.current) setRefreshing(false)
    }
  }

  const items = preview?.card?.items ?? []
  const files = preview?.files ?? []
  const skipped = preview?.skippedSetups ?? []
  const cautions = files.some((f) => f.caution)
  const nothing = !wantCards && !wantFiles
  const app = canStartInApp()
  // 이미 넣은 설계도는 다시 발사하지 않고도 시작할 수 있어요 (체크 상태와 상관없이 넣은 기록으로)
  const startable = current && (app || current.files)

  const frame = {
    ref: dialog, className: 'cm-follow', 'aria-labelledby': 'cm-follow-title', onClose,
    onCancel: (e) => (busy || starting) && e.preventDefault(),
  }

  if (finished) {
    const { result, toPersonal } = finished
    return (
      <dialog {...frame}>
        <h2 id="cm-follow-title" ref={heading} tabIndex={-1}>
          설계도가 {toPersonal ? '「개인 공간」' : `「${result.teamName}」`}에 들어갔어요
        </h2>
        {(app || result.folderId != null) && <p>이제 AI 와 만들어 볼까요?</p>}
        <StartWithAi recipeId={recipeId} folderId={result.folderId} folderName={preview.folderName} onStarting={setStarting} />
        <div className="cm-follow-foot">
          <div className="cm-follow-buttons">
            {result.milestoneId != null && (
              <a className="btn btn-secondary" href={boardHref(result.teamId, result.milestoneId, result.taskId)} target="_blank" rel="noopener">보드 열기</a>
            )}
            {result.folderId != null && (
              <a className="btn btn-secondary" href={`/teams/${result.teamId}/cloud?folder=${result.folderId}`} target="_blank" rel="noopener">파일 보기</a>
            )}
            <button type="button" className="btn btn-secondary" disabled={starting} onClick={() => dialog.current.close()}>닫기</button>
          </div>
        </div>
      </dialog>
    )
  }

  return (
    <dialog {...frame} onChange={() => setError('')}>
      <h2 id="cm-follow-title">내 Orbit 으로 발사</h2>
      <p>설계도의 작업 순서는 할 일 카드 한 장의 체크리스트로, 프롬프트와 설정은 클라우드 파일로 들어가요.</p>

      {!preview && !loadError && <p className="cm-follow-wait" role="status">불러오는 중…</p>}
      {loadError && <p className="cm-follow-error" role="alert">{loadError}</p>}

      {preview && (
        <>
          {/* 아래로 내리지 않아도 알 수 있게 맨 위에 보여요 */}
          {(match || startable) && (
            <div className="cm-follow-existing">
              <div role="status">
                <strong>{when(match || latest(current.cards, current.files))} 이미 넣은 설계도예요</strong>
                {match && <p>{againText}</p>}
              </div>
              {cardMatch && fileMatch && (
                <button type="button" className="btn btn-secondary btn-sm" disabled={locked} onClick={openFiles}>파일 보기</button>
              )}
              {startable && (
                <StartWithAi key={`${teamId}-${current.files?.folderId}`} recipeId={recipeId} folderId={current.files?.folderId}
                  folderName={preview.folderName} locked={busy || refreshing} onStarting={setStarting} />
              )}
            </div>
          )}

          <section className={`cm-follow-block${wantCards ? '' : ' is-off'}`} aria-labelledby="cm-follow-cards">
            <h3>
              <label className="cm-follow-check">
                <input type="checkbox" checked={wantCards} disabled={locked} onChange={(e) => setWantCards(e.target.checked)} />
                <span id="cm-follow-cards" className="cm-follow-title">
                  할 일 카드 1장이 생겨요
                  <span className="cm-follow-period">
                    {preview.period.days}일 · {day(preview.period.from)} ~ {day(preview.period.to)}
                  </span>
                </span>
              </label>
            </h3>
            {preview.card && (
              <p className="cm-follow-hint">
                「{preview.card.title}」{items.length > 0 && ` · 체크리스트 ${items.length}개`}
              </p>
            )}
            {items.length > 0 && (
              <ol className="cm-follow-cards">
                {items.map((item, i) => (
                  <li key={i} className={preview.card.setupItem && i === items.length - 1 ? 'is-setup' : undefined}>{item}</li>
                ))}
              </ol>
            )}
          </section>

          <section className={`cm-follow-block${wantFiles ? '' : ' is-off'}`} aria-labelledby="cm-follow-files">
            <h3>
              <label className="cm-follow-check">
                <input type="checkbox" checked={wantFiles} disabled={locked} onChange={(e) => setWantFiles(e.target.checked)} />
                <span id="cm-follow-files" className="cm-follow-title">파일 {files.length}개를 클라우드에 넣어요</span>
              </label>
            </h3>
            <p className="cm-follow-hint">위치: Launchpad 설계도 / {preview.folderName}</p>
            <ul className="cm-follow-cards cm-follow-files">
              {files.map((f) => (
                <li key={f.name} className={f.caution ? 'is-caution' : undefined}>
                  {f.name}{f.caution && <span className="cm-follow-badge">주의</span>}
                </li>
              ))}
            </ul>
            {cautions && (
              <p className="cm-follow-hint cm-follow-caution">AI 가 그대로 따르는 파일이에요. 쓰기 전에 먼저 읽어 보세요.</p>
            )}
            {(skipped.length > 0 || preview.skippedPrompts > 0) && (
              <div className="cm-follow-skipped">
                <p className="cm-follow-hint">넣지 못하는 것</p>
                <ul>
                  {skipped.map((s, i) => (
                    <li key={i}>{s.name} <small>{SKIP_REASONS[s.reason] ?? SKIP_REASONS.REVIEW}</small></li>
                  ))}
                  {preview.skippedPrompts > 0 && (
                    <li>프롬프트 {preview.skippedPrompts}개 <small>비밀 키로 보이는 값이나 보이지 않는 글자가 있어요</small></li>
                  )}
                </ul>
              </div>
            )}
          </section>

          <fieldset className="cm-follow-block">
            <legend>넣을 곳</legend>
            <label className="cm-follow-option">
              <input type="radio" name="cm-follow-target" disabled={locked} checked={target === 'personal'} onChange={() => setTarget('personal')} />
              <span>
                <strong>{preview.personal?.name ?? '개인 공간'}</strong>
                <small>
                  {preview.personal ? '나만 보는 공간' : '처음이라 개인 공간이 새로 생겨요'}
                  {personal && ` · ${when(latest(personal.cards, personal.files))} 넣었어요`}
                </small>
              </span>
            </label>
            {preview.teams.map((t) => {
              const entry = existing.get(t.teamId)
              const last = latest(entry?.cards, entry?.files)
              return (
                <label key={t.teamId} className="cm-follow-option">
                  <input type="radio" name="cm-follow-target" disabled={locked} checked={target === t.teamId} onChange={() => setTarget(t.teamId)} />
                  <span>
                    <strong>{t.name}</strong>
                    {last && <small>{when(last)} 넣었어요</small>}
                  </span>
                </label>
              )
            })}
            <p className="cm-follow-hint">내 팀은 팀장 · 관리자인 팀만 보여요.</p>
          </fieldset>
        </>
      )}

      {/* 이유가 스크롤 밖에 가려지지 않게 단추 바로 위에 보여요 */}
      <div className="cm-follow-foot">
        {error && <p className="cm-follow-error" role="alert">{error}</p>}
        <div className="cm-follow-buttons">
          <button type="button" className="btn btn-secondary" disabled={busy || starting} onClick={() => dialog.current.close()}>닫기</button>
          {/* 눌러도 안 되는 버튼은 두지 않아요. 횟수를 다 써도 넣은 것은 열 수 있어요. */}
          {preview && preview.remainingToday > 0 && !nothing && (
            <LaunchButton label={match ? '그래도 또 넣기' : '발사'} secondary={!!match} disabled={refreshing || starting}
              onLaunch={launch} onDone={done} onError={fail} onBusyChange={setBusy} />
          )}
          {/* 앱에서는 "Claude Code 로 시작"이 주 단추예요 */}
          {match && (
            <button type="button" className={`btn ${app ? 'btn-secondary' : 'btn-primary'}`} disabled={locked} onClick={openExisting}>넣은 것 열기</button>
          )}
          {preview && nothing && (
            <p className="cm-follow-hint cm-follow-pick" role="status">카드나 파일을 골라 주세요</p>
          )}
        </div>
        {preview && (
          <p className="cm-follow-left">
            {preview.remainingToday > 0 ? `오늘 ${preview.remainingToday}번 더 발사할 수 있어요` : '발사는 하루 5번까지예요. 내일 다시 해 주세요'}
          </p>
        )}
      </div>
    </dialog>
  )
}
