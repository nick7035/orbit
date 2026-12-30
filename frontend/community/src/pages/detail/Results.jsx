import AuthorLink from '../../components/AuthorLink.jsx'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useLoginUser } from '../../../../src/auth.js'
import { deleteMyResult, listResults, saveMyResult } from '../../client.js'
import LoadState from '../../components/LoadState.jsx'
import NicknameDialog from '../../components/NicknameDialog.jsx'
import { MODELS, modelsFor, TOOLS } from '../../lib/catalog.js'
import { EFFORTS, FIELD, nameOf } from '../../lib/labels.js'
import { linkProblem, loginUrl, safeHref } from '../../lib/links.js'
import { keep, keptKey, readKept, removeKept } from '../../lib/kept.js'
import { reconcilePhotos } from '../../lib/photos.js'
import { useLoad } from '../../lib/useLoad.js'
import { Choice, FormContext } from '../edit/Field.jsx'
import { COUNT_MAX, TAG_MAX } from '../edit/form.js'
import TagField from '../edit/TagField.jsx'
import { PhotoPicker, ResultCover, toPicked } from './ResultPhotos.jsx'
import ReportDialog, { wasReported } from './ReportDialog.jsx'
import { whenText } from '../list/RecipeCard.jsx'
import { tidyUrl, withHttps } from '../../../../src/lib/webUrl.js'

const URL_MAX = 500
const NOTE_MAX = 100

/** 주소에서 보여 줄 이름 (todo.example.com). 못 읽으면 null */
function hostOf(href) {
  try {
    return new URL(href).host
  } catch {
    return null
  }
}

/**
 * "이 설계도로 만들었어요". 설계도를 발사한 사람이 만든 결과물 (질문 바로 위).
 * 0개면 올릴 수 있는 사람에게만 보여요. 못 불러와도 설계도 화면은 그대로이고, 이 칸 안에서만 "다시 시도"를 보여요.
 *
 * @param reloadKey 바뀌면 처음부터 다시 불러와요 (발사를 마치면 canAdd 가 바뀌어요)
 * @param onLoaded  처음 응답과 새로 받기가 끝날 때마다 알려 줘요
 * @param onShown   칸이 보이는지 알려 줘요 (바로 가기에 넣을지)
 * @param asked     "결과물 올리기" 주소로 들어왔어요. 올릴 수 없으면 왜인지 알려 줘요
 * @param mine      내 설계도인지
 */
export default function Results({ recipeId, recipeHidden, reloadKey = 0, onShown, onLoaded, asked = false, mine = false }) {
  const user = useLoginUser()
  const { data, error, retry } = useLoad(() => listResults(recipeId, 0), `${recipeId}/${user?.id}`)
  // 올리거나 지운 뒤 새로 받은 첫 쪽. 다시 불러오는 동안 목록이 깜빡이지 않게 따로 둬요
  const [fresh, setFresh] = useState(null)
  const [more, setMore] = useState({ items: [], page: 0, hasNext: null }) // "더 보기"로 받은 뒷부분
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreFail, setMoreFail] = useState('')
  const [editing, setEditing] = useState(null) // 쓰는 창: { siteUrl, note, images, tools, models, effort } (새로 올리면 빈 값)
  const [removing, setRemoving] = useState(false)
  const [reporting, setReporting] = useState(null) // 신고 창을 연 결과물 id
  const [reportedNow, setReportedNow] = useState(() => new Set())

  // 늦게 온 예전 응답(더 보기 포함)은 버려요. 섞이면 가운데가 빠진 목록이 돼요
  const turn = useRef(0)

  // 다른 설계도 · 다른 사람으로 바뀌면 처음부터 받아요
  useEffect(() => {
    turn.current += 1
    setFresh(null)
    setEditing(null)
    setMore({ items: [], page: 0, hasNext: null })
  }, [recipeId, user?.id])

  // 쓰거나 지운 것은 이미 서버에 들어갔어요. 목록만 못 받았으면 조용히 넘어가요 (새로고침하면 보여요)
  const reload = () => {
    const mine = ++turn.current
    return listResults(recipeId, 0).then((page) => {
      if (mine !== turn.current) return
      setFresh(page)
      setMore({ items: [], page: 0, hasNext: null })
    }, () => {})
  }

  // 발사를 마치면 보이던 목록을 둔 채로 새로 받아요 (canAdd 가 바뀌어요)
  const lastReload = useRef(reloadKey)
  useEffect(() => {
    if (lastReload.current === reloadKey) return
    lastReload.current = reloadKey
    reload().then(() => onLoaded?.())
    // reload 는 그릴 때마다 새로 만들어져요. 다시 부를지는 reloadKey 로만 정해요
  }, [reloadKey])

  useEffect(() => {
    if (data || error) onLoaded?.()
  }, [data, error, onLoaded])

  const first = fresh ?? data
  const guide = asked && !!first && !first.canAdd && !first.mine && !recipeHidden
  const shown = !!first && (first.total > 0 || first.canAdd || !!first.mine || guide)
  const visible = shown || (!!error && error.status !== 404)
  useEffect(() => {
    onShown?.(visible)
  }, [visible, onShown])

  const loadMore = async () => {
    if (loadingMore) return
    setLoadingMore(true)
    setMoreFail('')
    const mine = turn.current
    try {
      const page = await listResults(recipeId, more.page + 1)
      if (mine !== turn.current) return
      setMore((cur) => ({ items: [...cur.items, ...page.items], page: cur.page + 1, hasNext: page.hasNext }))
    } catch (e) {
      if (mine === turn.current) setMoreFail(`더 불러오지 못했어요. ${e.message}`)
    } finally {
      setLoadingMore(false)
    }
  }

  const remove = async (mine) => {
    if (removing) return
    const ask = mine.hidden
      ? '이 결과물을 삭제할까요? 운영자가 숨긴 결과물이라, 삭제하면 이 설계도에는 다시 올릴 수 없어요.'
      : '이 결과물을 삭제할까요?'
    if (!window.confirm(ask)) return
    setRemoving(true)
    try {
      await deleteMyResult(recipeId, mine.id)
      await reload()
    } catch (e) {
      if (e.status === 404) {
        await reload()
        window.alert('다른 곳에서 이미 지운 결과물이에요. 목록을 새로 받았어요.')
      } else if (e.status !== 401) window.alert(`삭제하지 못했어요. ${e.message}`)
    } finally {
      setRemoving(false)
    }
  }

  if (!visible) return null
  if (!first) {
    return (
      <section id="cm-sec-results" className="cm-panel cm-section cm-results" aria-labelledby="cm-results-title">
        <h2 id="cm-results-title">이 설계도로 만들었어요</h2>
        <LoadState error={error} retry={retry} />
      </section>
    )
  }

  // 첫 쪽과 뒷부분이 겹치면(그 사이 새로 올라오면) 한 번만 보여요
  const seen = new Set()
  const items = [...first.items, ...more.items].filter((x) => !seen.has(x.id) && seen.add(x.id))
  const hasNext = more.hasNext ?? first.hasNext
  const edit = (x) => setEditing({
    userId: user.id, updatedAt: x.updatedAt, siteUrl: x.siteUrl, note: x.note, images: x.images, tools: x.tools ?? [], models: x.models ?? [], effort: x.effort ?? '',
  })
  // 아직 목록에 없는 내 결과물은 맨 위에 따로 보여요
  const mineApart = first.mine && !items.some((x) => x.id === first.mine.id) ? first.mine : null

  return (
    <section id="cm-sec-results" className="cm-panel cm-section cm-results" aria-labelledby="cm-results-title">
      <div className="cm-results-head">
        <h2 id="cm-results-title">이 설계도로 만들었어요</h2>
        {first.canAdd && (
          <button type="button" className="btn btn-primary btn-sm" onClick={() => setEditing({ userId: user.id, siteUrl: '', note: '', images: [], tools: [], models: [], effort: '' })}>
            결과물 올리기
          </button>
        )}
      </div>
      {first.canAdd && items.length === 0 && (
        <p className="cm-muted cm-empty">이 설계도로 만든 것이 있다면 주소와 바꾸거나 더한 점, 사진을 남겨 주세요. 다른 사람이 발사하기 전에 참고해요.</p>
      )}

      {guide && !user && (
        <>
          <p className="cm-muted cm-empty">발사한 계정으로 로그인하면 만든 것을 올릴 수 있어요</p>
          {/* 로그인하고 이 칸으로 돌아오게 해시를 붙여요 */}
          <p className="cm-empty"><a className="btn btn-primary btn-sm" href={loginUrl('#cm-sec-results')}>로그인</a></p>
        </>
      )}
      {guide && user && (
        <p className="cm-muted cm-empty">
          {mine ? '내 설계도에는 결과물을 올릴 수 없어요' : '지금 계정으로는 올릴 수 없어요. 결과물은 이 설계도를 발사한 사람만 올릴 수 있어요'}
        </p>
      )}

      {(mineApart || items.length > 0) && (
        <ul className="cm-results-list">
          {mineApart && (
            <li><ResultCard x={mineApart} removing={removing} onEdit={!recipeHidden && (() => edit(mineApart))} onRemove={() => remove(mineApart)} /></li>
          )}
          {items.map((x) => (
            <li key={x.id}>
              <ResultCard
                x={x}
                removing={removing}
                onEdit={!recipeHidden && (() => edit(x))}
                onRemove={() => remove(x)}
                report={user && !recipeHidden && !x.mine && !x.hidden
                  ? { done: reportedNow.has(x.id) || wasReported(x.id, 'result'), open: () => setReporting(x.id) }
                  : null}
              />
            </li>
          ))}
        </ul>
      )}

      {hasNext && (
        <p className="cm-results-more">
          <button type="button" className="btn btn-secondary btn-sm" disabled={loadingMore} onClick={loadMore}>
            {loadingMore ? '불러오는 중…' : '더 보기'}
          </button>
        </p>
      )}
      {moreFail && <p className="cm-error" role="alert">{moreFail}</p>}

      {editing && editing.userId === user?.id && (
        <ResultDialog
          recipeId={recipeId}
          initial={editing}
          editing={!!first.mine}
          onSave={async (form) => {
            await saveMyResult(recipeId, form)
            await reload()
          }}
          onClose={() => setEditing(null)}
        />
      )}
      {reporting && (
        <ReportDialog
          kind="result"
          id={reporting}
          onDone={() => setReportedNow((cur) => new Set(cur).add(reporting))}
          onClose={() => setReporting(null)}
        />
      )}
    </section>
  )
}

function ResultCard({ x, removing, onEdit, onRemove, report }) {
  const href = safeHref(x.siteUrl)
  const host = href && hostOf(href)
  return (
    <article className={`cm-result-card${x.hidden ? ' is-hidden' : ''}`}>
      {x.hidden && <p className="cm-result-hidden">{x.mine ? '운영자가 숨겼어요. 다른 사람에게는 안 보여요.' : '숨김'}</p>}
      {x.images?.length > 0 && <ResultCover images={x.images} note={x.note} />}
      <p className="cm-result-note">{x.note}</p>
      <ResultTags x={x} />
      <p className="cm-comment-meta cm-result-meta">
        <AuthorLink author={x.author} /> · <time dateTime={x.createdAt}>{whenText(x.createdAt)}</time>
        {x.mine && (
          <span className="cm-result-mine">
            {onEdit && !x.hidden && <button type="button" className="cm-link-button" onClick={onEdit}>수정</button>}
            <button type="button" className="cm-link-button" disabled={removing} onClick={onRemove}>
              {removing ? '삭제 중…' : '삭제'}
            </button>
          </span>
        )}
        {report && (
          <button type="button" className="cm-link-button cm-comment-report" disabled={report.done} onClick={report.open}>
            {report.done ? '신고함' : '신고'}
          </button>
        )}
      </p>
      {href && (
        <a className="cm-result-open" href={href} target="_blank" rel="noopener noreferrer nofollow">
          <span className="cm-result-host">{host ?? href}</span>
          <span className="cm-result-open-label">사이트 열기 <span aria-hidden="true">↗</span></span>
        </a>
      )}
    </article>
  )
}

/** 사용한 도구 · 모델 · 생각 깊이. 하나도 안 골랐으면 아무것도 안 보여요 */
function ResultTags({ x }) {
  const tools = x.tools ?? []
  const models = x.models ?? []
  if (tools.length === 0 && models.length === 0 && !x.effort) return null
  return (
    <ul className="cm-tags cm-result-tags" aria-label="사용한 도구 · 모델 · 생각 깊이">
      {tools.map((name) => <li key={`t-${name}`}><span className="cm-tag is-tool">{name}</span></li>)}
      {models.map((name) => <li key={`m-${name}`}><span className="cm-tag">{name}</span></li>)}
      {x.effort && <li><span className="cm-tag">생각 깊이 {nameOf(EFFORTS, x.effort)}</span></li>}
    </ul>
  )
}

/** 주소 · 바꾸거나 더한 점(note) · 도구 · 모델 · 생각 깊이 · 사진을 쓰는 창. 실패해도 쓴 것은 남겨 둬요 */
function ResultDialog({ recipeId, initial, editing, onSave, onClose }) {
  const dialog = useRef(null)
  const [key] = useState(() => keptKey(initial.userId, recipeId, 'result'))
  const [restored] = useState(() => readKept(key))
  const [base, setBase] = useState(initial.updatedAt)
  const [conflict, setConflict] = useState(false)
  const [original] = useState(() => ({
    siteUrl: initial.siteUrl, note: initial.note, tools: initial.tools, models: initial.models, effort: initial.effort,
  }))
  const start = restored ?? original
  const [siteUrl, setSiteUrl] = useState(start.siteUrl)
  const [note, setNote] = useState(start.note)
  const [photos, setPhotos] = useState(() => toPicked(initial.images))
  const [used, setUsed] = useState({ tools: start.tools, models: start.models, effort: start.effort })

  useEffect(() => {
    const value = { siteUrl, note, ...used }
    if (JSON.stringify(value) === JSON.stringify(original)) removeKept(key)
    else keep(key, value)
  }, [key, siteUrl, note, used, original])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [asking, setAsking] = useState(false) // 닉네임 창

  useEffect(() => {
    const el = dialog.current
    if (!el.open) el.showModal()
  }, [])

  // 설계도 쓰는 화면의 고르기 칸(TagField · Choice)을 그대로 써요. 잘못된 곳은 창 아래에 한 번에 보여 줘요
  const fields = useMemo(() => ({
    form: used,
    change: (field, value) => {
      setUsed((cur) => ({ ...cur, [field]: value }))
      setError('')
    },
    notesOf: () => [],
  }), [used])

  const send = async (overwrite = false) => {
    const url = withHttps(siteUrl)
    const text = note.trim()
    if (!url) return setError('사이트 주소를 써 주세요.')
    const problem = linkProblem(url)
    if (problem) return setError(problem)
    if (!text) return setError('무엇을 바꾸거나 더했는지 써 주세요.')
    if (used.tools.length === 0) return setError('사용한 도구를 하나 이상 골라 주세요.')
    if (used.models.length === 0) return setError('사용 모델을 하나 이상 골라 주세요.')
    if (!used.effort) return setError('생각 깊이를 골라 주세요.')
    for (const field of ['tools', 'models']) {
      if (used[field].length > COUNT_MAX[field]) return setError(`${FIELD[field]}: ${COUNT_MAX[field]}개까지 고를 수 있어요.`)
      if (used[field].some((name) => name.length > TAG_MAX)) return setError(`${FIELD[field]}: 이름은 ${TAG_MAX}자까지 쓸 수 있어요.`)
    }
    if (photos.some((p) => p.status === 'uploading')) return setError('사진을 올리는 중이에요. 다 올라간 뒤 다시 눌러 주세요.')
    if (photos.some((p) => p.status === 'failed')) return setError('올리지 못한 사진이 있어요. 다시 올리거나 빼 주세요.')
    setBusy(true)
    setError('')
    try {
      let picked = photos
      let baseUpdatedAt = base
      if (overwrite) {
        const { mine } = await listResults(recipeId, 0)
        picked = reconcilePhotos(photos, new Set(initial.images.map((p) => p.token)), mine?.images)
        setPhotos(picked)
        baseUpdatedAt = mine?.updatedAt
        setBase(baseUpdatedAt)
      }
      await onSave({ siteUrl: url, note: text, imageTokens: picked.map((p) => p.token), ...used, baseUpdatedAt })
      removeKept(key)
      dialog.current?.close()
    } catch (err) {
      if (err.code === 'COMMUNITY_EDIT_CONFLICT') {
        setConflict(true)
      } else if (err.code === 'COMMUNITY_NICKNAME_REQUIRED') {
        setAsking(true) // 정하면 이어서 올려요
      } else if (err.status !== 401) {
        // 비밀 키는 "1번째 줄에 GitHub 토큰…" 처럼 어디인지가 fields 에 와요
        const reasons = (err.fields ?? []).map((f) => f.reason).filter(Boolean)
        setError(reasons.length > 0 ? reasons.join(' ') : `올리지 못했어요. ${err.message}`)
      }
    } finally {
      setBusy(false)
    }
  }

  const submit = (e) => {
    e.preventDefault()
    if (!busy) send()
  }

  return (
    <>
      <dialog
        ref={dialog}
        className="cm-report cm-result-dialog"
        aria-labelledby="cm-result-dialog-title"
        onCancel={(e) => busy && e.preventDefault()}
        // Esc 로 닫은 것은 실수일 수 있어서 쓰던 글을 남겨요. 지우는 건 "취소"를 누르거나 올렸을 때만
        onClose={onClose}
      >
        <h2 id="cm-result-dialog-title">{editing ? '결과물 수정' : '결과물 올리기'}</h2>
        <p>이 설계도로 만든 사이트를 알려 주세요. 닉네임과 함께 누구나 볼 수 있어요.</p>
        {restored && <p role="status">쓰던 내용을 불러왔어요. 새로 고른 사진은 다시 골라 주세요.</p>}
        <form onSubmit={submit} noValidate>
          <label htmlFor="cm-result-url" className="cm-report-label">사이트 주소<span className="cm-edit-required"> 필수</span></label>
          <input
            id="cm-result-url"
            type="url"
            inputMode="url"
            autoComplete="url"
            placeholder="https://"
            maxLength={URL_MAX}
            value={siteUrl}
            onChange={(e) => {
              setSiteUrl(e.target.value)
              setError('')
            }}
            {...tidyUrl(siteUrl, setSiteUrl)}
            autoFocus
          />
          <label htmlFor="cm-result-note" className="cm-report-label">무엇을 바꾸거나 더했나요?<span className="cm-edit-required"> 필수</span></label>
          <input
            id="cm-result-note"
            type="text"
            maxLength={NOTE_MAX}
            placeholder="예: 콤보 점수를 넣고 바닷속으로 바꿨어요"
            aria-describedby="cm-result-note-hint"
            value={note}
            onChange={(e) => {
              setNote(e.target.value)
              setError('')
            }}
          />
          <p className="cm-report-count">{[...note].length}/{NOTE_MAX}</p>
          <p id="cm-result-note-hint" className="cm-edit-hint">원본 그대로 만들었다면 "그대로 따라 만들었어요"라고 적어도 돼요.</p>
          <FormContext.Provider value={fields}>
            <TagField field="tools" label={FIELD.tools} required suggestions={TOOLS} />
            <TagField field="models" label={FIELD.models} required suggestions={modelsFor(used.tools)} known={MODELS} />
            <Choice field="effort" label={FIELD.effort} required options={EFFORTS} />
          </FormContext.Provider>
          <PhotoPicker
            photos={photos}
            setPhotos={(next) => {
              setPhotos(next)
              setError('')
            }}
            disabled={busy}
          />
          {error && <p className="cm-report-error" role="alert">{error}</p>}
          {conflict && (
            <div className="cm-edit-notice cm-edit-conflict" role="alert">
              <p>다른 곳에서 먼저 올리거나 고친 결과물이 있어요. 그대로 저장하면 그 내용이 사라져요.</p>
              <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={() => send(true)}>그래도 저장</button>
            </div>
          )}
          <div className="cm-report-buttons">
            <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { removeKept(key); dialog.current.close() }}>취소</button>
            <button type="submit" className="btn btn-primary" disabled={busy}>{busy ? '올리는 중…' : editing ? '수정' : '올리기'}</button>
          </div>
        </form>
      </dialog>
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
