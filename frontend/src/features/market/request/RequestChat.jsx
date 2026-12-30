import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { get, post } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { CATEGORIES } from '../common/codes.js'
import MoneyInput from '../common/MoneyInput.jsx'
import { useLoginUser } from '../../../auth.js'
import SkillPicker from '../shop/SkillPicker.jsx'
import FilePick from './FilePick.jsx'
import { UNKNOWN, answerOf, briefQuestions, manyOf, optionOf, putAnswer } from './brief.js'
import { DAY_CHOICES, budgetChoices, changeCategory, detailKey, guideOf, isAnswered, nextQuestion, plainDraft, questionsOf, toForm } from './requestChat.js'
import './request-chat.css'

/**
 * 질문에 답하며 일 맡기기 (/market/requests/new 의 첫 화면).
 * 한 번에 하나씩 묻고 버튼이나 짧은 글로 답해요. 다 답하면 AI 가 제목과 설명을 정리하고, 고친 다음 바로 올려요.
 * AI 를 못 쓰거나 늦으면 답을 그대로 이어 붙인 글로 이어 가요. 답은 말풍선을 눌러 언제든 다시 고를 수 있어요.
 *
 * 로그인하지 않아도 쓸 수 있어요. 그때는 AI 없이 정리하고, 로그인하고 돌아오면 AI 로 다듬을 수 있어요.
 *
 * @param saved { answers, draft, memo } 쓰던 것 · onChange(그것) 답할 때마다 (임시 저장)
 * @param files · onFiles 참고 파일. 올릴 때 같이 보내요
 * @param onWrite(values) 양식으로 넘어가기. 여기까지 답한 값을 넘겨요
 * @param onPost(values)  이대로 올리기
 * @param onSave() 지금 바로 임시 저장 (저장했으면 true) · onRestart() 처음부터 다시 쓰기
 */
const ASK = {
  category: '어떤 일을 맡기고 싶으세요?',
  what: '어떤 게 필요한지 편하게 적어 주세요.',
  needs: '꼭 있어야 하는 게 있나요? 여러 개 골라도 돼요.',
  budget: '생각해 둔 금액이 있으세요?',
  days: '일을 시작하면 얼마 안에 받고 싶으세요?',
}
const AI_WAIT = 30_000

export default function RequestChat({ saved, onChange, files, onFiles, onWrite, onPost, onSave, onRestart, busy }) {
  const [answers, setAnswers] = useState(saved?.answers ?? {})
  const [again, setAgain] = useState(null) // 다시 고르는 질문
  const [hint, setHint] = useState(null)
  const [draft, setDraft] = useState(saved?.draft ?? null) // { title, description, deliverables, ai, plain: AI 없이 이어 붙인 글 그대로인지 }
  const [memo, setMemo] = useState(saved?.memo ?? {}) // 아직 "다음" 을 안 누른 답 { 질문: { 칸: 값 } }. 적다 말고 나가도 남게 같이 저장해요
  const guest = !useLoginUser()
  const steps = questionsOf(answers)
  const now = (steps.includes(again) ? again : null) ?? nextQuestion(answers)
  const details = briefQuestions(answers.category, answers.brief)
  const end = useRef(null)

  const change = useRef(onChange)
  useEffect(() => { change.current = onChange })
  useEffect(() => { change.current({ answers, draft, memo }) }, [answers, draft, memo])

  const answer = (key, value) => {
    setAnswers((a) => (key === 'category' ? changeCategory(a, value) : { ...a, [key]: value }))
    if (key === 'category' || key === 'what' || key === 'needs') setDraft(null) // 글에 들어가는 답이 바뀌면 다시 정리해요
    setMemo((m) => (key === 'category' && value !== answers.category ? { what: m.what } : { ...m, [key]: undefined }))
    setAgain(null)
  }
  /** 자세한 질문의 답. 글에는 안 섞고 표로 보여 줘서 정리한 글은 그대로 둬요 */
  const answerDetail = (q, value, skills) => {
    setAnswers((a) => ({ ...a, brief: putAnswer(a.brief ?? [], q, value), ...(q.skills && { skills: skills ?? [] }) }))
    setMemo((m) => ({ ...m, [now]: undefined }))
    setAgain(null)
  }

  const { category } = answers
  useEffect(() => {
    if (category === undefined) return undefined
    let alive = true
    setHint(null)
    get(`/api/market/requests/budget-hint?category=${encodeURIComponent(category)}`).then((h) => alive && setHint(h)).catch(() => {})
    return () => { alive = false }
  }, [category])

  // 다 답했으면 글로 정리해요
  const writing = !now && !draft
  const asked = useRef(null) // 같은 답으로는 AI 를 한 번만 불러요
  useEffect(() => {
    if (!writing) return undefined
    let alive = true
    const done = (d) => { if (alive) { alive = false; setDraft(d) } }
    const plain = () => done({ ...plainDraft(answers), plain: true })
    if (guest) { plain(); return undefined } // AI 는 로그인해야 쓸 수 있어요
    const late = setTimeout(plain, AI_WAIT)
    if (asked.current?.answers !== answers) {
      asked.current = { answers, reply: post('/api/market/requests/ai-draft', { category: answers.category || null, what: answers.what, needs: answers.needs }) }
    }
    asked.current.reply.then((d) => (d?.title && d?.description ? done({ title: d.title, description: d.description, deliverables: d.deliverables ?? [], ai: d.model !== 'fake' }) : plain()))
      .catch(plain)
    return () => { alive = false; clearTimeout(late) }
  }, [writing, answers, guest])

  // 새 질문이 화면 아래로 숨지 않게
  useEffect(() => { if (answers.category !== undefined) end.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' }) }, [now, draft, answers.category])

  const shown = steps.filter((k) => isAnswered(answers, k) || k === now)
  const keep = useCallback((step, name, value) => setMemo((m) => (m[step]?.[name] === value ? m : { ...m, [step]: { ...m[step], [name]: value } })), [])
  const kept = { step: now, value: memo[now] ?? {}, keep }
  const done = !now && !!draft
  const acts = <DraftActs busy={busy} guest={guest} hasFiles={files.length > 0} onSave={onSave} onRestart={onRestart} />
  const detailOf = (step) => details.find((q) => q.key === detailKey(step))
  return (
    <div className={`rc${done ? ' is-done' : ''}`}>
      <div className="rc-log" aria-live="polite">
        {shown.map((key) => (
          <div key={key} className="rc-turn">
            <p className="rc-ask">{ASK[key] ?? detailOf(key).ask}{key === now && category !== undefined && <span className="rc-count num">{steps.indexOf(key) + 1}/{steps.length}</span>}</p>
            {key === now ? (
              <div className="rc-reply">
                {key === 'category' && <Category value={answers.category} onPick={(v) => answer('category', v)} />}
                {key === 'what' && <What key={key} kept={kept} value={answers.what} example={guideOf(category).example} onDone={(v) => answer('what', v)} />}
                {key === 'needs' && <Needs key={key} kept={kept} value={answers.needs} options={guideOf(category).needs} onDone={(v) => answer('needs', v)} />}
                {detailOf(key) && <Detail key={key} kept={kept} q={detailOf(key)} value={answerOf(answers.brief ?? [], detailKey(key))} skills={answers.skills ?? []} category={category} onDone={(v, skills) => answerDetail(detailOf(key), v, skills)} />}
                {key === 'budget' && <Budget key={key} kept={kept} hint={hint} category={category} onPick={(v) => answer('budget', v)} />}
                {key === 'days' && <Days key={key} kept={kept} onPick={(v) => answer('days', v)} />}
              </div>
            ) : (
              <button type="button" className="rc-mine" disabled={busy} onClick={() => setAgain(key)} title="눌러서 다시 답하기">
                <span>{sayOf(key, answers)}</span><Icon name="edit" size={14} /><span className="sr-only">다시 답하기</span>
              </button>
            )}
          </div>
        ))}
        {writing && <p className="rc-ask is-writing" role="status">답해 주신 내용을 글로 정리하고 있어요…</p>}
        {!now && draft && (
          <Result answers={answers} draft={draft} setDraft={setDraft} busy={busy} onWrite={onWrite} onPost={onPost} guest={guest} files={files} onFiles={onFiles} acts={acts}
            onPolish={draft.plain && !guest ? () => { asked.current = null; setDraft(null) } : null} />
        )}
      </div>
      <div className="rc-end" ref={end} />
      {!done && category !== undefined && <FollowSide>{acts}</FollowSide>}
      {(now || writing) && (
        <div className="rc-links">
          {detailKey(now) && !again && <button type="button" className="rc-write" onClick={() => setAnswers((a) => ({ ...a, skipped: true }))}>자세한 질문 건너뛰기</button>}
          <button type="button" className="rc-write" onClick={() => onWrite(toForm(answers, draft))}>양식에 직접 쓸래요</button>
        </div>
      )}
    </div>
  )
}

/** 질문 옆 빈 곳의 버튼 자리. 답하며 내려가거나 화면을 굴리면 늘 화면 가운데 높이로 부드럽게 따라와요 (움직임은 CSS transition) */
function FollowSide({ children }) {
  const side = useRef(null)
  const box = useRef(null)
  useLayoutEffect(() => {
    let frame = 0
    const place = () => {
      frame = 0
      const area = side.current?.getBoundingClientRect()
      if (!area) return
      const h = box.current.offsetHeight
      const y = Math.min(Math.max((window.innerHeight - h) / 2 - area.top, 0), Math.max(area.height - h, 0)) // 질문 칸 밖으로는 안 나가요
      box.current.style.transform = `translateY(${Math.round(y)}px)`
    }
    const soon = () => { frame ||= requestAnimationFrame(place) }
    place()
    const ro = new ResizeObserver(soon) // 질문이 늘어 칸이 길어질 때
    ro.observe(side.current)
    window.addEventListener('scroll', soon, { passive: true })
    window.addEventListener('resize', soon)
    return () => { ro.disconnect(); cancelAnimationFrame(frame); window.removeEventListener('scroll', soon); window.removeEventListener('resize', soon) }
  }, [])
  return <aside className="rc-side" ref={side} aria-label="쓰던 글"><div className="rc-follow" ref={box}>{children}</div></aside>
}

/** 저장하기 · 다시 쓰기. 쓰는 동안은 질문 옆에, 다 쓰면 "이대로 올리기" 옆에 있어요 */
function DraftActs({ busy, guest, hasFiles, onSave, onRestart }) {
  const [saved, setSaved] = useState(null) // true 저장함 · false 못 함
  useEffect(() => {
    if (saved === null) return undefined
    const t = setTimeout(() => setSaved(null), 4000)
    return () => clearTimeout(t)
  }, [saved])
  return (
    <div className="rc-acts">
      <button type="button" className="btn btn-surface" disabled={busy} onClick={onRestart}><Icon name="refresh" size={15} />다시 쓰기</button>
      <button type="button" className={`btn btn-surface${saved ? ' is-saved' : ''}`} disabled={busy} onClick={() => setSaved(onSave())}>
        <Icon name={saved ? 'check' : 'note'} size={15} />{saved ? '저장했어요' : '저장하기'}
      </button>
      <p className="rc-saved" role="status">
        {saved && `이 브라우저에서 ${guest ? '하루' : '2주'} 동안 이어 쓸 수 있어요.${hasFiles ? ' 고른 파일은 저장되지 않아요.' : ''}`}
        {saved === false && '이 브라우저에는 저장할 수 없어요.'}
      </p>
    </div>
  )
}

/** useState 와 같지만, 값을 바꾸면 "적다 만 답" 으로도 남겨요 */
function useKept({ step, value, keep }, name, first) {
  const [v, setV] = useState(value[name] ?? first)
  const start = useRef(v)
  useEffect(() => { if (v !== start.current) { start.current = undefined; keep(step, name, v) } }, [v, step, name, keep])
  return [v, setV]
}

const categoryName = (v) => CATEGORIES.find((c) => c.value === v)?.label ?? '기타'
function sayOf(key, a) {
  if (key === 'category') return categoryName(a.category)
  if (key === 'needs') return a.needs.length ? a.needs.join(', ') : '딱히 없어요'
  if (key === 'budget' || key === 'days') return a[key].label
  return key === 'what' ? a.what : answerOf(a.brief, detailKey(key))
}

function Category({ value, onPick }) {
  return (
    <div className="rc-chips">
      {[...CATEGORIES, { value: '', label: '기타', icon: 'more' }].map((c) => (
        <button key={c.value} type="button" className={value === c.value ? 'is-on' : undefined} onClick={() => onPick(c.value)}><Icon name={c.icon} size={17} />{c.label}</button>
      ))}
    </div>
  )
}

function What({ kept, value = '', example, onDone }) {
  const [text, setText] = useKept(kept, 'text', value)
  const send = (e) => { e?.preventDefault(); if (text.trim()) onDone(text.trim()) }
  return (
    <form className="rc-text" onSubmit={send}>
      <textarea value={text} onChange={(e) => setText(e.target.value)} rows={3} maxLength={3000} autoFocus placeholder={example} aria-label={ASK.what}
        onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) send(e) }} />
      <button type="submit" className="btn btn-primary" disabled={!text.trim()}>다음</button>
    </form>
  )
}

function Needs({ kept, value = [], options, onDone }) {
  const [picked, setPicked] = useKept(kept, 'picked', value)
  const [own, setOwn] = useKept(kept, 'own', '')
  const all = [...options, ...picked.filter((n) => !options.includes(n))]
  const toggle = (n) => setPicked((l) => (l.includes(n) ? l.filter((x) => x !== n) : [...l, n]))
  const add = (l) => { const n = own.trim(); return n && !l.includes(n) ? [...l, n] : l }
  return (
    <>
      <div className="rc-chips">
        {all.map((n) => <button key={n} type="button" className={picked.includes(n) ? 'is-on' : undefined} aria-pressed={picked.includes(n)} onClick={() => toggle(n)}>{n}</button>)}
      </div>
      <form className="rc-line" onSubmit={(e) => { e.preventDefault(); setPicked(add); setOwn('') }}>
        <input value={own} maxLength={100} onChange={(e) => setOwn(e.target.value)} placeholder="더 있으면 적어 주세요" aria-label="꼭 필요한 것 직접 적기" />
        <button type="submit" className="btn btn-surface" disabled={!own.trim()}>추가</button>
      </form>
      <button type="button" className="btn btn-primary rc-next" onClick={() => onDone(add(picked).slice(0, 20))}>
        {picked.length || own.trim() ? '다음' : '딱히 없어요'}
      </button>
    </>
  )
}

/** 자세한 질문 하나 (brief.js): 버튼 하나 고르기 · 여러 개 고르기 · 직접 적기 · 기술 고르기 */
function Detail({ kept, q, value, skills, category, onDone }) {
  const [picked, setPicked] = useKept(kept, 'picked', manyOf(q.many ? value : ''))
  const [own, setOwn] = useKept(kept, 'own', '')
  const [stack, setStack] = useKept(kept, 'stack', skills)
  const [open, setOpen] = useState(stack.length > 0)
  const options = q.options.map(optionOf)
  const toggle = (v) => setPicked((l) => (l.includes(v) ? l.filter((x) => x !== v) : [...l, v]))
  return (
    <>
      <div className="rc-chips">
        {options.map((o) => {
          const on = q.many ? picked.includes(o.value) : value === o.value
          return <button key={o.value} type="button" className={on ? 'is-on' : undefined} aria-pressed={on} onClick={() => (q.many ? toggle(o.value) : onDone(o.value))}>{o.text}</button>
        })}
        {q.skills && !open && <button type="button" onClick={() => setOpen(true)}>{q.label === '지금 쓰는 기술' ? '알고 있어요' : '정해 둔 게 있어요'}</button>}
      </div>
      {q.own && (
        <form className="rc-line" onSubmit={(e) => { e.preventDefault(); if (own.trim()) onDone(own.trim()) }}>
          <input value={own} maxLength={100} onChange={(e) => setOwn(e.target.value)} placeholder={q.own} aria-label={q.own} />
          <button type="submit" className="btn btn-surface" disabled={!own.trim()}>이걸로</button>
        </form>
      )}
      {q.many && (
        <button type="button" className="btn btn-primary rc-next" onClick={() => onDone(options.map((o) => o.value).filter((v) => picked.includes(v)).join(', ') || UNKNOWN)}>
          {picked.length ? '다음' : '잘 모르겠어요'}
        </button>
      )}
      {q.skills && open && (
        <>
          <SkillPicker categories={[category]} value={stack} label="" onChange={setStack} />
          <button type="button" className="btn btn-primary rc-next" disabled={!stack.length} onClick={() => onDone(stack.join(', ').slice(0, 300), stack)}>다음</button>
        </>
      )}
    </>
  )
}

function Budget({ kept, hint, category, onPick }) {
  const [own, setOwn] = useKept(kept, 'own', '')
  const won = Number(own)
  const ok = own !== '' && won >= 1000
  return (
    <>
      <div className="rc-chips">
        {budgetChoices(hint).map((c) => <button key={c.label} type="button" onClick={() => onPick(c)}>{c.label}</button>)}
        <button type="button" onClick={() => onPick({ type: 'QUOTE', label: '잘 모르겠어요. 견적을 받아 볼래요' })}>잘 모르겠어요</button>
      </div>
      <form className="rc-line" onSubmit={(e) => { e.preventDefault(); if (ok) onPick({ type: 'FIXED', min: won, label: `${won.toLocaleString('ko-KR')}원` }) }}>
        <MoneyInput value={own} onChange={(e) => setOwn(e.target.value)} placeholder="원하는 금액 직접 적기" aria-label="원하는 금액 (원)" />
        <button type="submit" className="btn btn-surface" disabled={!ok}>이 금액으로</button>
      </form>
      {own !== '' && !ok && <p className="rc-note">1,000원부터 적을 수 있어요.</p>}
      {hint?.basis && (
        <p className="rc-note">{hint.basis === 'CONTRACT' ? `마켓에서 진행한 ${categoryName(category)} 외주 ${hint.samples}건의 금액을 참고했어요.`
          : `지금 판매 중인 ${categoryName(category)} 서비스 ${hint.samples}개의 가격을 참고했어요.`}</p>
      )}
    </>
  )
}

function Days({ kept, onPick }) {
  const [own, setOwn] = useKept(kept, 'own', '')
  const n = Number(own)
  const ok = Number.isInteger(n) && n >= 1 && n <= 365
  return (
    <>
      <div className="rc-chips">
        {DAY_CHOICES.map((d) => <button key={d.label} type="button" onClick={() => onPick(d)}>{d.label}</button>)}
      </div>
      <form className="rc-line" onSubmit={(e) => { e.preventDefault(); if (ok) onPick({ value: n, label: `${n}일` }) }}>
        <input type="number" min="1" max="365" value={own} onChange={(e) => setOwn(e.target.value)} placeholder="며칠인지 직접 적기" aria-label="희망 작업 기간 (일)" />
        <button type="submit" className="btn btn-surface" disabled={!ok}>이 기간으로</button>
      </form>
    </>
  )
}

/** 정리한 글: 왼쪽은 글(제목·설명·자료), 오른쪽은 고른 조건, 아래는 버튼. 글은 눌러서 바로 고쳐요. 받을 대상처럼 더 정할 것은 양식에서 */
function Result({ answers, draft, setDraft, busy, onWrite, onPost, onPolish, guest, files, onFiles, acts }) {
  const write = (k, v) => setDraft((d) => ({ ...d, plain: false, [k]: v }))
  const values = toForm(answers, draft)
  const quote = answers.budget.type === 'QUOTE'
  return (
    <div className="rc-turn rc-final">
      <div className="rc-final-head">
        <p className="rc-ask">{draft.ai ? 'AI가 이렇게 정리했어요. 맞는지 보고 고칠 곳은 바로 고쳐 주세요.' : '답해 주신 내용을 모았어요. 고칠 곳은 바로 고쳐 주세요.'}</p>
        {onPolish && <button type="button" className="btn btn-surface rc-polish" disabled={busy} onClick={onPolish}><Icon name="sparkles" size={15} />AI로 다듬기</button>}
      </div>
      <section className="rc-sheet" aria-label="정리한 의뢰">
        <div className="rc-paper">
          <span className="rc-cat" data-cat={answers.category || 'NONE'}>{categoryName(answers.category)}</span>
          <label className="rc-edit is-title">
            <span>제목<Icon name="edit" size={13} /></span>
            {/* 긴 제목도 잘리지 않게 여러 줄로 보여 주지만, 줄바꿈은 넣지 않아요 */}
            <textarea className="mk-bare" value={draft.title} rows={1} maxLength={200} placeholder="의뢰 제목" onChange={(e) => write('title', e.target.value.replace(/\n/g, ' '))}
              onKeyDown={(e) => { if (e.key === 'Enter') e.preventDefault() }} />
          </label>
          <label className="rc-edit">
            <span>설명<Icon name="edit" size={13} /></span>
            <textarea className="mk-bare" value={draft.description} rows={9} maxLength={20000} placeholder="맡기고 싶은 일" onChange={(e) => write('description', e.target.value)} />
          </label>
          <div className="rc-files">
            <p><b>참고 자료</b>{answerOf(answers.brief ?? [], 'ready') === '문서가 있어요' ? '정리해 둔 문서를 같이 올리면 견적이 정확해져요' : '없어도 괜찮아요'}</p>
            <FilePick files={files} onChange={onFiles} guest={guest} />
          </div>
        </div>
        <div className="rc-terms">
          <p>예산</p>
          <strong className="num">{quote ? '견적 받기' : answers.budget.label}</strong>
          <dl>
            <div><dt>작업 기간</dt><dd>{answers.days.value === '' ? '협의' : `${answers.days.value}일`}</dd></div>
            {values.brief?.map((b) => <div key={b.key}><dt>{b.label}</dt><dd>{b.value}</dd></div>)}
            {draft.deliverables.length > 0 && <div><dt>받을 작업물</dt><dd>{draft.deliverables.join(', ')}</dd></div>}
          </dl>
        </div>
        <div className="rc-foot">
          <button type="button" className="rc-write" disabled={busy} onClick={() => onWrite(values)}>사진·조건 더 넣기</button>
          {acts}
          <button type="button" className="btn btn-primary" disabled={busy || !draft.title.trim() || !draft.description.trim()} onClick={() => onPost(values)}>{busy ? '올리는 중…' : '이대로 올리기'}</button>
        </div>
      </section>
    </div>
  )
}
