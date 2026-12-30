import AuthorLink from '../../components/AuthorLink.jsx'
import { useEffect, useRef, useState } from 'react'
import { keep, keptKey, readKept, removeKept } from '../../lib/kept.js'
import { useLoginUser } from '../../../../src/auth.js'
import { addComment, deleteComment, listComments } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import NicknameDialog from '../../components/NicknameDialog.jsx'
import { loginUrl } from '../../lib/links.js'
import { useLoad } from '../../lib/useLoad.js'
import ReportDialog, { wasReported } from './ReportDialog.jsx'
import { whenText } from '../list/RecipeCard.jsx'

const MAX = 1000
// 올리는 중인 글: 저장 이름 → 요청. 올리는 사이 다른 화면에 갔다 와도 그 칸이 끝까지 기다려요
const sending = new Map()

/**
 * 질문과 답글 (답글은 한 단계만)
 *
 * @param reloadKey 바뀌면 보이던 목록을 둔 채로 새로 받아요 (알림을 눌렀을 때)
 * @param onLoaded  처음 응답과 새로 받기가 끝날 때마다 알려 줘요
 */
export default function Comments({ recipeId, recipeHidden, canWrite, reloadKey = 0, onLoaded }) {
  const user = useLoginUser()
  const { data, error, retry } = useLoad(() => listComments(recipeId), `${recipeId}/${user?.id}`)
  // 쓰거나 지운 뒤 새로 받은 목록. 다시 불러오는 동안 목록이 깜빡이지 않게 따로 둬요
  const [fresh, setFresh] = useState(null)
  const [replyTo, setReplyTo] = useState(null)
  const [removing, setRemoving] = useState(null) // 지우는 중인 글의 id (두 번 눌러도 한 번만)
  const [reporting, setReporting] = useState(null) // 신고 창을 연 글 { id, kind }
  const [reportedNow, setReportedNow] = useState(() => new Set()) // 이번 화면에서 신고한 글 (기록은 ReportDialog 가 해요)
  const list = fresh ?? data

  // 쓰거나 지운 것은 이미 서버에 들어갔어요. 목록만 못 받았으면 조용히 넘어가요 (새로고침하면 보여요)
  const turn = useRef(0) // 늦게 온 예전 응답은 버려요
  const reload = () => {
    const mine = ++turn.current
    return listComments(recipeId).then((next) => { if (mine === turn.current) setFresh(next) }, () => {})
  }

  useEffect(() => {
    if (data || error) onLoaded?.()
  }, [data, error, onLoaded])
  const lastReload = useRef(reloadKey)
  useEffect(() => {
    if (lastReload.current === reloadKey) return
    lastReload.current = reloadKey
    reload().then(() => onLoaded?.())
    // reload 는 그릴 때마다 새로 만들어져요. 다시 부를지는 reloadKey 로만 정해요
  }, [reloadKey])

  const remove = async (c) => {
    if (removing) return
    // 답글에는 replies 칸이 없어요
    const question = Array.isArray(c.replies)
    const ask = !question ? '이 답글을 삭제할까요?' : c.replies.length > 0 ? '이 질문을 삭제할까요? 답글은 남아요.' : '이 질문을 삭제할까요?'
    if (!window.confirm(ask)) return
    setRemoving(c.id)
    try {
      await deleteComment(c.id)
      if (replyTo === c.id) setReplyTo(null) // 지운 질문에는 답글을 달 수 없어요
      await reload()
    } catch (e) {
      if (e.status !== 401) window.alert(`삭제하지 못했어요. ${e.message}`)
    } finally {
      setRemoving(null)
    }
  }

  // 남이 쓴, 보이는 질문 · 답글만 신고할 수 있어요 (내 글 · 지운 글 · 숨긴 글은 안 돼요)
  const reportOf = (c, kind) => {
    if (recipeHidden || !user || c.mine || c.deleted || c.hidden) return null
    const done = reportedNow.has(c.id) || wasReported(c.id, kind)
    return { done, open: () => setReporting({ id: c.id, kind }) }
  }

  const count = list ? list.reduce((n, c) => n + (c.deleted || c.hidden ? 0 : 1) + c.replies.filter((x) => !x.deleted && !x.hidden).length, 0) : null

  return (
    <section id="cm-sec-comments" className="cm-panel cm-section cm-comments" aria-labelledby="cm-comments-title">
      <h2 id="cm-comments-title">질문{count ? ` ${count}` : ''}</h2>

      {!canWrite ? <p className="cm-muted">숨긴 설계도에는 질문을 남길 수 없어요.</p> : user ? (
        <CommentForm
          key={user.id}
          storageKey={keptKey(user.id, recipeId, 'question')}
          placeholder="만든 사람에게 궁금한 걸 물어보세요"
          submitLabel="질문 남기기"
          onSubmit={(body) => addComment(recipeId, { body })}
          onSent={reload}
        />
      ) : (
        <p className="cm-login-ask">
          <a className="btn btn-secondary btn-sm" href={loginUrl()}>로그인하고 질문하기</a>
        </p>
      )}

      {!list ? (
        error?.status === 404 ? null : <LoadState error={error} retry={retry} />
      ) : list.length === 0 ? (
        <p className="cm-muted cm-empty">아직 질문이 없어요.</p>
      ) : (
        <ul className="cm-thread">
          {list.map((c) => (
            <li key={c.id}>
              <Comment c={c} onDelete={remove} removing={removing} report={reportOf(c, 'question')} onReply={canWrite && user && !c.deleted && !c.hidden ? () => {
                if (replyTo === c.id) removeKept(keptKey(user.id, recipeId, c.id))
                setReplyTo(replyTo === c.id ? null : c.id)
              } : null} />
              {(c.replies.length > 0 || replyTo === c.id) && (
                <ul className="cm-replies">
                  {c.replies.map((x) => (
                    <li key={x.id}><Comment c={x} onDelete={remove} removing={removing} report={reportOf(x, 'reply')} /></li>
                  ))}
                  {canWrite && user && replyTo === c.id && (
                    <li>
                      <CommentForm
                        key={user.id}
                        storageKey={keptKey(user.id, recipeId, c.id)}
                        autoFocus
                        placeholder={`${c.author?.nickname ?? ''}님에게 답글`}
                        submitLabel="답글 달기"
                        onCancel={() => setReplyTo(null)}
                        onSubmit={(body) => addComment(recipeId, { body, parentId: c.id })}
                        onSent={() => {
                          setReplyTo(null)
                          return reload()
                        }}
                      />
                    </li>
                  )}
                </ul>
              )}
            </li>
          ))}
        </ul>
      )}
      {reporting && (
        <ReportDialog
          kind={reporting.kind}
          id={reporting.id}
          onDone={() => setReportedNow((cur) => new Set(cur).add(reporting.id))}
          onClose={() => setReporting(null)}
        />
      )}
    </section>
  )
}

function Comment({ c, onDelete, onReply, removing, report }) {
  if (c.deleted) return <p className="cm-comment cm-comment-deleted">{Array.isArray(c.replies) ? '지운 질문이에요' : '지운 답글이에요'}</p>
  if (c.hidden && !c.author) return <p className="cm-comment cm-comment-deleted">{Array.isArray(c.replies) ? '운영자가 숨긴 질문이에요' : '운영자가 숨긴 답글이에요'}</p>
  return (
    <div className="cm-comment">
      <p className="cm-comment-meta">
        <AuthorLink author={c.author} /> · <time dateTime={c.createdAt}>{whenText(c.createdAt)}</time>
        {c.mine && (
          <button type="button" className="cm-link-button cm-comment-delete" disabled={removing === c.id} onClick={() => onDelete(c)}>
            {removing === c.id ? '삭제하는 중…' : '댓글 삭제'}
          </button>
        )}
        {report && (
          <button type="button" className="cm-link-button cm-comment-report" disabled={report.done} onClick={report.open}>
            {report.done ? '신고함' : '신고'}
          </button>
        )}
      </p>
      <CommentText text={c.body} />
      {onReply && (
        <p className="cm-comment-actions">
          <button type="button" className="cm-link-button" onClick={onReply}>답글</button>
        </p>
      )}
    </div>
  )
}

/** 이 줄 수를 넘는 질문 · 답글은 접어 둬요. detail.css 의 .cm-comment-text.is-folded 와 같아야 해요 */
const FOLD_LINES = 8

/** 화면에 보이는 줄 수로 접어요. 줄바꿈 없이 길게 쓴 글도 접히고, 화면 너비가 바뀌면 다시 세요 */
function CommentText({ text }) {
  const box = useRef(null)
  const [long, setLong] = useState(false)
  const [open, setOpen] = useState(false)

  useEffect(() => {
    const el = box.current
    const check = () => setLong(el.scrollHeight > parseFloat(getComputedStyle(el).lineHeight) * (FOLD_LINES + 0.5))
    check()
    const watch = new ResizeObserver(check)
    watch.observe(el)
    return () => watch.disconnect()
  }, [text])

  const toggle = () => {
    setOpen(!open)
    // 접으면 글 위쪽이 화면 밖에 있을 수 있어서 다시 보여 줘요
    if (open) box.current.scrollIntoView({ block: 'nearest' })
  }
  return (
    <>
      <p ref={box} className={long && !open ? 'cm-text cm-comment-text is-folded' : 'cm-text cm-comment-text'}>{text}</p>
      {long && (
        <button type="button" className="cm-link-button cm-comment-more" aria-expanded={open} onClick={toggle}>
          {open ? '접기' : '전체 보기'}
        </button>
      )}
    </>
  )
}

/** 질문 · 답글 쓰는 칸. 실패해도 쓴 글은 남겨 둬요. onSubmit: 올리기, onSent: 올라간 뒤 할 일 */
function CommentForm({ storageKey, placeholder, submitLabel, onSubmit, onSent, onCancel, autoFocus }) {
  const [key] = useState(storageKey)
  const [body, setBody] = useState(() => readKept(key) ?? '')
  const [busy, setBusy] = useState(() => sending.has(key))
  const [fail, setFail] = useState('')
  const [asking, setAsking] = useState(false) // 닉네임 창
  const text = body.trim()
  const here = useRef(true)

  /** 올리기가 끝나기를 기다려요. 그 사이 이 칸이 사라졌으면 새로 그려진 칸이 대신 기다려요 */
  const wait = async (job) => {
    setBusy(true)
    setFail('')
    try {
      await job
      if (!here.current) return
      setBody('')
      await onSent()
    } catch (err) {
      if (err.code === 'COMMUNITY_NICKNAME_REQUIRED') {
        setAsking(true) // 정하면 이 글을 이어서 올려요
      } else if (err.status !== 401) {
        // 비밀 키는 "2번째 줄에 GitHub 토큰…" 처럼 어디인지가 fields 에 와요
        const reasons = (err.fields ?? []).map((f) => f.reason).filter(Boolean)
        setFail(reasons.length > 0 ? reasons.join(' ') : `올리지 못했어요. ${err.message}`)
      }
    } finally {
      setBusy(false)
    }
  }

  const send = () => {
    if (!text || busy) return
    // 저장해 둔 글은 올라가자마자 지워요. 이 화면을 떠났어도 지워져서 두 번 올리지 않아요
    const job = onSubmit(text).then(() => removeKept(key)).finally(() => sending.delete(key))
    sending.set(key, job)
    wait(job)
  }

  useEffect(() => {
    here.current = true
    const job = sending.get(key)
    if (job) wait(job)
    else setBusy(false)
    return () => { here.current = false }
    // 처음 그릴 때 한 번만
  }, [])

  const submit = (e) => {
    e.preventDefault()
    send()
  }

  return (
    <>
    <form className="cm-comment-form" onSubmit={submit}>
      <textarea
        value={body}
        readOnly={busy}
        onChange={(e) => {
          const value = e.target.value
          setBody(value)
          if (value.trim()) keep(key, value)
          else removeKept(key)
        }}
        placeholder={placeholder}
        aria-label={placeholder}
        maxLength={MAX}
        rows={3}
        autoFocus={autoFocus}
      />
      <div className="cm-comment-form-foot">
        <span className="cm-muted">{body.length}/{MAX}</span>
        {onCancel && <button type="button" className="btn btn-ghost btn-sm" disabled={busy} onClick={() => { removeKept(key); onCancel() }}>취소</button>}
        <button type="submit" className="btn btn-primary btn-sm" disabled={!text || busy}>
          {busy ? '올리는 중…' : submitLabel}
        </button>
      </div>
      {fail && <p className="cm-error" role="alert">{fail}</p>}
    </form>
    {/* 창은 <form> 밖에 둬요 (폼이 겹치면 안 돼요) */}
    {asking && (
      <NicknameDialog
        onDone={() => {
          setAsking(false)
          send()
        }}
        onClose={() => setAsking(false)}
      />
    )}
    </>
  )
}
