import { useEffect, useRef, useState } from 'react'
import { get, post, put } from '../../../api.js'
import { formatFull } from '../../../format.js'
import Icon from '../../../components/Icon.jsx'
import './ai.css'

/**
 * 외주 마켓 AI 조각들. 모두 "참고용 초안" 이라고 화면에 밝혀요 (결정은 사람이).
 *   AiSummaryCard  의뢰 상세의 AI 요약 (만든 것은 모두가 같이 봐요)
 *   AiCheckPanel   일 맡기기 점검 (예상 기간·빠진 요구사항 → 설명에 추가)
 *   AiAnalysisPanel 받은 의뢰 분석 (요약·기능 설계·할 일·견적 초안 → 견적에 채우기)
 */

const LEVEL = { EASY: '쉬움', NORMAL: '보통', HARD: '어려움' }
const PART = { SCREEN: '화면', SERVER: '서버', ETC: '기타' }

function Spark() {
  return <Icon name="sparkles" size={16} className="ai-spark" />
}

function List({ title, items }) {
  if (!items?.length) return null
  return (
    <div className="ai-block">
      <h4>{title}</h4>
      <ul>{items.map((x, i) => <li key={i}>{x}</li>)}</ul>
    </div>
  )
}

function Note({ model, at }) {
  return (
    <p className="ai-note">
      AI 가 만든 참고용 초안이에요. 틀릴 수 있으니 꼭 확인해 주세요.
      {at && <> · {formatFull(at)}</>}{model === 'fake' && ' · 가짜 모드'}
    </p>
  )
}

/** 의뢰 AI 요약 (의뢰 상세) */
export function AiSummaryCard({ requestId }) {
  const [saved, setSaved] = useState(undefined)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    get(`/api/market/requests/${requestId}/ai-summary`).then(setSaved).catch(() => setSaved(null))
  }, [requestId])

  const make = async () => {
    setBusy(true)
    setError('')
    try {
      setSaved(await post(`/api/market/requests/${requestId}/ai-summary`))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  if (saved === undefined) return null
  const r = saved?.result
  return (
    <section className="sheet ai-card">
      <div className="ai-head">
        <h2><Spark /> AI 요약</h2>
        {(!r || saved.stale) && (
          <button type="button" className="btn btn-sm btn-secondary" onClick={make} disabled={busy}>
            {busy ? '요약하는 중…' : r ? '바뀐 내용으로 다시 요약' : 'AI 요약 보기'}
          </button>
        )}
      </div>
      {error && <p className="error-banner">{error}</p>}
      {!r && !busy && <p className="muted small">긴 의뢰를 한 줄 요약·요구사항·확인할 점으로 정리해 줘요.</p>}
      {r && (
        <>
          {saved.stale && <p className="ai-stale">의뢰 내용이 요약 뒤에 바뀌었어요.</p>}
          <p className="ai-one">{r.oneLine}</p>
          <div className="ai-cols">
            <List title="요구사항" items={r.requirements} />
            <List title="받을 작업물" items={r.deliverables} />
            <List title="견적 보내기 전에 물어볼 점" items={r.questions} />
          </div>
          <Note model={r.model} at={saved.at} />
        </>
      )}
    </section>
  )
}

/**
 * 일 맡기기 점검. form 은 올리기 폼 값, onAdd(text) 는 설명 끝에 붙이기.
 */
export function AiCheckPanel({ form, onAdd }) {
  const [res, setRes] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [added, setAdded] = useState([])

  const run = async () => {
    setBusy(true)
    setError('')
    setAdded([])
    try {
      setRes(await post('/api/market/requests/ai-check', {
        title: form.title, description: form.description, category: form.category || null,
        budgetType: form.budgetType || null,
        budgetMin: form.budgetMin === '' || form.budgetMin == null ? null : Number(form.budgetMin),
        budgetMax: form.budgetMax === '' || form.budgetMax == null ? null : Number(form.budgetMax),
        workDays: form.workDays === '' || form.workDays == null ? null : Number(form.workDays), deliverables: form.deliverables ?? [],
      }))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="ai-check">
      <div className="ai-head">
        <span className="ai-title"><Spark /> AI 의뢰 점검</span>
        <button type="button" className="btn btn-sm btn-secondary" onClick={run} disabled={busy}>
          {busy ? '점검하는 중…' : res ? '다시 점검' : '올리기 전에 점검하기'}
        </button>
      </div>
      {!res && !error && <p className="muted small">예상 작업 기간과, 빠지면 나중에 분쟁이 되는 요구사항을 짚어 줘요.</p>}
      {error && <p className="error-banner">{error}</p>}
      {res && (
        <>
          <p className="ai-one">예상 기간 <strong>{res.minDays === res.maxDays ? `${res.minDays}일` : `${res.minDays}~${res.maxDays}일`}</strong>
            <span className="muted small"> · {res.daysReason}</span></p>
          {res.missing.length === 0 && <p className="muted small">빠진 요구사항이 없어 보여요.</p>}
          {res.missing.map((m, i) => (
            <div className="ai-missing" key={i}>
              <div>
                <strong>{m.point}</strong>
                <p className="muted small">{m.why}</p>
                <p className="ai-add">“{m.addText}”</p>
              </div>
              <button type="button" className="btn btn-sm" disabled={added.includes(i)}
                onClick={() => { onAdd(m.addText); setAdded((a) => [...a, i]) }}>
                {added.includes(i) ? '추가했어요' : '설명에 추가'}
              </button>
            </div>
          ))}
          <List title="잘 쓴 점" items={res.good} />
          <Note model={res.model} />
        </>
      )}
    </div>
  )
}

/**
 * 받은 의뢰 분석 (의뢰함). 디스코딩 "의뢰 분석" 화면처럼:
 *   요약(확인할 점 → 질문 보내기) · 기능 설계(영역별 + 난이도, 문서로 저장) · 기술 스택(팀 기술과 맞는지)
 *   · 할 일(단계별, 담당 추천, 골라서 계약 때 팀 공간에) · 견적 초안(견적에 채우기)
 * onUseQuote(quote, analysis), onAsk(questions) 를 주면 그 버튼이 보여요.
 */
export function AiAnalysisPanel({ itemId, url, title, onUseQuote, onAsk, useLabel = '이 초안으로 견적 채우기', intro, autoStart = false }) {
  // url 을 주면 그 주소(지원 전 분석: /requests/{id}/ai-analysis?profileId=), 아니면 의뢰함 항목 분석
  const base = url ?? `/api/market/studio/inbox/${itemId}/ai-analysis`
  const canChoose = !url
  const [saved, setSaved] = useState(undefined)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [tab, setTab] = useState('summary')
  const [off, setOff] = useState(new Set())
  const [chosen, setChosen] = useState('')

  const apply = (s) => {
    setSaved(s)
    setOff(new Set((s?.result?.tasks ?? []).map((t, i) => (t.off ? i : -1)).filter((i) => i >= 0)))
  }

  const baseRef = useRef(base)
  baseRef.current = base
  useEffect(() => {
    let alive = true
    setSaved(undefined)
    setError('')
    setBusy(false)
    get(base).then((s) => alive && apply(s)).catch(() => alive && setSaved(null))
    return () => { alive = false }
  }, [base])
  // 주소로 막 가져온 의뢰: 저장된 분석이 없으면 바로 만들어요
  useEffect(() => {
    if (autoStart && saved === null && !busy) make()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [autoStart, saved])

  const make = async () => {
    setBusy(true)
    setError('')
    try {
      const result = await post(base)
      if (baseRef.current !== base) return // 그사이 다른 프로필로 바꿨어요
      apply(result)
      setTab('summary')
    } catch (e) {
      if (baseRef.current === base) setError(e.message)
    } finally {
      if (baseRef.current === base) setBusy(false)
    }
  }

  const saveChoice = async () => {
    setError('')
    try {
      apply(await put(`/api/market/studio/inbox/${itemId}/ai-analysis/tasks`, { off: [...off] }))
      setChosen('골랐어요. 선택되면 외주별 작업 공간 할 일로 들어가요.')
    } catch (e) {
      setError(e.message)
    }
  }

  if (saved === undefined) return null
  const a = saved?.result
  const features = a?.features ?? []
  const areas = [...new Set(features.map((f) => f.area || PART[f.part] || '기타'))]
  const stack = a?.stack ?? []
  const picked = (a?.tasks ?? []).length - off.size
  return (
    <section className="ai-card ai-analysis" id="ai-analysis">
      <div className="ai-head">
        <span className="ai-title"><Spark /> AI 의뢰 분석</span>
        <button type="button" className="btn btn-sm btn-secondary" onClick={make} disabled={busy}>
          {busy ? '분석하는 중… (10초쯤)' : a ? '다시 분석' : '분석하기'}
        </button>
      </div>
      {error && <p className="error-banner">{error}</p>}
      {!a && !busy && (
        <p className="muted small">{intro ?? '요약 → 기능 설계 → 기술 스택 → 할 일 초안 → 견적 초안을 만들어 줘요. 견적 폼에 바로 채울 수 있어요.'}</p>
      )}
      {a && (
        <>
          {a.fit && (
            <p className={`ai-fit is-${a.fit.level.toLowerCase()}`}>
              {a.fit.label}{a.fit.total > 0 && <span className="muted small"> · 추천 기술 {a.fit.total}개 중 {a.fit.matched}개를 우리 팀이 써 봤어요</span>}
            </p>
          )}
          <div className="ai-tabs" role="tablist">
            {[['summary', '요약'], ['features', `기능 설계 ${features.length}`], ['stack', `기술 스택 ${stack.length}`],
              ['tasks', `할 일 ${picked}`], ['quote', '견적 초안']].map(([k, label]) => (
              <button key={k} type="button" role="tab" aria-selected={tab === k} className={tab === k ? 'is-on' : ''}
                onClick={() => setTab(k)}>{label}</button>
            ))}
          </div>

          {tab === 'summary' && (
            <>
              <p className="ai-one">{a.oneLine}</p>
              <List title="핵심 요구사항" items={a.requirements} />
              <List title={`확인이 필요한 점 ${a.questions?.length ?? 0}`} items={a.questions} />
              {onAsk && a.questions?.length > 0 && (
                <button type="button" className="btn btn-sm btn-secondary" onClick={() => onAsk(a.questions)}>의뢰인에게 질문 보내기</button>
              )}
              <List title="주의할 점" items={a.risks} />
            </>
          )}

          {tab === 'features' && (
            <>
              {areas.map((area) => (
                <div className="ai-block" key={area}>
                  <h4>{area}</h4>
                  <table className="ai-table">
                    <tbody>{features.filter((f) => (f.area || PART[f.part] || '기타') === area).map((f, i) => (
                      <tr key={i}>
                        <td>{f.name}{f.note && <div className="muted small">{f.note}</div>}</td>
                        <td className="ai-td-right"><span className={`ai-level is-${f.level.toLowerCase()}`}>{LEVEL[f.level] ?? f.level}</span></td>
                      </tr>
                    ))}</tbody>
                  </table>
                </div>
              ))}
              <button type="button" className="btn btn-sm btn-secondary ai-gap" onClick={() => downloadDesign(title, a)}>문서로 저장 (.md)</button>
            </>
          )}

          {tab === 'stack' && (
            <>
              {stack.length === 0 && <p className="muted small">추천 기술이 없어요. 다시 분석해 보세요.</p>}
              <table className="ai-table">
                <tbody>{stack.map((x, i) => (
                  <tr key={i}>
                    <td className="ai-td-layer muted small">{x.layer}</td>
                    <td><strong>{x.tech}</strong><div className="muted small">{x.reason}</div></td>
                    <td className="ai-td-right">{x.teamHas ? <span className="ai-level is-easy">우리 팀이 써 봄</span> : <span className="ai-level">새로 써야 함</span>}</td>
                  </tr>
                ))}</tbody>
              </table>
              <p className="muted small ai-gap">"우리 팀이 써 봄" 은 프로필 기술(내 프로필 · 팀 프로필)에 적힌 것과 맞춰 봐요.</p>
            </>
          )}

          {tab === 'tasks' && (
            <div className="ai-tasks">
              {a.quote.milestones.map((m) => {
                const list = a.tasks.map((t, i) => ({ ...t, i })).filter((t) => t.milestone === m.title)
                if (list.length === 0) return null
                return (
                  <div className="ai-block" key={m.title}>
                    <h4>{m.title}</h4>
                    {!canChoose && (
                      <ul>{list.map((t) => <li key={t.i}>{t.title}{t.assignee && <span className="muted small"> · {t.assignee}</span>}</li>)}</ul>
                    )}
                    {canChoose && list.map((t) => (
                      <label className={`ai-task${off.has(t.i) ? ' is-off' : ''}`} key={t.i}>
                        <input type="checkbox" checked={!off.has(t.i)} onChange={() => {
                          setChosen('')
                          setOff((prev) => {
                            const next = new Set(prev)
                            if (next.has(t.i)) next.delete(t.i)
                            else next.add(t.i)
                            return next
                          })
                        }} />
                        <span className="grow">{t.title}</span>
                        {t.assignee && <span className="ai-who">{t.assignee}</span>}
                      </label>
                    ))}
                  </div>
                )
              })}
              {canChoose ? (
                <div className="row ai-gap">
                  <button type="button" className="btn btn-sm btn-primary" onClick={saveChoice}>할 일 {picked}개 고르기</button>
                  <span className="muted small">{chosen || '선택되면 외주별 작업 공간 할 일로 들어가요 (담당은 추천만)'}</span>
                </div>
              ) : (
                <p className="muted small ai-gap">견적을 보내 선택되면 외주별 작업 공간 할 일로 들어가요. 견적을 보낸 뒤 "일이 들어왔어요"에서 넣을 것만 고를 수 있어요.</p>
              )}
            </div>
          )}

          {tab === 'quote' && (
            <div className="ai-quote">
              <p className="ai-one"><strong>{a.quote.price.toLocaleString('ko-KR')}원</strong> · {a.quote.days}일</p>
              <ol>{a.quote.milestones.map((m, i) => (
                <li key={i}>{m.title} <span className="muted small">{m.ratioPct}%{m.days ? ` · ${m.days}일` : ''}</span></li>
              ))}</ol>
              <p className="muted small">{a.quote.reason}</p>
              {onUseQuote && (
                <button type="button" className="btn btn-primary btn-sm" onClick={() => onUseQuote(a.quote, a)}>{useLabel}</button>
              )}
            </div>
          )}
          <Note model={a.model} at={saved.at} />
        </>
      )}
    </section>
  )
}

/** 기능 설계를 마크다운 문서로 내려받기 (팀 클라우드·문서에 올려 쓰도록) */
function downloadDesign(title, a) {
  const lines = [`# ${title || '의뢰'} · 기능 설계 (AI 초안)`, '', `> ${a.oneLine}`, '', '## 핵심 요구사항', ...(a.requirements ?? []).map((x) => `- ${x}`), '']
  const areas = [...new Set((a.features ?? []).map((f) => f.area || PART[f.part] || '기타'))]
  lines.push('## 기능')
  areas.forEach((area) => {
    lines.push('', `### ${area}`, '', '| 기능 | 난이도 | 메모 |', '| --- | --- | --- |')
    a.features.filter((f) => (f.area || PART[f.part] || '기타') === area)
      .forEach((f) => lines.push(`| ${f.name} | ${LEVEL[f.level] ?? f.level} | ${f.note ?? ''} |`))
  })
  if (a.stack?.length) {
    lines.push('', '## 기술 스택', '', '| 어디에 | 기술 | 이유 |', '| --- | --- | --- |')
    a.stack.forEach((x) => lines.push(`| ${x.layer} | ${x.tech} | ${x.reason} |`))
  }
  if (a.risks?.length) lines.push('', '## 주의할 점', ...a.risks.map((x) => `- ${x}`))
  if (a.questions?.length) lines.push('', '## 의뢰인에게 확인할 점', ...a.questions.map((x) => `- ${x}`))
  lines.push('', '## 견적 초안', `${a.quote.price.toLocaleString('ko-KR')}원 · ${a.quote.days}일`,
    ...a.quote.milestones.map((m) => `- ${m.title} ${m.ratioPct}%${m.days ? ` · ${m.days}일` : ''}`))
  const blob = new Blob([lines.join('\n') + '\n'], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `${(title || '의뢰').replace(/[\\/:*?"<>|]/g, '_').slice(0, 60)} 기능 설계.md`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
