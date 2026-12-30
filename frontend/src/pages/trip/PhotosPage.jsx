import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { api, authHeaders } from '../../api.js'
import { getLoginUser, logout } from '../../auth.js'
import { isComposingKey } from '../../ime.js'
import Icon from '../../components/Icon.jsx'
import { askConfirm, useAsk } from '../../components/AskDialog.jsx'
import { TripError } from './TripPage.jsx'
import { leaderText } from '../team/roles.js'
import { formatDateLabel, tripDays } from './tripCodes.js'
import { josa } from '../../josa.js'

const ACCEPT = 'image/png,image/jpeg,image/webp'
const ACCEPT_TYPES = ACCEPT.split(',')
const PAGE = 30 // 처음에 보여 줄 사진 수. 아래로 내리면 이만큼씩 더 보여 줘요
const DELETE_ASK = { title: '이 사진을 지울까요?', description: '지우면 되돌릴 수 없어요.', danger: true, confirmText: '지우기' }

/**
 * 여행 사진첩 (/teams/:teamId/photos). 팀 클라우드 대신 써요.
 * - 팀원 누구나 여러 장을 한 번에 올려요 (끌어다 놓기도 돼요). 한 번에 20장씩 나눠서 보내요
 * - 올린 날로 날짜별로 묶어 보여 줘요: 1일차·2일차, 여행 전, 여행 뒤 (찍은 날은 따로 나누지 않아요)
 * - 처음에는 30장만 보이고, 아래로 내리면 30장씩 이어서 나와요 (날짜 묶음과 날짜별 장수는 그대로)
 * - 크게 볼 때 사진 아래에 몇 번째인지 보이고, 화살표·마우스 휠로도 넘겨요
 * - 사진을 누르면 크게 보고, 설명을 고치거나 지울 수 있어요 (올린 사람, 팀장·관리자). 목록에서도 휴지통으로 바로 지워요
 * - 크게 보기는 화면 맨 위(body)에 띄워요: 페이지 등장 애니메이션 안에 두면 화면 일부에 갇혀 겹쳐 보여요
 * - "원본 크기" 는 새 창 대신 이 안에서 실제 크기로 봐요 (데스크톱 앱에서 새 창이 앱 화면을 덮어 갇히지 않게)
 * - 사진첩 안의 사진을 끌어도 다시 올라가지 않아요 (브라우저는 끌고 있는 사진도 파일로 봐요)
 * - 팀장·관리자는 "대표 사진으로" 를 눌러 여행 대표 사진으로 쓸 수 있어요
 */
export default function PhotosPage({ teamId, info, reloadBase }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [progress, setProgress] = useState(null) // { done, total, ratio }
  const [notice, setNotice] = useState('')
  const [openId, setOpenId] = useState(null)
  const [dragging, setDragging] = useState(false)
  const [shown, setShown] = useState(PAGE)
  const moreRef = useRef(null)
  const fileRef = useRef(null)
  const alive = useRef(true)
  const xhrRef = useRef(null)
  const [broken, setBroken] = useState(() => new Set()) // 불러오지 못한 사진
  // 올리는 도중 화면을 벗어나면 보내던 요청을 멈춰요
  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
      xhrRef.current?.abort()
    }
  }, [])

  const load = useCallback(() => {
    setError('')
    api(`/api/teams/${teamId}/trip/photos`).then(setData).catch((e) => setError(e.message))
  }, [teamId])
  useEffect(load, [load])

  const days = useMemo(() => tripDays(info), [info])
  const groups = useMemo(() => groupByDay(data?.photos ?? [], days), [data, days])
  const flat = useMemo(() => groups.flatMap((g) => g.photos), [groups])

  const visible = useMemo(() => {
    let left = shown
    return groups.map((g) => {
      const photos = g.photos.slice(0, Math.max(0, left))
      left -= g.photos.length
      return { ...g, photos, total: g.photos.length }
    }).filter((g) => g.photos.length)
  }, [groups, shown])
  const hasMore = shown < flat.length

  // 목록 끝이 가까워지면 더 보여 줘요. 더 보여 준 뒤에도 끝이 보이면 다시 불려요
  useEffect(() => {
    if (!hasMore || !moreRef.current) return undefined
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) setShown((n) => n + PAGE)
    }, { rootMargin: '400px 0px' })
    io.observe(moreRef.current)
    return () => io.disconnect()
  }, [hasMore, shown])

  const uploadFiles = async (fileList) => {
    if (!data?.ready || progress) return
    const all = Array.from(fileList ?? [])
    const files = all.filter((f) => ACCEPT_TYPES.includes(f.type))
    const big = files.filter((f) => f.size > data.maxBytes)
    const ok = files.filter((f) => f.size <= data.maxBytes)
    const skipped = []
    if (all.length > files.length) skipped.push(`사진이 아닌 파일 ${all.length - files.length}개`)
    if (big.length) skipped.push(`10MB 가 넘는 사진 ${big.length}장`)
    if (!ok.length) {
      setNotice(skipped.length ? `${josa(skipped.join(', '), '은', '는')} 올릴 수 없어요. PNG·JPG·WEBP 사진만, 한 장 10MB 까지 올릴 수 있어요` : '')
      return
    }
    setNotice('')
    const size = data.maxPerUpload || 20
    const totalBytes = ok.reduce((s, f) => s + f.size, 0) || 1
    let sentBytes = 0
    let done = 0
    setProgress({ done: 0, total: ok.length, ratio: 0 })
    try {
      for (let i = 0; i < ok.length; i += size) {
        const batch = ok.slice(i, i + size)
        const batchBytes = batch.reduce((s, f) => s + f.size, 0)
        await sendPhotos(teamId, batch, (r) => {
          if (alive.current) setProgress({ done, total: ok.length, ratio: (sentBytes + batchBytes * r) / totalBytes })
        }, xhrRef)
        sentBytes += batchBytes
        done += batch.length
        setProgress({ done, total: ok.length, ratio: sentBytes / totalBytes })
      }
      setNotice(skipped.length ? `${done}장을 올렸어요. ${josa(skipped.join(', '), '은', '는')} 빼고 올렸어요` : `${done}장을 올렸어요`)
    } catch (e) {
      if (!alive.current) return
      setNotice(done ? `${done}장까지 올리고 멈췄어요: ${e.message}` : e.message)
    } finally {
      if (alive.current) {
        setProgress(null)
        if (done) setShown(Infinity) // 방금 올린 사진은 맨 뒤에 있어요. 바로 보이게 모두 펼쳐요
        load()
      }
    }
  }

  const remove = async (photo) => {
    if (!(await askConfirm(DELETE_ASK))) return
    try {
      await api(`/api/teams/${teamId}/trip/photos/${photo.id}`, { method: 'DELETE' })
      setNotice('사진을 지웠어요')
      load()
    } catch (e) {
      setNotice(e.message)
    }
  }

  const pick = (e) => {
    uploadFiles(e.target.files)
    e.target.value = ''
  }

  if (error) return <TripError message={error} onRetry={load} />
  if (!data) return <p className="muted">불러오는 중…</p>

  const openIndex = flat.findIndex((p) => p.id === openId)

  return (
    <div
      className={`trip-photos${dragging ? ' is-dragging' : ''}`}
      onDragStart={(e) => { if (e.target.tagName === 'IMG') e.preventDefault() }}
      onDragOver={(e) => {
        if (!Array.from(e.dataTransfer.types).includes('Files')) return
        e.preventDefault() // 올리는 중에 놓아도 브라우저가 사진을 열어 화면을 벗어나지 않게
        if (!data.ready || progress) e.dataTransfer.dropEffect = 'none'
        else setDragging(true)
      }}
      onDragLeave={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget)) setDragging(false)
      }}
      onDrop={(e) => {
        if (!Array.from(e.dataTransfer.types).includes('Files')) return
        e.preventDefault()
        setDragging(false)
        uploadFiles(e.dataTransfer.files)
      }}
    >
      <header className="trip-head">
        <div>
          <h1 className="title">사진첩</h1>
          <p className="muted small">여행 사진을 함께 모아요. 올린 날로 묶어서 보여 줘요</p>
        </div>
        {data.ready && (
          <div className="trip-head-actions">
            <input ref={fileRef} type="file" accept={ACCEPT} multiple hidden onChange={pick} />
            <button type="button" className="btn btn-primary btn-sm" disabled={!!progress} onClick={() => fileRef.current?.click()}>
              <Icon name="upload" size={14} /> {progress ? '올리는 중…' : '사진 올리기'}
            </button>
          </div>
        )}
      </header>

      {!data.ready && (
        <section className="sheet trip-state" role="status">
          <strong>사진첩을 아직 쓸 수 없어요</strong>
          <p className="muted small">DB 업데이트(V60 마이그레이션)가 필요해요. 리더에게 알려 주세요.</p>
        </section>
      )}

      {progress && (
        <section className="sheet trip-photo-progress" role="status" aria-live="polite">
          <span className="trip-photo-progress-top">
            <span className="small num">사진 올리는 중… {progress.done} / {progress.total}장</span>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => xhrRef.current?.abort()}>그만 올리기</button>
          </span>
          <div className="trip-meter" role="progressbar" aria-valuemin={0} aria-valuemax={100}
            aria-valuenow={Math.round(progress.ratio * 100)} aria-label="올린 비율">
            <span style={{ width: `${Math.round(progress.ratio * 100)}%` }} />
          </div>
        </section>
      )}
      {notice && !progress && (
        <p className="trip-photo-notice small" role="status">
          {notice}
          <button type="button" className="icon-btn" aria-label="알림 닫기" onClick={() => setNotice('')}><Icon name="close" size={14} /></button>
        </p>
      )}

      {data.ready && flat.length === 0 && (
        <section className="sheet empty-state trip-photo-empty">
          <Icon name="image" size={28} />
          <h2>아직 사진이 없어요</h2>
          <p className="muted small">여행에서 찍은 사진을 올려 보세요. 여러 장을 골라도 되고, 이 화면에 끌어다 놓아도 돼요.<br />PNG·JPG·WEBP, 한 장 10MB 까지</p>
          <button type="button" className="btn btn-primary btn-sm" disabled={!!progress} onClick={() => fileRef.current?.click()}>
            <Icon name="upload" size={14} /> 사진 올리기
          </button>
        </section>
      )}

      {visible.map((g) => (
        <section key={g.key} className="sheet trip-photo-day" aria-labelledby={`photo-day-${g.key}`}>
          <h2 className="trip-photo-day-title" id={`photo-day-${g.key}`}>
            {g.badge && <span className="trip-photo-badge">{g.badge}</span>}
            <span>{g.label}</span>
            <span className="muted small num">{g.total}장</span>
          </h2>
          <ul className="trip-photo-grid">
            {g.photos.map((p) => (
              <li key={p.id}>
                <button type="button" className="trip-photo-thumb" onClick={() => setOpenId(p.id)}
                  aria-label={`${p.caption || '사진'} 크게 보기 (${p.uploaderName})`}>
                  {broken.has(p.id)
                    ? <span className="trip-photo-broken">사진을 불러오지 못했어요</span>
                    : <img src={p.url} alt="" loading="lazy" decoding="async" onError={() => setBroken((b) => new Set(b).add(p.id))} />}
                  {p.caption && <span className="trip-photo-cap">{p.caption}</span>}
                </button>
                {p.canEdit && (
                  <button type="button" className="trip-photo-del" onClick={() => remove(p)}
                    aria-label={`${p.caption || '사진'} 지우기`} title="지우기">
                    <Icon name="trash" size={15} />
                  </button>
                )}
              </li>
            ))}
          </ul>
        </section>
      ))}

      {hasMore && (
        <p ref={moreRef} className="trip-photo-more muted small num">{flat.length}장 중 {shown}장을 보고 있어요. 내리면 더 나와요</p>
      )}

      {dragging && (
        <div className="trip-photo-drop" aria-hidden="true">
          <Icon name="upload" size={28} />
          <strong>여기에 놓으면 올라가요</strong>
        </div>
      )}

      {openIndex >= 0 && createPortal(
        <Lightbox
          teamId={teamId}
          photo={flat[openIndex]}
          index={openIndex}
          count={flat.length}
          canManage={data.canManage}
          days={days}
          onMove={(step) => setOpenId(flat[(openIndex + step + flat.length) % flat.length].id)}
          onClose={() => setOpenId(null)}
          onChanged={load}
          onCover={reloadBase}
        />,
        document.body,
      )}
    </div>
  )
}

/** 사진 크게 보기 + 설명·지우기·대표 사진으로 */
function Lightbox({ teamId, photo, index, count, canManage, days, onMove, onClose, onChanged, onCover }) {
  const ask = useAsk()
  const [caption, setCaption] = useState(photo.caption ?? '')
  const [busy, setBusy] = useState(false)
  const [msg, setMsg] = useState('')
  const [actual, setActual] = useState(false) // 원본(실제) 크기로 보기
  const closeRef = useRef(null)
  const stageRef = useRef(null)
  const boxRef = useRef(null)
  const [failedId, setFailedId] = useState(null) // 불러오지 못한 사진
  const wheel = useRef({ sum: 0, at: 0, movedAt: 0 })
  const dirty = caption.trim() !== (photo.caption ?? '')
  const uploadedOn = uploadDay(photo)
  /** 적던 설명이 있으면 물어보고 떠나요 (닫기·다른 사진으로) */
  const leave = async (go) => {
    if (dirty && !(await ask.confirm({ title: '적던 설명을 버릴까요?', description: '저장하지 않은 설명은 사라져요.', confirmText: '버리기', cancelText: '계속 쓰기', danger: true }))) return
    go()
  }

  // 같은 창에서 다른 사진으로 넘어가면 입력칸을 새 사진 값으로 맞춰요 (창을 다시 만들면 포커스를 잃어요)
  useEffect(() => {
    setCaption(photo.caption ?? '')
    setMsg('')
    setBusy(false)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [photo.id])

  useEffect(() => {
    const prev = document.activeElement
    closeRef.current?.focus()
    return () => prev?.focus?.()
  }, [])

  useEffect(() => {
    const onKey = (e) => {
      // 지우기 확인 창이 떠 있으면 그 창이 키를 받아요
      if (document.querySelector('.modal-backdrop') || isComposingKey(e)) return
      if (e.key === 'Tab') {
        // Tab 은 이 창 안에서만 돌아요
        const items = [...boxRef.current.querySelectorAll('a[href], button:not(:disabled), textarea:not(:disabled)')]
        const edge = e.shiftKey ? items[0] : items.at(-1)
        if (document.activeElement === edge || !boxRef.current.contains(document.activeElement)) {
          e.preventDefault()
          ;(e.shiftKey ? items.at(-1) : items[0]).focus()
        }
        return
      }
      const typing = ['INPUT', 'TEXTAREA'].includes(document.activeElement?.tagName)
      if (e.key === 'Escape') {
        if (actual) setActual(false)
        else leave(onClose)
      }
      else if (!typing && e.key === 'ArrowRight' && count > 1) leave(() => onMove(1))
      else if (!typing && e.key === 'ArrowLeft' && count > 1) leave(() => onMove(-1))
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }) // 늘 지금 적던 글로 판단하게 그릴 때마다 다시 달아요

  // 마우스 휠로 넘기기: 아래로 굴리면 다음, 위로 굴리면 이전. 처음과 끝에서는 멈춰요
  // 원본 크기로 볼 때는 사진을 움직이는 데 쓰고, 설명을 고치는 중이면 적던 글이 사라지지 않게 넘기지 않아요
  useEffect(() => {
    const el = stageRef.current
    if (!el || actual) return undefined
    const onWheel = (e) => {
      if (e.ctrlKey) return // 화면 확대
      e.preventDefault() // 뒤에 깔린 사진첩이 움직이지 않게
      if (dirty || busy || document.querySelector('.modal-backdrop')) return
      const w = wheel.current
      const now = Date.now()
      if (now - w.at > 200) w.sum = 0
      w.at = now
      if (now - w.movedAt < 300) return // 한 번 굴릴 때 여러 장이 넘어가지 않게
      w.sum += e.deltaMode === 1 ? e.deltaY * 30 : e.deltaY
      if (Math.abs(w.sum) < 40) return
      const step = w.sum > 0 ? 1 : -1
      w.sum = 0
      if (index + step < 0 || index + step >= count) return
      w.movedAt = now
      onMove(step)
    }
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => el.removeEventListener('wheel', onWheel)
  }, [actual, dirty, busy, index, count, onMove])

  const save = async (e) => {
    e.preventDefault()
    if (!dirty || busy) return
    setBusy(true)
    setMsg('')
    try {
      await api(`/api/teams/${teamId}/trip/photos/${photo.id}`, {
        method: 'PATCH',
        body: JSON.stringify({ caption: caption.trim(), takenOn: photo.takenOn }),
      })
      setMsg('저장했어요')
      onChanged()
    } catch (err) {
      setMsg(err.message)
    } finally {
      setBusy(false)
    }
  }

  const remove = async () => {
    const ok = await ask.confirm(DELETE_ASK)
    if (!ok) return
    setBusy(true)
    try {
      await api(`/api/teams/${teamId}/trip/photos/${photo.id}`, { method: 'DELETE' })
      if (count > 1) onMove(1)
      else onClose()
      onChanged()
    } catch (err) {
      setMsg(err.message)
      setBusy(false)
    }
  }

  const makeCover = async () => {
    setBusy(true)
    setMsg('')
    try {
      await api(`/api/teams/${teamId}/trip/photos/${photo.id}/cover`, { method: 'POST' })
      setMsg('여행 대표 사진으로 정했어요')
      onCover?.()
    } catch (err) {
      setMsg(err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div ref={boxRef} className="trip-lightbox" role="dialog" aria-modal="true" aria-label="사진 크게 보기"
      onMouseDown={(e) => { if (e.target === e.currentTarget) leave(onClose) }}>
      <div ref={stageRef} className={`trip-lightbox-stage${actual ? ' is-actual' : ''}`}
        onMouseDown={(e) => { if (e.target === e.currentTarget) leave(onClose) }}>
        {failedId === photo.id ? (
          <p className="trip-lightbox-broken" role="alert">
            사진을 불러오지 못했어요
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => setFailedId(null)}>다시 시도</button>
          </p>
        ) : (
          <img key={photo.id} src={photo.url} alt={photo.caption || '여행 사진'} title={actual ? '누르면 화면에 맞춰요' : '누르면 원본 크기로 봐요'}
            onError={() => setFailedId(photo.id)} onClick={() => setActual((v) => !v)} />
        )}
        {count > 1 && (
          <>
            <button type="button" className="trip-lightbox-nav is-prev" aria-label="이전 사진" onClick={() => leave(() => onMove(-1))}>
              <Icon name="chevronLeft" size={22} />
            </button>
            <button type="button" className="trip-lightbox-nav is-next" aria-label="다음 사진" onClick={() => leave(() => onMove(1))}>
              <Icon name="chevron" size={22} />
            </button>
            {!actual && (
              <span className="trip-lightbox-pos num" role="status" aria-label={`${count}장 중 ${index + 1}번째 사진`}>
                <b>{index + 1}</b> / {count}
              </span>
            )}
          </>
        )}
      </div>
      <aside className="trip-lightbox-side">
        <div className="trip-lightbox-top">
          <span className="muted small num">{actual ? `${index + 1} / ${count}` : ''}</span>
          <button ref={closeRef} type="button" className="icon-btn" aria-label="닫기" onClick={() => leave(onClose)}>
            <Icon name="close" size={18} />
          </button>
        </div>
        <p className="small">
          <strong>{photo.uploaderName}</strong> 님이 올렸어요
        </p>
        <p className="muted small num">
          올린 날 {formatDateLabel(uploadedOn)}{dayBadge(uploadedOn, days) ? ` · ${dayBadge(uploadedOn, days)}` : ''}
        </p>

        {photo.canEdit ? (
          <form className="trip-lightbox-form" onSubmit={save}>
            <label className="field">
              <span>설명</span>
              <textarea rows={3} maxLength={200} value={caption} placeholder="사진 설명"
                onChange={(e) => setCaption(e.target.value)} />
              <span className="muted small num trip-lightbox-count">{caption.length} / 200</span>
            </label>
            <button type="submit" className="btn btn-primary btn-sm" disabled={!dirty || busy}>저장</button>
          </form>
        ) : (
          photo.caption && <p className="trip-lightbox-caption">{photo.caption}</p>
        )}

        {msg && <p className="small trip-lightbox-msg" role="status">{msg}</p>}

        <div className="trip-lightbox-actions">
          <button type="button" className="btn btn-secondary btn-sm" aria-pressed={actual} onClick={() => setActual((v) => !v)}>
            <Icon name="eye" size={14} /> {actual ? '화면에 맞추기' : '원본 크기'}
          </button>
          <a className="btn btn-secondary btn-sm" href={photo.url} download>
            <Icon name="download" size={14} /> 내려받기
          </a>
          {canManage && (
            <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={makeCover}>
              <Icon name="star" size={14} /> 대표 사진으로
            </button>
          )}
          {photo.canEdit && (
            <button type="button" className="btn btn-danger btn-sm" disabled={busy} onClick={remove}>
              <Icon name="trash" size={14} /> 지우기
            </button>
          )}
        </div>
      </aside>
      {ask.node}
    </div>
  )
}

/** 여러 장을 한 번에 보내요 (진행률 표시용 XMLHttpRequest) */
function sendPhotos(teamId, files, onProgress, xhrRef) {
  return new Promise((resolve, reject) => {
    const form = new FormData()
    files.forEach((f) => form.append('files', f))
    const xhr = new XMLHttpRequest()
    if (xhrRef) xhrRef.current = xhr
    xhr.open('POST', `/api/teams/${teamId}/trip/photos`)
    const token = getLoginUser()?.token
    Object.entries(authHeaders()).forEach(([k, v]) => xhr.setRequestHeader(k, v))
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) onProgress(e.loaded / e.total)
    }
    xhr.onload = () => {
      let body = null
      try {
        body = xhr.responseText ? JSON.parse(xhr.responseText) : null
      } catch {
        body = null
      }
      // 출입증이 끝났으면 다른 요청들처럼 로그아웃하고 로그인 화면으로
      if (xhr.status === 401 && token && token === getLoginUser()?.token && body?.error?.code === 'UNAUTHORIZED') {
        logout({ expired: true })
        window.location.assign(`/login?expired=1&redirect=${encodeURIComponent(window.location.pathname + window.location.search)}`)
      }
      if (xhr.status >= 200 && xhr.status < 300 && body?.success !== false) resolve(body?.data)
      else reject(new Error(leaderText(body?.error?.message || `사진을 올리지 못했어요 (${xhr.status})`, true)))
    }
    xhr.onerror = () => reject(new Error('네트워크 오류로 사진을 올리지 못했어요. 다시 시도해 주세요'))
    xhr.onabort = () => reject(new Error('업로드를 취소했어요'))
    xhr.send(form)
  })
}

/** 여행 며칠째인지 (1일차) 또는 여행 전·뒤 */
function dayBadge(date, days) {
  const i = days.indexOf(date)
  if (i >= 0) return `${i + 1}일차`
  if (!days.length) return ''
  return date < days[0] ? '여행 전' : '여행 뒤'
}

/** 올린 날 'YYYY-MM-DD' (한국 시간). 올린 시각이 없으면 찍은 날 */
function uploadDay(p) {
  if (!p.createdAt) return p.takenOn
  return new Date(p.createdAt).toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' })
}

/** 올린 날로 묶기 (날짜 순서, 같은 날은 올린 순서) */
function groupByDay(photos, days) {
  const map = new Map()
  const sorted = [...photos].sort((a, b) => String(a.createdAt ?? '').localeCompare(String(b.createdAt ?? '')) || a.id - b.id)
  sorted.forEach((p) => {
    const day = uploadDay(p)
    if (!map.has(day)) {
      map.set(day, { key: day, badge: dayBadge(day, days), label: formatDateLabel(day), photos: [] })
    }
    map.get(day).photos.push(p)
  })
  return [...map.values()].sort((a, b) => a.key.localeCompare(b.key))
}
