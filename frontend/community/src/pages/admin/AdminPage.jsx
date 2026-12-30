import { useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import {
  dismissCommentReports, dismissRecipeReports, dismissResultReports, listReports, listSetupReviews, reviewSetup,
  setCommentHidden, setRecipeHidden, setResultHidden, setupOpinion,
} from '../../client.js'
import { useLoginUser } from '../../../../src/auth.js'
import { getMe } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import { useLoad } from '../../lib/useLoad.js'
import { nameOf, REPORT_REASONS } from '../../lib/labels.js'
import { safeHref } from '../../lib/links.js'
import { kindName } from '../edit/SetupField.jsx'
import NotFoundPage from '../NotFoundPage.jsx'
import AdminContests from '../contest/AdminContests.jsx'
import './admin.css'

const TABS = [
  ['open', '새 신고'],
  ['done', '처리한 신고'],
  ['review', '공개 확인'],
  ['contest', '콘테스트'],
]

/**
 * 운영자 화면: 레시피 · 질문 신고 목록과 숨기기 · 되살리기 · 넘기기, MCP · 스킬 · 플러그인 · 규칙 파일 · 서브에이전트 설정 칸 확인.
 * 운영자인지는 서버가 정해요(서버 설정의 운영자 이메일). GET /me 의 admin 이 false 면 화면 전체가 없는 화면이에요.
 * 목록 API 가 403 을 줘도(그 사이 운영자에서 빠짐) 없는 화면으로 보여요.
 */
export default function AdminPage() {
  const [params, setParams] = useSearchParams()
  const tab = TABS.some(([key]) => key === params.get('tab')) ? params.get('tab') : 'open'
  // 다른 탭에서 계정이 바뀌면 앞 운영자가 보던 신고 · 표 수가 남지 않게 처음부터 다시 물어요
  const user = useLoginUser()
  const { data: me, error, retry } = useLoad(getMe, `me/${user?.id}`)

  // 운영자가 아니면 제목 · 탭도 없이 없는 화면이에요 (GET /me 의 admin)
  if (error) return <LoadState error={error} retry={retry} />
  if (!me) return <LoadState />
  if (!me.admin) return <NotFoundPage />

  return (
    <div className="cm-admin">
      <header className="cm-admin-head">
        <h1>운영자 화면</h1>
        <p className="cm-muted">숨긴 글은 쓴 사람과 운영자만 볼 수 있어요. 숨겨도 지워지지 않아서 언제든 되살릴 수 있어요.</p>
      </header>
      <div className="cm-admin-tabs" role="tablist" aria-label="운영자 화면">
        {TABS.map(([key, name]) => (
          <button
            key={key}
            type="button"
            role="tab"
            id={`cm-admin-tab-${key}`}
            aria-selected={tab === key}
            aria-controls="cm-admin-panel"
            className={tab === key ? 'is-on' : undefined}
            onClick={() => setParams(key === 'open' ? {} : { tab: key }, { replace: true })}
          >
            {name}
          </button>
        ))}
      </div>
      <section id="cm-admin-panel" role="tabpanel" aria-labelledby={`cm-admin-tab-${tab}`}>
        {tab === 'review' ? <Reviews key="review" /> : tab === 'contest' ? <AdminContests /> : <Reports key={tab} state={tab} />}
      </section>
    </div>
  )
}

const PAGE_SIZE = 24 // 서버 PAGE_SIZE 와 같아야 해요

/** 쪽으로 나눠 불러와요. "더 보기"를 누르면 뒤에 붙여요 */
function usePages(load, { keyOf, isGone }) {
  const [pages, setPages] = useState({ items: [], hasNext: false })
  const [error, setError] = useState(null)
  const [busy, setBusy] = useState(true)
  const request = useRef(null)

  const more = async () => {
    if (request.current) return
    const turn = Symbol()
    request.current = turn
    setBusy(true)
    setError(null)
    try {
      // 처리한 줄은 서버에서 빠져서 뒤의 줄이 앞으로 당겨져요
      const before = new Map(pages.items.map((i) => [keyOf(i), i]))
      const remaining = pages.items.filter((i) => !isGone(i)).length
      const start = Math.floor(remaining / PAGE_SIZE)
      const added = new Map()
      const replaced = new Map()
      let hasNext = true
      for (let page = start; page < start + 5 && hasNext && !added.size; page++) {
        const result = await load(page)
        if (request.current !== turn) return
        hasNext = result.hasNext
        for (const item of result.items) {
          const key = keyOf(item)
          if (!before.has(key)) added.set(key, item)
          else if (isGone(before.get(key))) replaced.set(key, item)
        }
      }
      setPages((p) => {
        // 다시 신고된 줄은 제자리에서 바꾸되, 기다리는 동안 처리한 줄은 지켜요
        const items = p.items.map((i) => {
          const key = keyOf(i)
          return before.get(key) === i && replaced.has(key) ? replaced.get(key) : i
        })
        return { items: [...items, ...added.values()], hasNext }
      })
    } catch (err) {
      if (request.current === turn) setError(err)
    } finally {
      if (request.current === turn) {
        request.current = null
        setBusy(false)
      }
    }
  }

  const [turn, setTurn] = useState(0)
  useEffect(() => {
    more()
    return () => { request.current = null }
  }, [turn])

  /** 처음부터 다시 받아요 */
  const reload = () => {
    request.current = null
    setPages({ items: [], hasNext: false })
    setBusy(true) // 받기 전에 "없어요"가 스치지 않게
    setTurn((n) => n + 1)
  }

  /** 한 줄만 바꿔요 */
  const patch = (match, fields) => setPages((p) => ({ ...p, items: p.items.map((i) => (match(i) ? { ...i, ...fields } : i)) }))
  return { ...pages, error, busy, more, retry: more, reload, patch }
}

/** 처음 불러올 때 운영자가 아니면(404 · 403) 없는 화면 */
function Gate({ list, empty, children }) {
  if (list.error && list.items.length === 0) {
    if (list.error.status === 404 || list.error.status === 403) return <NotFoundPage />
    return <LoadState error={list.error} retry={list.retry} />
  }
  if (list.busy && list.items.length === 0) return <LoadState />
  if (list.items.length === 0) return <p className="cm-admin-empty">{empty}</p>
  return (
    <>
      {children}
      {list.error && <p className="error-banner" role="alert">더 불러오지 못했어요. {list.error.message}</p>}
      {(list.hasNext || list.error) && (
        <button type="button" className="btn btn-surface cm-admin-more" disabled={list.busy} onClick={list.error ? list.retry : list.more}>
          {list.busy ? '불러오는 중…' : list.error ? '다시 시도' : '더 보기'}
        </button>
      )}
    </>
  )
}

const when = (iso) => new Date(iso).toLocaleString('ko-KR', { month: 'long', day: 'numeric', hour: 'numeric', minute: '2-digit' })

/** 누르는 동안 그 줄의 버튼만 막고, 실패하면 그 줄에 알려요. busy: 처리 중인 줄의 이름들 */
function useAct() {
  const [busy, setBusy] = useState(() => new Set())
  const running = useRef(new Set())
  const [failed, setFailed] = useState({})
  const act = async (id, run) => {
    if (running.current.has(id)) return
    running.current.add(id)
    setBusy(new Set(running.current))
    setFailed((f) => ({ ...f, [id]: null }))
    try {
      await run()
    } catch (err) {
      setFailed((f) => ({ ...f, [id]: err.message }))
    } finally {
      running.current.delete(id)
      setBusy(new Set(running.current))
    }
  }
  return { busy, failed, act }
}

/*
 * 신고 대상 종류마다 다른 것. 종류는 type 으로만 가려요
 * (결과물 신고도 commentId 가 null 이라, "COMMENT 가 아니면 설계도"로 보면 결과물이 설계도로 보여요)
 */
const TARGETS = {
  RECIPE: { label: '설계도', key: (t) => `r${t.recipeId}`, what: (t) => `"${t.recipeTitle}"`, setHidden: (t, on) => setRecipeHidden(t.recipeId, on), dismiss: (t) => dismissRecipeReports(t.recipeId) },
  COMMENT: { label: '질문 · 답글', key: (t) => `c${t.commentId}`, what: () => '질문', setHidden: (t, on) => setCommentHidden(t.commentId, on), dismiss: (t) => dismissCommentReports(t.commentId) },
  RESULT: { label: '결과물', key: (t) => `x${t.resultId}`, what: () => '결과물', setHidden: (t, on) => setResultHidden(t.resultId, on), dismiss: (t) => dismissResultReports(t.resultId) },
}
const targetOf = (t) => TARGETS[t.type] ?? TARGETS.RECIPE
const keyOf = (t) => targetOf(t).key(t)

/** 신고 목록. 설계도 · 질문(답글) · 결과물이 같이 와요. 같은 대상의 신고는 한 칸으로 묶여 있어요 */
function Reports({ state }) {
  const list = usePages((page) => listReports({ status: state === 'done' ? 'closed' : 'open', page }), {
    keyOf, isGone: (i) => state === 'open' && !!i.gone,
  })
  const { busy, failed, act } = useAct()
  const [said, setSaid] = useState('')
  const what = (t) => targetOf(t).what(t)

  const hide = (t, on) => act(keyOf(t), async () => {
    await targetOf(t).setHidden(t, on)
    // 숨기면 처리한 것으로 두고, 되살리면 숨기기 전 상태(넘기기 전이면 다시 넘길 수 있게)로 돌려요
    list.patch((i) => keyOf(i) === keyOf(t), on
      ? { hidden: true, done: true, doneBefore: !!t.done, gone: state === 'open' }
      : { hidden: false, done: t.doneBefore ?? t.done, doneBefore: undefined })
    setSaid(`${what(t)} ${on ? '숨겼어요' : '되살렸어요'}.`)
  })
  const dismiss = (t) => act(keyOf(t), async () => {
    await targetOf(t).dismiss(t)
    list.patch((i) => keyOf(i) === keyOf(t), { done: true, gone: state === 'open' })
    setSaid(`${what(t)} 신고를 넘겼어요. 글은 그대로 보여요.`)
  })

  return (
    <Gate list={list} empty={state === 'open' ? '새 신고가 없어요.' : '처리한 신고가 없어요.'}>
      <p className="sr-only" role="status">{said}</p>
      <ul className="cm-admin-list">
        {list.items.map((t) => {
          const key = keyOf(t)
          const open = state === 'open' && !t.done
          return (
            <li key={key} className="cm-admin-card">
              <div className="cm-admin-card-head">
                <div>
                  <span className="cm-admin-type">{targetOf(t).label}</span>
                  <Link to={`/blueprint/${t.recipeId}`} className={t.type === 'RECIPE' ? 'cm-admin-title' : 'cm-admin-sub'}>{t.recipeTitle}</Link>
                  {t.type === 'COMMENT' && (
                    <blockquote className={t.deleted ? 'cm-admin-quote cm-muted' : 'cm-admin-quote'}>
                      {t.deleted ? '쓴 사람이 지운 질문이에요' : t.commentBody}
                    </blockquote>
                  )}
                  {t.type === 'RESULT' && (
                    <blockquote className={t.deleted ? 'cm-admin-quote cm-muted' : 'cm-admin-quote'}>
                      {t.deleted ? '쓴 사람이 지운 결과물이에요' : (
                        <>
                          {t.resultNote}
                          {safeHref(t.resultUrl) && (
                            <>
                              <br />
                              <a href={safeHref(t.resultUrl)} target="_blank" rel="noopener noreferrer nofollow" className="cm-admin-url">{t.resultUrl}</a>
                            </>
                          )}
                        </>
                      )}
                    </blockquote>
                  )}
                  {t.resultTags?.length > 0 && <p className="cm-muted">도구 · 모델: {t.resultTags.join(', ')}</p>}
                  {t.resultImages?.length > 0 && (
                    <ul className="cm-admin-photos" aria-label="결과물 사진">
                      {t.resultImages.map((img, i) => (
                        <li key={img.token}>
                          <a href={img.url} target="_blank" rel="noopener noreferrer"><img src={img.url} alt={`결과물 사진 ${i + 1}`} loading="lazy" /></a>
                        </li>
                      ))}
                    </ul>
                  )}
                  <p className="cm-muted">{t.author.nickname} · 마지막 신고 {when(t.lastReportedAt)}</p>
                </div>
                <div className="cm-admin-badges">
                  {t.hidden && <span className="cm-admin-badge is-hidden">숨김</span>}
                  {state === 'open' && t.done && !t.hidden && <span className="cm-admin-badge">처리함</span>}
                  <span className="cm-admin-badge is-count">신고 {t.reportCount}번</span>
                </div>
              </div>
              <ul className="cm-admin-reasons" aria-label="신고 이유">
                {Object.entries(t.reasons).map(([reason, count]) => (
                  <li key={reason}>{nameOf(REPORT_REASONS, reason) ?? reason} <b>{count}</b></li>
                ))}
              </ul>
              {t.notes.length > 0 && (
                <ul className="cm-admin-notes" aria-label="신고하며 적은 말">
                  {t.notes.map((n, i) => (
                    <li key={i}>
                      <span><span className="cm-muted">{nameOf(REPORT_REASONS, n.reason) ?? n.reason} · </span>{n.note}</span>
                      <span className="cm-muted">{when(n.createdAt)}</span>
                    </li>
                  ))}
                </ul>
              )}
              <div className="cm-admin-actions">
                {/* 쓴 사람이 지운 것은 숨기거나 되살릴 수 없어요 (서버 404) */}
                {t.hidden ? !t.deleted && (
                  <button type="button" className="btn btn-secondary btn-sm" disabled={busy.has(key)} onClick={() => hide(t, false)}>되살리기</button>
                ) : !t.deleted && (
                  <button type="button" className="btn btn-danger btn-sm" disabled={busy.has(key)} onClick={() => hide(t, true)}>숨기기</button>
                )}
                {open && !t.hidden && (
                  <button type="button" className="btn btn-ghost btn-sm" disabled={busy.has(key)} onClick={() => dismiss(t)}>문제없음 · 넘기기</button>
                )}
                {failed[key] && <span className="is-bad" role="alert">{failed[key]}</span>}
              </div>
            </li>
          )
        })}
      </ul>
    </Gate>
  )
}


const REVIEW_STATES = [
  ['pending', '대기'],
  ['approved', '승인'],
  ['rejected', '거절'],
]
const STATE_BADGE = {
  PENDING: ['확인 대기', 'cm-admin-badge is-count'],
  APPROVED: ['승인', 'cm-admin-badge is-good'],
  REJECTED: ['거절', 'cm-admin-badge is-hidden'],
}
const setupKey = (s) => `${s.recipeId}:${s.position}`

// 위험한 줄 표시 (서버 SetupRisk 의 칸 이름). 판단을 돕는 용도예요
const RISK_FIELDS = { name: '이름', note: '설명', content: '내용', url: '링크', source: '출처' }
const RISK_MAX = 10 // 서버가 이름마다 담는 최대 개수
const LINE_BREAK = /\r\n|\r|\n/

const riskPlace = (r) => `${RISK_FIELDS[r.field] ?? r.field}${r.line > 0 && (r.field === 'content' || r.field === 'note') ? ` ${r.line}번째 줄` : ''}`

/** 카드 위쪽 요약: 살펴볼 곳 N군데와 목록. 아무것도 안 걸려도 "안전해요"라고는 쓰지 않아요 */
function RiskSummary({ risks }) {
  if (!risks || risks.length === 0) {
    return <p className="cm-admin-risk-none">자동으로 찾은 것은 없어요. 그래도 내용을 읽고 정해 주세요.</p>
  }
  const counts = {}
  risks.forEach((r) => { counts[r.label] = (counts[r.label] ?? 0) + 1 })
  const more = Object.values(counts).some((n) => n >= RISK_MAX)
  return (
    <div className="cm-admin-risk" role="group" aria-label="살펴볼 곳">
      <p className="cm-admin-risk-head">살펴볼 곳 {risks.length}군데{more ? ' 이상' : ''}</p>
      <ul>
        {risks.map((r, i) => (
          r.line === 0
            ? <li key={i}>자동 검사를 하지 못했어요. 내용을 직접 읽어 주세요</li>
            : <li key={i}>{riskPlace(r)} · {r.label}</li>
        ))}
      </ul>
    </div>
  )
}

/** 내용을 줄마다 나눠 줄 번호와 함께. 걸린 줄은 배경을 넣고 이름은 줄 번호 바로 옆에 둬요 */
function CodeLines({ text, risks }) {
  const byLine = {}
  ;(risks ?? []).forEach((r) => {
    if (r.field === 'content' && r.line > 0) (byLine[r.line] ??= []).push(r.label)
  })
  return (
    <div className="cm-admin-code" role="region" aria-label="설정 내용" tabIndex={0}>
      <div className="cm-admin-lines">
        {text.split(LINE_BREAK).map((line, i) => (
          <div key={i} className={byLine[i + 1] ? 'cm-admin-line is-risk' : 'cm-admin-line'}>
            <span className="cm-admin-ln" aria-hidden="true">{i + 1}</span>
            {byLine[i + 1] && <span className="cm-admin-tags">{byLine[i + 1].map((label) => <b key={label}>{label}</b>)}</span>}
            <span className="cm-admin-text">{line || ' '}</span>
          </div>
        ))}
      </div>
    </div>
  )
}

/** 대기 · 승인 · 거절 중 무엇을 볼지. 주소의 ?status= 에 남겨요 */
function Reviews() {
  const [params, setParams] = useSearchParams()
  const status = REVIEW_STATES.some(([key]) => key === params.get('status')) ? params.get('status') : 'pending'

  return (
    <>
      <p className="cm-admin-lead">
        MCP · 스킬 · 플러그인 · 규칙 파일 · 서브에이전트 칸에 내용이나 링크가 있으면 모두 여기로 와요. 확인 전에도 설계도는 공개되지만,
        그 칸의 내용 · 링크 · 출처는 다른 사람에게 가려져요(이름 · 설명은 보여요). 다른 사람 컴퓨터에서 써도 괜찮으면 승인해 주세요.
      </p>
      <div className="cm-admin-filter" role="group" aria-label="확인 상태">
        {REVIEW_STATES.map(([key, name]) => (
          <button
            key={key}
            type="button"
            aria-pressed={status === key}
            className={status === key ? 'is-on' : undefined}
            onClick={() => setParams(key === 'pending' ? { tab: 'review' } : { tab: 'review', status: key }, { replace: true })}
          >
            {name}
          </button>
        ))}
      </div>
      <SetupReviews key={status} status={status} />
    </>
  )
}

/** 승인·거절과 따로 설정 칸마다 AI 의견을 불러와요 */
function SetupOpinion({ setup }) {
  const [busy, setBusy] = useState(false)
  const [result, setResult] = useState(null)
  const [error, setError] = useState(null)
  const load = async () => {
    setBusy(true)
    setError(null)
    setResult(null)
    try {
      setResult(await setupOpinion(setup))
    } catch (err) {
      setError(['AI_RATE_LIMITED', 'AI_FAILED', 'COMMUNITY_SECRET_FOUND'].includes(err.code)
        ? err.message : 'AI 의견을 불러오지 못했어요. 잠시 후 다시 시도해 주세요')
    } finally {
      setBusy(false)
    }
  }
  return (
    <div className="cm-admin-note" style={{ overflowWrap: 'anywhere' }}>
      <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={load}>
        {busy ? 'AI 의견을 불러오는 중…' : 'AI 의견 보기'}
      </button>
      {error && <p role="alert">{error}</p>}
      {result && (
        <div role="status">
          <p>참고용이에요. AI 는 틀리거나 속을 수 있어요.</p>
          <p><strong>{{ LOW: '낮음', CAUTION: '주의', HIGH: '높음' }[result.level]}</strong> · {result.summary}</p>
          {result.points.map((p, i) => <p key={i}>{riskPlace(p)} · <q>{p.quote}</q> {p.message}</p>)}
        </div>
      )}
    </div>
  )
}

/** 설정 칸 확인 목록. 한 줄이 설정 칸 하나예요 */
function SetupReviews({ status }) {
  const list = usePages((page) => listSetupReviews({ status, page }), {
    keyOf: setupKey, isGone: (i) => i.status !== status.toUpperCase(),
  })
  const { busy, failed, act } = useAct()
  const [rejecting, setRejecting] = useState(null) // 거절 이유를 쓰는 칸
  const [reason, setReason] = useState('')
  const [said, setSaid] = useState('')
  const [sent, setSent] = useState(null) // 거절을 팀에 알린 결과 (눈에 보이게)
  const [stale, setStale] = useState('') // 그 사이 바뀌어 저장하지 못했다는 안내

  const decide = (s, next) => act(setupKey(s), async () => {
    const line = next === 'REJECTED' ? reason.trim() : null
    setSent(null)
    setStale('')
    let result
    try {
      result = await reviewSetup(s.recipeId, s.reviewKey, { status: next, reason: line, expected: s.status })
    } catch (e) {
      if (e.status !== 409) throw e
      // 다른 운영자가 먼저 바꿨어요. 저장하지 않았으니 새로 받아 보여 줘요
      setRejecting(null)
      setReason('')
      setStale(`"${s.name}" 설정은 그 사이 바뀌어서 저장하지 않았어요. 목록을 새로 받았어요.`)
      list.reload()
      return
    }
    // 처음 거절할 때만 알림이 가요
    if (next === 'REJECTED' && s.status !== 'REJECTED') setSent({ name: s.name, ...result })
    // 같은 레시피에 똑같은 내용 칸이 있으면 서버가 같이 바꿔요. 화면도 같이 바꿔요
    list.patch((i) => i.recipeId === s.recipeId && i.reviewKey === s.reviewKey, { status: next, reason: line, reviewedAt: new Date().toISOString() })
    setRejecting(null)
    setReason('')
    setSaid(`"${s.name}" ${next === 'APPROVED' ? '승인했어요' : '거절했어요'}.`)
  })

  const startReject = (s) => {
    setRejecting(setupKey(s))
    setReason('')
  }

  const empty = { pending: '확인할 설정이 없어요.', approved: '승인한 설정이 없어요.', rejected: '거절한 설정이 없어요.' }[status]

  return (
    <>
    {/* 거절하면 그 칸이 목록에서 빠지고 목록이 빌 수도 있어서 Gate 밖에 둬요 */}
    {stale && <div className="cm-admin-sent" role="alert"><p>{stale}</p></div>}
    {sent && (
      <div className="cm-admin-sent" role="status">
        <p><b>"{sent.name}"</b> 거절했어요.</p>
        {sent.searchFailed ? (
          <p className="is-bad">파일을 받은 팀을 찾지 못해 알리지 못했어요.</p>
        ) : (
          <>
            {sent.notifiedTeams > 0 && <p>파일을 받은 팀 {sent.notifiedTeams}곳에 알렸어요.</p>}
            {sent.notifiedTeams === 0 && sent.failedTeams === 0 && <p>알림을 보낸 팀이 없어요.</p>}
            {sent.failedTeams > 0 && <p className="is-bad">{sent.failedTeams}곳에는 보내지 못했어요.</p>}
            {sent.unreadableFiles > 0 && <p className="is-bad">파일 {sent.unreadableFiles}개는 읽지 못해 확인하지 못했어요.</p>}
          </>
        )}
      </div>
    )}
    <Gate list={list} empty={empty}>
      <p className="sr-only" role="status">{said}</p>
      <ul className="cm-admin-list">
        {list.items.map((s) => {
          const key = setupKey(s)
          const [badge, badgeClass] = STATE_BADGE[s.status] ?? [s.status, 'cm-admin-badge']
          const line = reason.trim()
          return (
            <li key={key} className="cm-admin-card">
              <div className="cm-admin-card-head">
                <div>
                  <span className="cm-admin-type">설정 {s.position} · {kindName(s.kind)}</span>
                  <p className="cm-admin-setup-name">{s.name}</p>
                  <p className="cm-muted">
                    <Link to={`/blueprint/${s.recipeId}`} className="cm-admin-sub">{s.recipeTitle}</Link> · {s.author.nickname}
                  </p>
                </div>
                <div className="cm-admin-badges">
                  <span className={badgeClass}>{badge}</span>
                </div>
              </div>
              <RiskSummary risks={s.risks} />
              <SetupOpinion key={s.reviewKey} setup={s} />
              {s.note && <p className="cm-admin-note">{s.note}</p>}
              {s.content && <CodeLines text={s.content} risks={s.risks} />}
              {(s.url || s.source) && (
                <dl className="cm-admin-meta">
                  {s.url && (
                    <div>
                      <dt>링크</dt>
                      <dd>
                        {safeHref(s.url)
                          ? <a href={safeHref(s.url)} target="_blank" rel="noopener noreferrer nofollow" className="cm-admin-link">{s.url} ↗</a>
                          : <span className="cm-admin-link">{s.url}</span>}
                      </dd>
                    </div>
                  )}
                  {s.source && (
                    <div>
                      <dt>출처</dt>
                      <dd>{s.source}</dd>
                    </div>
                  )}
                </dl>
              )}
              {s.status === 'REJECTED' && s.reason && (
                <p className="cm-admin-why">거절 이유: {s.reason}</p>
              )}
              {s.reviewedAt && s.status !== 'PENDING' && (
                <p className="cm-muted cm-admin-when">{when(s.reviewedAt)}에 {s.status === 'APPROVED' ? '승인' : '거절'}</p>
              )}
              {rejecting === key ? (
                <form
                  className="cm-admin-reject"
                  onSubmit={(e) => {
                    e.preventDefault()
                    if (line) decide(s, 'REJECTED')
                  }}
                >
                  <label htmlFor={`cm-admin-reason-${key}`}>쓴 사람과 파일을 받은 팀에게 보여 줄 거절 이유 (한 줄)</label>
                  <input
                    id={`cm-admin-reason-${key}`}
                    type="text"
                    required
                    maxLength={200}
                    value={reason}
                    onChange={(e) => setReason(e.target.value)}
                    placeholder="예: 설치할 때 외부 주소에서 파일을 받아 실행해요"
                    autoFocus
                  />
                  <p className="cm-muted">
                    {s.status === 'REJECTED'
                      ? '이유만 바뀌고 알림은 다시 가지 않아요.'
                      : '거절하면 이 파일을 받은 팀에 바로 알림이 가요. 보낸 알림은 되돌릴 수 없어요.'}
                  </p>
                  <div className="cm-admin-actions">
                    <button type="submit" className="btn btn-danger btn-sm" disabled={busy.has(key) || !line}>거절하기</button>
                    <button type="button" className="btn btn-ghost btn-sm" onClick={() => setRejecting(null)}>취소</button>
                    <span className="cm-muted cm-admin-count">{reason.length}/200</span>
                  </div>
                </form>
              ) : (
                <div className="cm-admin-actions">
                  {s.status !== 'APPROVED' && (
                    <button type="button" className="btn btn-primary btn-sm" disabled={busy.has(key)} onClick={() => decide(s, 'APPROVED')}>
                      {s.status === 'REJECTED' ? '승인으로 바꾸기' : '승인'}
                    </button>
                  )}
                  {s.status !== 'REJECTED' && (
                    <button type="button" className="btn btn-secondary btn-sm" disabled={busy.has(key)} onClick={() => startReject(s)}>
                      {s.status === 'APPROVED' ? '거절로 바꾸기' : '거절'}
                    </button>
                  )}
                  {s.status === 'REJECTED' && (
                    <button type="button" className="btn btn-ghost btn-sm" disabled={busy.has(key)} onClick={() => startReject(s)}>이유 수정</button>
                  )}
                </div>
              )}
              {failed[key] && <p className="is-bad" role="alert">{failed[key]}</p>}
            </li>
          )
        })}
      </ul>
    </Gate>
    </>
  )
}
