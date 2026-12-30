import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { del, get, post, put, upload } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { ImageViewer } from '../../../components/ImageViewer.jsx'
import { askConfirm } from '../../../components/AskDialog.jsx'
import { formatDay, formatFull } from '../../../format.js'
import { devlogPeriod, devlogText, devlogTitle, doneText } from './devlogText.js'
import { fetchProgress } from './contractApi.js'
import { autoApprovePaused } from '../common/FlowSteps.jsx'
import { tidyUrl, withHttps } from '../../../lib/webUrl.js'

/**
 * 지금 상황 (예전 이름: 작업 일지 → 작업 소식). 12/28 에 쌓이는 소식 목록에서 "단계마다 지금 상황 하나" 로 바꿨어요.
 *   전문가: 사진과 한 줄로 지금 상황을 올려요. 올린 것은 그 자리에서 고치고, 새로 올리면 전에 올린 것은 지우지 않고 "지난 상황" 으로 접어 둬요 (말이 엇갈릴 때 근거가 돼요).
 *   의뢰인: 맡긴 일의 단계 안에서 바로 봐요. 물어볼 것은 채팅으로 해요 (예전에 물어본 것에는 여기서 답할 수 있어요).
 * 의뢰인과 전문가만 봐요. 일이 끝난 뒤 의뢰인이 허락하면 마지막 사진만 포트폴리오에 나가요 (PortfolioConsent).
 */
const PHOTO_MAX = 10
const PHOTO_BYTES = 5 * 1024 * 1024
const PHOTO_TYPES = ['image/png', 'image/jpeg', 'image/gif', 'image/webp']

/** 외주 하나의 상황 기록을 읽고 바꿔요. on 이 false 면 아직 안 읽어요 */
export function useDevlogs(contractId, on = true) {
  const [page, setPage] = useState(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState('')
  const [tried, setTried] = useState(false) // 한 번이라도 답이 왔는지 (실패도)
  const base = `/api/market/contracts/${contractId}`
  const url = `${base}/devlogs`
  const load = useCallback(() => get(url).then(setPage), [url])

  useEffect(() => {
    if (!on) return undefined
    load().catch((e) => setError(e.message)).finally(() => setTried(true))
    // 상대가 바꾼 것도 보이게: 보는 동안 15초마다, 화면으로 돌아올 때
    const refresh = () => document.visibilityState !== 'hidden' && load().catch(() => {})
    const timer = setInterval(refresh, 15000)
    window.addEventListener('focus', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
    }
  }, [load, on])

  const run = async (key, fn, done) => {
    if (busy) return false
    setBusy(key)
    setError('')
    setNotice('')
    try {
      await fn()
      await load()
      if (done) setNotice(done)
      return true
    } catch (e) {
      setError(e.message)
      return false
    } finally {
      setBusy('')
    }
  }
  return { page, error, notice, busy, run, url, base, ready: !on || tried }
}

const newestFirst = (a, b) => new Date(b.sharedAt) - new Date(a.sharedAt)

/**
 * 단계 하나의 상황. active(지금 하는 단계)면 맨 위에 지금 상황을 펼쳐 두고, 끝난 단계는 모두 접어 둬요.
 * ?tab=log 로 들어오면 이 칸으로 내려오고, &write=1 이면 바로 쓸 수 있게 열어 둬요.
 * doneCards: 할 일을 다 끝냈을 때의 카드들. 올리자고 권하고, 누르면 끝낸 할 일로 글을 채워 둬요.
 * &fill=1 (Orbit 팀 공간에서 넘어온 것) 이면 지난번에 올린 뒤로 끝낸 할 일로 글을 채워 둬요.
 */
export function StepNews({ c, client, logs, items, active, doneCards }) {
  const [params] = useSearchParams()
  const { page, url, busy, run } = logs
  const list = [...items].sort(newestFirst)
  const now = active ? list[0] : null
  const past = now ? list.slice(1) : list
  // 답을 기다리는 예전 질문이나 안 본 상황이 있으면 처음부터 펼쳐 둬요 (읽는 중에 접히지 않게 처음 한 번만 정해요)
  const [pastOpen] = useState(() => client && past.some((d) => !d.readAt || (d.question && !d.answer)))
  const running = c.status === 'IN_PROGRESS'
  const canWrite = active && running && !client && page.canWrite && !c.awaitingAcceptance
  const [writing, setWriting] = useState(() => (canWrite && params.get('write') ? { key: 0, log: null } : null)) // null 이면 접힘
  // 올린 것 고치기: 취소 요청·문의를 확인하는 동안에는 근거가 바뀌지 않게 새로 올리기만 돼요 (서버와 같은 기준)
  const canEdit = canWrite && !!now && !autoApprovePaused(c)
  const dirty = useRef(false) // 쓰던 글이 있는지
  const box = useRef(null)
  const jump = useRef(active && params.get('tab') === 'log')
  useEffect(() => {
    if (!jump.current) return
    jump.current = false
    box.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
    const focus = () => box.current?.querySelector('.nw-write textarea')?.focus({ preventScroll: true })
    focus()
    if (!canWrite || !params.get('write') || !params.get('fill')) return
    fetchProgress(c.id).then((p) => {
      const body = doneText(p.columns.flatMap((x) => x.cards), page.lastSharedAt)
      if (!body || dirty.current) return // 그새 쓰기 시작했으면 건드리지 않아요
      setWriting((x) => ({ key: (x?.key ?? 0) + 1, log: { body } }))
      setTimeout(focus, 50)
    }).catch(() => {})
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  if (!active && past.length === 0) return null

  const show = (d) => <News key={d.id} d={d} url={url} client={client} busy={busy} run={run} />
  const feed = <ol className="nw-feed">{past.map((d) => <li key={d.id}>{show(d)}</li>)}</ol>
  // 끝난 단계는 "기록 보기" 안에 있어서 한 번 더 접지 않아요
  if (!active) return feed

  const open = (log) => {
    dirty.current = false
    setWriting((w) => ({ key: (w?.key ?? 0) + 1, log }))
  }
  const okToReplace = async () => !dirty.current
    || askConfirm({ title: '쓰던 글이 있어요', description: '지금 쓰던 글과 사진은 사라져요. 계속할까요?', confirmText: '계속하기' })
  const aiDraft = async () => {
    if (await okToReplace()) run('ai', async () => open(await post(`${url}/ai-draft`, {})), 'AI가 채웠어요. 사실과 다른 곳을 고치고 사진을 붙여 주세요.')
  }
  const drafts = page.items.filter((d) => d.status === 'DRAFT' && d.id !== writing?.log?.id)
  const close = () => {
    dirty.current = false
    setWriting(null)
  }

  return (
    <div className="nw-now" ref={box}>
      {logs.notice && <p className="ok-banner" role="status">{logs.notice}</p>}
      {writing ? (
        <>
          <Writer key={writing.key} url={url} log={writing.log} items={page.items} busy={busy} run={run} clientName={c.client?.name}
            onAi={aiDraft} onDirty={(v) => { dirty.current = v }} onDone={close} onClose={async () => { if (await okToReplace()) close() }} />
          {drafts.length > 0 && writing.log?.status !== 'SHARED' && (
            <ul className="nw-drafts" aria-label="저장해 둔 글">
              {drafts.map((d) => <DraftRow key={d.id} d={d} url={url} busy={busy} run={run} onOpen={async () => { if (await okToReplace()) open(d) }} />)}
            </ul>
          )}
        </>
      ) : now ? show(now) : !doneCards && (
        <p className="nw-empty">{client ? '아직 올라온 상황이 없어요.' : '사진 한 장으로 어디까지 됐는지 보여 주세요.'}</p>
      )}
      {logs.error && <p className="error-banner" role="alert">{logs.error}</p>}
      {canWrite && !writing && (
        <div className={`nw-ask${doneCards ? ' is-ready' : ''}`}>
          {doneCards && <b>할 일을 다 끝냈어요! {c.client?.name || '의뢰인'} 님에게 알려 볼까요?</b>}
          <div className="row">
            {canEdit && <button type="button" className="btn btn-surface nw-open" onClick={() => open(now)}><Icon name="edit" size={15} /> 수정하기</button>}
            <button type="button" className={`btn ${doneCards ? 'btn-primary' : 'btn-surface'} nw-open`} onClick={() => open(doneCards ? { body: doneText(doneCards, page.lastSharedAt) } : null)}>
              <Icon name="image" size={15} /> {now ? '새 상황 올리기' : '지금 상황 올리기'}
            </button>
          </div>
        </div>
      )}
      {past.length > 0 && (
        <details className="ct-fold" open={pastOpen || undefined}>
          <summary>지난 상황 {past.length}개 보기</summary>
          {feed}
        </details>
      )}
    </div>
  )
}

/** 의뢰인이 허락하면 포트폴리오에 나가는 사진: 마지막으로 올라온 사진들 (서버 DevlogRepository.casePhotos 와 같아요) */
const resultPhotos = (items) => [...items].filter((d) => d.status === 'SHARED' && d.photos.length > 0).sort(newestFirst)[0]?.photos.slice(0, 6) ?? []

/** 끝난 일: 전문가 포트폴리오에 보여 줘도 되는지 의뢰인에게 한 번 물어요. 답한 뒤에도 언제든 바꿀 수 있어요 */
export function PortfolioConsent({ c, client, logs }) {
  const { page, busy, run } = logs
  const shown = page.disclosure !== 'NONE'
  const answered = !!page.disclosureAt
  const photos = resultPhotos(page.items)
  const set = (disclosure, done) => run('disclosure', () => put(`${logs.base}/disclosure`, { disclosure }), done)
  const allow = () => set('RESULT', '고마워요! 전문가 포트폴리오에 보여요.')
  const link = <Link to={`/market/cases/${c.id}`}>어떻게 보이는지 보기</Link>

  if (!client) {
    return (
      <p className="muted">
        {shown ? <>의뢰인이 허락해서 내 포트폴리오에 보이고 있어요. {link}</>
          : answered ? '의뢰인이 공개하지 않기로 해서 포트폴리오에는 보이지 않아요.'
            : '의뢰인에게 포트폴리오에 보여 줘도 되는지 물어봤어요. 허락하면 저절로 올라가요.'}
      </p>
    )
  }
  return (
    <div className="pc">
      {logs.error && <p className="error-banner" role="alert">{logs.error}</p>}
      {logs.notice && <p className="ok-banner" role="status">{logs.notice}</p>}
      {answered ? (
        <div className="pc-row">
          <p>{shown ? <>전문가 포트폴리오에 보이고 있어요. {link}</> : '전문가 포트폴리오에 보여 주지 않고 있어요.'}</p>
          {shown
            ? <button type="button" className="btn btn-surface btn-sm" disabled={!!busy} onClick={() => set('NONE', '이제 포트폴리오에 보이지 않아요.')}>그만 보여 주기</button>
            : <button type="button" className="btn btn-surface btn-sm" disabled={!!busy} onClick={allow}>보여 주기</button>}
        </div>
      ) : (
        <>
          <h3>이 작업을 전문가 포트폴리오에 보여 줘도 될까요?</h3>
          {photos.length > 0 && <div className="pc-photos">{photos.map((p) => <img key={p} src={p} alt="공개될 사진" loading="lazy" />)}</div>}
          <p>{photos.length > 0 ? '이 사진과 ' : ''}일 제목 &lsquo;{c.title}&rsquo;, 기간, 남긴 리뷰를 누구나 볼 수 있게 돼요.<br />내 이름과 금액, 나눈 이야기는 보이지 않아요. 마음이 바뀌면 언제든 내릴 수 있어요.</p>
          <div className="row">
            <button type="button" className="btn btn-surface" disabled={!!busy} onClick={() => set('NONE', '알겠어요. 포트폴리오에 보여 주지 않을게요.')}>괜찮아요, 안 할래요</button>
            <button type="button" className="btn btn-primary" disabled={!!busy} onClick={allow}>보여 줘도 돼요</button>
          </div>
        </>
      )}
    </div>
  )
}

/** 방금 · n분 전 · n시간 전 · 12월 24일 (목) */
function when(at) {
  const min = Math.floor((Date.now() - new Date(at).getTime()) / 60e3)
  if (min < 1) return '방금 전'
  if (min < 60) return `${min}분 전`
  if (min < 24 * 60) return `${Math.floor(min / 60)}시간 전`
  return formatDay(at)
}

/** 올린 상황 하나. 의뢰인 화면에 실제로 보이면 읽은 것으로 해요 */
function News({ d, url, client, busy, run }) {
  const [answer, setAnswer] = useState('')
  const [viewing, setViewing] = useState(null)
  const box = useRef(null)
  const unread = client && !d.readAt
  useEffect(() => {
    const el = box.current
    if (!el || !unread) return undefined
    let timer
    // 긴 글은 화면에 절반이 안 들어올 수 있어서, 조금이라도 1초 넘게 보이면 읽은 거예요
    const io = new IntersectionObserver((entries) => {
      clearTimeout(timer)
      if (!entries.at(-1).isIntersecting) return
      timer = setTimeout(() => {
        io.disconnect()
        post(`${url}/${d.id}/read`).catch(() => {})
      }, 1000)
    }, { rootMargin: '-80px 0px' })
    io.observe(el)
    return () => {
      clearTimeout(timer)
      io.disconnect()
    }
  }, [unread, url, d.id])
  const text = devlogText(d)
  const edited = new Date(d.updatedAt) > new Date(d.sharedAt) // 올릴 때는 둘이 같아요

  return (
    <div className="nw-item" ref={box}>
      <p className="nw-meta">
        <time dateTime={d.sharedAt} title={`${d.authorName || '전문가'} · ${formatFull(d.sharedAt)}`}>{when(d.sharedAt)}</time>
        {edited && <span title={formatFull(d.updatedAt)}>수정됨 · {when(d.updatedAt)}</span>}
        {unread && <span className="pill accent">{edited ? '내용이 바뀌었어요' : '새로 올라왔어요'}</span>}
        {!client && <span className="nw-read" title={d.readAt ? `${formatFull(d.readAt)}에 읽었어요` : undefined}>{d.readAt ? '의뢰인이 읽었어요' : '아직 안 읽었어요'}</span>}
      </p>
      {text && <p className="nw-text">{text}</p>}
      {d.photos.length > 0 && (
        <div className={`nw-photos${d.photos.length === 1 ? ' is-one' : ''}`}>
          {d.photos.map((p, i) => (
            <button key={p} type="button" aria-label={`사진 ${i + 1} 크게 보기`} onClick={() => setViewing(p)}><img src={p} alt="" loading="lazy" /></button>
          ))}
        </div>
      )}
      {viewing && <ImageViewer url={viewing} name="작업 사진" onClose={() => setViewing(null)} />}
      {d.links.length > 0 && (
        <p className="ct-log-links">
          {d.links.map((l) => (
            <a key={l.url} href={l.url} target="_blank" rel="noopener noreferrer"><Icon name="link" size={13} /> {l.label || l.url}</a>
          ))}
        </p>
      )}
      {d.nextPlan && <div className="nw-next"><b>다음에 할 일</b><p>{d.nextPlan}</p></div>}
      {d.question && (
        <div className={`ct-log-ask${d.answer ? ' is-done' : ''}`}>
          <b>{client ? '전문가가 물어봤어요' : '의뢰인에게 물어봤어요'}</b>
          <p>{d.question}</p>
          {d.answer ? (
            <p className="ct-log-answer"><b>{client ? '내 답' : '의뢰인 답'}</b> {d.answer} <span className="muted small">{when(d.answeredAt)}</span></p>
          ) : client ? (
            <form onSubmit={(e) => {
              e.preventDefault()
              run(`ans-${d.id}`, () => post(`${url}/${d.id}/answer`, { answer }), '답을 보냈어요. 채팅에도 남았어요.')
            }}>
              <input value={answer} maxLength={2000} placeholder="답을 적어 주세요" aria-label="답" onChange={(e) => setAnswer(e.target.value)} />
              <button type="submit" className="btn btn-primary btn-sm" disabled={!answer.trim() || !!busy}>답하기</button>
            </form>
          ) : <p className="muted small">답을 기다리고 있어요</p>}
        </div>
      )}
    </div>
  )
}

/** 저장해 둔 글 한 줄 */
function DraftRow({ d, url, busy, run, onOpen }) {
  const remove = async () => {
    if (await askConfirm({ title: '저장해 둔 글 지우기', description: '아직 올리지 않은 이 글을 지울까요?', confirmText: '지우기', danger: true })) {
      run(`del-${d.id}`, () => del(`${url}/${d.id}`), '지웠어요.')
    }
  }
  return (
    <li>
      <span className="pill warn">{d.aiDrafted ? 'AI가 쓴 글' : '저장해 둔 글'}</span>
      <b>{d.title}</b>
      <button type="button" className="btn btn-ghost btn-sm" disabled={!!busy} onClick={remove}>지우기</button>
      <button type="button" className="btn btn-surface btn-sm" disabled={!!busy} onClick={onOpen}>이어 쓰기</button>
    </li>
  )
}

/** 지금 상황 쓰는 칸: 사진 + 글 한 칸. 링크는 눌러서 펼쳐요. 이미 올린 것(SHARED)을 넘기면 새로 만들지 않고 그것을 고쳐요 */
function Writer({ url, log, items, busy, run, clientName, onAi, onDirty, onDone, onClose }) {
  const [f, setF] = useState(() => ({
    text: log ? devlogText(log) : '',
    photos: log?.photos ?? [],
    nextPlan: log?.nextPlan ?? '',
    links: log?.links ?? [],
  }))
  const editing = log?.status === 'SHARED'
  const [showLinks, setShowLinks] = useState(!!log?.links?.length)
  const [uploading, setUploading] = useState(0)
  const [photoError, setPhotoError] = useState('')
  const [over, setOver] = useState(false)
  const input = useRef(null)
  const savedId = useRef(log?.id ?? null) // 저장까지 됐는데 보내기만 실패했을 때, 다시 눌러도 두 개가 되지 않게
  const links = f.links.map((l) => ({ ...l, url: withHttps(l.url) })).filter((l) => l.url)
  const title = devlogTitle({ ...f, links })
  const patch = (next) => {
    onDirty(true)
    setF((x) => ({ ...x, ...(typeof next === 'function' ? next(x) : next) }))
  }

  /** 여러 장을 한꺼번에: 고르기 · 끌어 놓기 · 붙여 넣기 */
  const addPhotos = async (files) => {
    const list = [...files].filter((x) => x.type.startsWith('image/'))
    if (!list.length || uploading) return
    const room = PHOTO_MAX - f.photos.length
    const good = list.filter((x) => PHOTO_TYPES.includes(x.type) && x.size <= PHOTO_BYTES)
    const problems = []
    if (good.length < list.length) problems.push('PNG·JPG·GIF·WEBP, 5MB 까지만 올릴 수 있어요.')
    if (good.length > room) problems.push(`사진은 ${PHOTO_MAX}장까지 보낼 수 있어요.`)
    setPhotoError(problems.join(' '))
    const picked = good.slice(0, room)
    setUploading(picked.length)
    for (const file of picked) {
      try {
        const r = await upload('/api/market/images', file).promise
        patch((x) => ({ photos: [...x.photos, r.url] }))
      } catch (e) {
        setPhotoError(e.message)
      }
      setUploading((n) => n - 1)
    }
  }

  const save = async () => {
    const period = log?.id ? { periodStart: log.periodStart, periodEnd: log.periodEnd } : devlogPeriod(items)
    const body = { ...period, title, body: f.text, nextPlan: f.nextPlan, photos: f.photos, links }
    if (savedId.current) await put(`${url}/${savedId.current}`, body)
    else savedId.current = (await post(url, body)).id
  }
  const send = async () => {
    if (await run('send', async () => {
      await save()
      if (!editing) await post(`${url}/${savedId.current}/share`)
    }, editing ? '수정했어요. 의뢰인에게도 바뀐 내용이 보여요.' : '올렸어요. 의뢰인에게 알림이 갔어요.')) onDone()
  }
  const keep = async () => {
    if (await run('keep', save, '저장해 뒀어요. 의뢰인에게는 아직 안 보여요.')) onDone()
  }
  const wait = !!busy || uploading > 0

  return (
    <form className={`nw-write${over ? ' is-over' : ''}`} aria-label={editing ? '지금 상황 수정하기' : '지금 상황 올리기'} onSubmit={(e) => { e.preventDefault(); if (title && !wait) send() }}
      onDragOver={(e) => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); setOver(true) } }}
      onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setOver(false) }}
      onDrop={(e) => { e.preventDefault(); setOver(false); addPhotos(e.dataTransfer.files) }}>
      <textarea className="mk-bare" rows={3} value={f.text} maxLength={5000} aria-label="지금 상황"
        placeholder="어디까지 됐나요? 예: 예약 화면까지 됐어요"
        onChange={(e) => patch({ text: e.target.value })}
        onPaste={(e) => { if ([...e.clipboardData.files].some((x) => x.type.startsWith('image/'))) { e.preventDefault(); addPhotos(e.clipboardData.files) } }} />

      <div className="nw-pics">
        {f.photos.map((p) => (
          <span key={p} className="nw-pic">
            <img src={p} alt="" />
            <button type="button" aria-label="사진 빼기" onClick={() => patch((x) => ({ photos: x.photos.filter((y) => y !== p) }))}><Icon name="close" size={13} /></button>
          </span>
        ))}
        {Array.from({ length: uploading }, (_, i) => <span key={`up-${i}`} className="nw-pic is-up" aria-hidden="true" />)}
        {f.photos.length + uploading < PHOTO_MAX && (
          <button type="button" className="nw-add" disabled={uploading > 0} onClick={() => input.current?.click()}>
            <Icon name="image" size={18} />{uploading > 0 ? '올리는 중' : '사진'}
          </button>
        )}
      </div>
      <input ref={input} type="file" hidden multiple accept={PHOTO_TYPES.join(',')}
        onChange={(e) => { addPhotos([...e.target.files]); e.target.value = '' }} />
      {photoError && <p className="nw-warn" role="alert">{photoError}</p>}

      {!!log?.nextPlan && (
        <label className="field"><span>다음에 할 일</span>
          <textarea rows={2} value={f.nextPlan} maxLength={2000} placeholder="예: 결제를 붙일 차례예요" onChange={(e) => patch({ nextPlan: e.target.value })} />
        </label>
      )}
      {showLinks && (
        <div className="field"><span>링크 <em className="muted small">비공개 노션은 의뢰인이 못 열어요</em></span>
          {(f.links.length ? f.links : [{ label: '', url: '' }]).map((l, i, all) => {
            const edit = (part) => patch({ links: all.map((y, j) => (j === i ? { ...y, ...part } : y)) })
            return (
              <div key={i} className="row ct-log-link-row">
                <input value={l.label ?? ''} maxLength={100} placeholder="이름 (안 써도 돼요)" aria-label="링크 이름" onChange={(e) => edit({ label: e.target.value })} />
                <input className="grow" value={l.url} placeholder="https://" aria-label="링크 주소" onChange={(e) => edit({ url: e.target.value })} {...tidyUrl(l.url, (v) => edit({ url: v }))} />
                {all.length > 1 && <button type="button" className="icon-btn" aria-label="링크 빼기" onClick={() => patch({ links: all.filter((_, j) => j !== i) })}><Icon name="close" size={14} /></button>}
              </div>
            )
          })}
          {f.links.length > 0 && f.links.length < 10 && (
            <button type="button" className="btn btn-ghost btn-sm ct-log-add" onClick={() => patch((x) => ({ links: [...x.links, { label: '', url: '' }] }))}><Icon name="plus" size={13} /> 링크 더하기</button>
          )}
        </div>
      )}

      <div className="nw-bar">
        {!showLinks && <button type="button" className="nw-chip" onClick={() => setShowLinks(true)}><Icon name="plus" size={13} />링크</button>}
        {!editing && <button type="button" className="nw-chip" disabled={wait} onClick={onAi}><Icon name="sparkles" size={13} />{busy === 'ai' ? 'AI 가 쓰는 중…' : 'AI로 채우기'}</button>}
        <span className="grow" />
        {title && !editing
          ? <button type="button" className="btn btn-ghost" disabled={wait} onClick={keep}>{busy === 'keep' ? '저장 중…' : '저장해 두기'}</button>
          : <button type="button" className="btn btn-ghost" disabled={wait} onClick={onClose}>닫기</button>}
        <button type="submit" className="btn btn-primary" disabled={wait || !title}>{busy === 'send' ? (editing ? '저장 중…' : '올리는 중…') : editing ? '수정 저장' : '올리기'}</button>
      </div>
      <p className="nw-who"><Icon name="lock" size={13} /> {clientName || '의뢰인'} 님에게만 보여요. {editing ? '고치면 "수정됨" 표시가 붙어요.' : '올린 뒤에도 고칠 수 있고, 새로 올리면 전에 올린 것은 지난 상황으로 남아요.'}</p>
    </form>
  )
}
