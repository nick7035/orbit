import { useEffect, useRef, useState } from 'react'
import ZoomImage from '../../components/ZoomImage.jsx'
import { get, post } from '../../api.js'
import { onAuthChange } from '../../auth.js'
import { formatBytes, formatFull } from '../../format.js'
import { readHead } from '../../lib/readHead.js'
import Modal from '../../components/Modal.jsx'
import Icon from '../../components/Icon.jsx'
import { isDoc } from '../docs/docName.js'
import FileAiBrief from './FileAiBrief.jsx'
import './cloud.css'

const TEXT_LIMIT = 600_000 // 너무 큰 글 파일은 앞부분만 받아서 보여 줘요 (바이트)
const POLL_MS = 2500 // PPT·워드·엑셀을 PDF 로 바꾸는 동안 이 간격으로 다시 물어봐요
const POLL_MAX = 72 // 최대 3분
const LINK_TTL = 5 * 60_000 // 서명 링크는 10분짜리라, 미리 받아 둔 링크는 5분 안에만 다시 써요
const SWIPE_PX = 60 // 손가락으로 이만큼 옆으로 밀면 넘겨요

/** 다음·이전 파일의 링크를 미리 받아 두는 곳 (넘길 때 바로 보이게). 최신 버전 링크만 담아요 */
const linkCache = new Map()
// 로그인한 사람이 바뀌면 앞 사람이 받은 링크를 버려요
onAuthChange(() => linkCache.clear())
/** 새 버전을 올렸으면 그 파일의 받아 둔 링크를 버려요 (옛 버전이 보이지 않게) */
export const forgetPreviewLinks = (id) => linkCache.delete(id)
/**
 * 받아 둔 링크 (없거나 오래됐으면 null).
 * latestAt: 그 파일의 최신 버전을 올린 시각. 링크를 받은 뒤에 새 버전이 올라왔으면 쓰지 않아요
 */
const cachedLinks = (id, latestAt) => {
  const hit = linkCache.get(id)
  if (!hit) return null
  const ttl = Math.min(LINK_TTL, (hit.links.expiresInSeconds ?? 600) * 500) // 서명 링크 수명의 절반까지만
  if (Date.now() - hit.at >= ttl || (latestAt && latestAt >= hit.at)) {
    linkCache.delete(id)
    return null
  }
  return hit.links
}
/** 옆 파일 링크를 받아 두고, 사진이면 그림도 미리 받아 둬요 (영상·문서는 커서 링크만) */
function prefetch(file) {
  if (!file || file.kind === 'TEXT' || cachedLinks(file.id)) return
  get(`/api/files/${file.id}/links`).then((links) => {
    if (links.previewStatus === 'PENDING') return
    linkCache.set(file.id, { links, at: Date.now() })
    if (links.previewUrl && file.kind === 'IMAGE') {
      const img = new Image()
      img.src = links.previewUrl
    }
  }).catch(() => {})
}
const typing = (el) => el && (el.isContentEditable || /^(INPUT|TEXTAREA|SELECT|VIDEO|AUDIO)$/.test(el.tagName))

/**
 * 파일 미리보기 + AI 요약 + 버전 기록. 내용 주소는 서버가 서명해 준 10분짜리 링크예요.
 * ai: 웹소켓으로 받은 최신 AI 요약 (CloudPage 가 넘겨줘요). 없으면 처음 불러온 값을 써요
 * initialVersionId: 처음 보여 줄 버전 (없으면 최신)
 * onShowInCloud: 있으면 "팀 클라우드에서 보기" 버튼 (채팅처럼 클라우드 밖에서 열었을 때)
 * previewOnly: 미리보기 창만 (AI 요약·버전 기록 칸 없이. 대시보드의 최근 파일처럼 잠깐 확인할 때)
 * nav: 목록 안에서 넘겨 보기 { index, total, prev, next, onPrev, onNext } (prev·next 는 옆 파일 { id, kind } 또는 null).
 *      창 양옆 화살표 · 키보드 ← → · 모바일에서 좌우로 밀기. 맨 처음·맨 끝에서는 멈춰요
 */
export default function FilePreview({ fileId, initialVersionId = null, onClose, onDelete, ai: liveAi, aiEnabled, onAiChange, onTag, onShowInCloud, onOpenDoc, previewOnly = false, nav }) {
  const [detail, setDetail] = useState(null)
  const [versionId, setVersionId] = useState(null)
  const [links, setLinks] = useState(null)
  const [text, setText] = useState(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0) // "다시 시도" 를 누른 횟수
  const [reload, setReload] = useState(0)
  // 요약 요청은 파일마다 따로 (옆 파일로 넘겨도 앞 파일의 진행·결과가 섞이지 않게)
  const [aiBusyId, setAiBusyId] = useState(null)
  const aiBusy = aiBusyId === fileId
  const [aiError, setAiError] = useState('')
  // 부모가 onAiChange 로 받아 주지 않는 곳(채팅)에서도 방금 만든 요약을 보여 줘요
  const [madeAi, setMadeAi] = useState({})
  const fileIdRef = useRef(fileId)
  fileIdRef.current = fileId
  const bodyRef = useRef(null)
  const touch = useRef(null)

  useEffect(() => {
    // 다른 파일로 넘어가면 앞 파일의 내용·고른 버전을 비워요
    let alive = true
    setDetail(null)
    setVersionId(initialVersionId)
    setError('')
    setAiError('')
    get(`/api/files/${fileId}`).then((d) => { if (alive) setDetail(d) }).catch((e) => { if (alive) setError(e.message) })
    return () => { alive = false }
  }, [fileId, initialVersionId, reload])

  // 옆 파일은 미리 받아 둬요
  const prevFile = nav?.prev
  const nextFile = nav?.next
  useEffect(() => {
    if (!detail) return
    prefetch(nextFile)
    prefetch(prevFile)
    // 옆 파일이 바뀔 때만 (같은 파일 객체가 새로 만들어져도 id 로 봐요)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail, nextFile?.id, prevFile?.id])

  // ← → 로 넘기기. 글을 쓰는 중이거나 영상·소리를 조작하는 중이면 그대로 두고, 위에 다른 창이 떠 있으면 무시해요
  const navRef = useRef(nav)
  navRef.current = nav
  useEffect(() => {
    const onKey = (e) => {
      const n = navRef.current
      if (!n || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') || e.altKey || e.ctrlKey || e.metaKey) return
      if (typing(document.activeElement)) return
      const modals = document.querySelectorAll('.modal')
      if (!modals.length || !modals[modals.length - 1].contains(bodyRef.current)) return
      e.preventDefault()
      if (e.key === 'ArrowLeft' && n.prev) n.onPrev()
      if (e.key === 'ArrowRight' && n.next) n.onNext()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  // 모바일: 미리보기를 좌우로 밀면 넘겨요 (위아래 스크롤과 헷갈리지 않게 옆으로 확실히 밀 때만)
  // 확대한 그림을 끄는 것은 넘기기가 아니라 그림 옮기기예요
  const onTouchStart = (e) => {
    const t = e.touches[0]
    touch.current = e.touches.length === 1 && !e.target.closest?.('.is-zoomed') ? { x: t.clientX, y: t.clientY } : null
  }
  const onTouchEnd = (e) => {
    const start = touch.current
    touch.current = null
    if (!start || !nav) return
    const t = e.changedTouches[0]
    const dx = t.clientX - start.x
    const dy = t.clientY - start.y
    if (Math.abs(dx) < SWIPE_PX || Math.abs(dx) < Math.abs(dy) * 1.5) return
    if (dx > 0 && nav.prev) nav.onPrev()
    if (dx < 0 && nav.next) nav.onNext()
  }
  const arrow = (dir) => {
    const prev = dir === 'prev'
    const target = prev ? nav?.prev : nav?.next
    return (
      <button type="button" className={`preview-nav is-${dir}`} disabled={!target} onClick={prev ? nav?.onPrev : nav?.onNext}
        aria-label={prev ? '이전 파일' : '다음 파일'} title={prev ? '이전 파일 (←)' : '다음 파일 (→)'}>
        <Icon name={prev ? 'chevronLeft' : 'chevron'} size={26} filled />
      </button>
    )
  }

  useEffect(() => {
    if (!detail) return
    let stopped = false
    const abort = new AbortController()
    let timer = null
    let tries = 0
    setLinks(null)
    setText(null)
    setError('')
    const q = versionId ? `?versionId=${versionId}` : ''
    // 넘겨 보기로 미리 받아 둔 링크가 있으면 바로 써요 (최신 버전만)
    const latestAt = Date.parse(detail.versions?.[0]?.createdAt ?? '') || 0
    const kind = detail.versions.find((v) => v.id === versionId)?.kind ?? detail.file.kind
    const early = !versionId && kind !== 'TEXT' ? cachedLinks(fileId, latestAt) : null
    if (early) {
      setLinks(early)
      return () => { stopped = true }
    }

    const load = () => get(`/api/files/${fileId}/links${q}`)
      .then(async (l) => {
        if (stopped) return
        setLinks(l)
        // PPT·워드·엑셀: 서버가 PDF 로 바꾸는 중이면 잠시 뒤 다시 물어봐요
        if (l.previewStatus === 'PENDING') {
          if (++tries < POLL_MAX) timer = setTimeout(load, POLL_MS)
          else setError('미리보기를 만드는 데 너무 오래 걸려요. 내려받아 보거나 잠시 뒤 다시 열어 주세요.')
          return
        }
        if (l.previewUrl && kind === 'TEXT') {
          const head = await readHead(l.previewUrl, abort.signal, TEXT_LIMIT)
          if (!stopped) setText(head.text + (head.cut ? '\n\n… (앞부분만 보여 줘요. 전체는 내려받아 주세요)' : ''))
        }
      })
      .catch((e) => { if (!stopped) setError(e.message) })

    load()
    return () => {
      stopped = true
      abort.abort() // 창을 닫으면 받던 것도 멈춰요
      clearTimeout(timer)
    }
  }, [detail, fileId, versionId, attempt])

  const f = detail?.file

  const requestAi = async () => {
    const id = fileId
    setAiBusyId(id)
    setAiError('')
    try {
      const made = await post(`/api/files/${id}/ai-summary`)
      setMadeAi((m) => ({ ...m, [id]: made }))
      onAiChange?.(id, made)
    } catch (e) {
      if (fileIdRef.current === id) setAiError(e.message)
    } finally {
      setAiBusyId((b) => (b === id ? null : b))
    }
  }

  const ai = liveAi ?? madeAi[fileId] ?? f?.ai
  const summarizable = ai?.summarizable !== false
  // 요약하지 않는 형식은 AI 칸을 아예 안 그려요. 예전에 만든 요약이 있으면 그것만 보여 줘요
  const showAi = summarizable || (ai?.lines?.length ?? 0) > 0

  const current = detail?.versions.find((v) => v.id === versionId) ?? detail?.versions[0]
  // 같은 이름에 다른 형식을 올렸을 수 있어서, 보고 있는 버전의 형식으로 보여 줘요
  const kind = current?.kind ?? f?.kind
  const oldVersion = !!current && current.id !== detail.versions[0].id

  return (
    <Modal wide onClose={onClose}
      title={nav ? (
        // 넘겨 볼 때는 이름이 길어도 한 줄로 (줄 수가 바뀌면 창이 움직여요)
        <span className="preview-title">
          <span className="preview-title-name" title={f?.name}>{f?.name ?? '불러오는 중…'}</span>
          {nav.total > 1 && <span className="preview-count" aria-label={`${nav.total}개 중 ${nav.index + 1}번째`}>{nav.index + 1} / {nav.total}</span>}
        </span>
      ) : (f?.name ?? '미리보기')}
      before={nav && arrow('prev')} after={nav && arrow('next')}
      footer={!f && nav ? (
        // 다음 파일을 불러오는 동안에도 아래 버튼 줄 높이를 그대로 잡아 둬요
        <span className="btn btn-primary preview-foot-hold" aria-hidden="true"><Icon name="download" /> 내려받기</span>
      ) : f && (
        <>
          {onDelete && (
            <button type="button" className="btn btn-danger preview-delete" onClick={() => onDelete(f)}>
              <Icon name="trash" /> 삭제
            </button>
          )}
          {onShowInCloud && (
            <button type="button" className="btn btn-secondary" onClick={onShowInCloud}>
              <Icon name="folder" /> 팀 클라우드에서 보기
            </button>
          )}
          {onOpenDoc && isDoc(f.name) && (
            <button type="button" className="btn btn-secondary" onClick={() => onOpenDoc(f)}>
              <Icon name="edit" /> 문서로 열기
            </button>
          )}
          {links ? (
            <a className="btn btn-primary" href={links.downloadUrl} download>
              <Icon name="download" /> 내려받기{current ? ` (v${current.versionNo})` : ''}
            </a>
          ) : nav && <span className="btn btn-primary preview-foot-hold" aria-hidden="true"><Icon name="download" /> 내려받기</span>}
        </>
      )}>
      <div ref={bodyRef} hidden />
      {error && (
        <div className="error-banner row between" role="alert">
          <span>{error}</span>
          <button type="button" className="btn btn-sm" onClick={() => {
            setError('')
            if (detail) setAttempt((n) => n + 1)
            else setReload((n) => n + 1)
          }}>다시 시도</button>
        </div>
      )}
      {/* 넘겨 보는 중에는 창 크기가 출렁이지 않게 미리보기 자리를 그대로 잡아 둬요 */}
      {!f && !error && (nav ? (
        <div className="preview-layout is-fixed">
          <div className="preview-stage-wrap"><div className="preview-stage"><p className="muted">불러오는 중…</p></div></div>
          {!previewOnly && <aside className="preview-side" aria-hidden="true" />}
        </div>
      ) : <p className="muted">불러오는 중…</p>)}
      {f && (
        // 넘겨 볼 때는 파일마다 크기가 달라도 창이 움직이지 않게 높이를 고정해요
        <div className={`preview-layout${nav ? ' is-fixed' : ''}`}>
          <div className="preview-stage-wrap" onTouchStart={nav ? onTouchStart : undefined} onTouchEnd={nav ? onTouchEnd : undefined}>
          {/* 좁은 화면에서는 창 바깥에 자리가 없어서, 미리보기 위 양옆에 겹쳐 띄워요 */}
          {nav && <div className="preview-nav-inner">{arrow('prev')}{arrow('next')}</div>}
          <div className="preview-stage">
            {!links ? <p className="muted">{error ? '미리보기를 불러오지 못했어요.' : '불러오는 중…'}</p>
              : links.previewStatus === 'PENDING' ? (
                <div className="empty" role="status">
                  <span className="preview-spinner" aria-hidden="true" />
                  <p>미리보기를 만들고 있어요…<br /><span className="muted">문서 크기에 따라 몇 초에서 1분쯤 걸려요.</span></p>
                </div>
              ) : !links.previewUrl && links.previewError ? (
                <div className="empty">
                  <Icon name="file" size={36} />
                  <p>{links.previewError}</p>
                </div>
              ) : !links.previewUrl ? (
                <div className="empty">
                  <Icon name="file" size={36} />
                  <p>이 형식({current?.mimeType ?? f.mimeType ?? '알 수 없음'})은 미리보기를 지원하지 않아요.<br />내려받아서 열어 주세요.</p>
                </div>
              ) : kind === 'IMAGE' ? <ZoomImage src={links.previewUrl} alt={f.name} />
                : kind === 'VIDEO' ? <video src={links.previewUrl} controls />
                  : kind === 'AUDIO' ? <audio src={links.previewUrl} controls />
                    : kind === 'PDF' || links.previewStatus === 'READY'
                      ? <iframe src={links.previewUrl} title={`${f.name} 미리보기`} />
                      : kind === 'TEXT' ? <pre className="preview-text">{text ?? (error ? '내용을 불러오지 못했어요.' : '불러오는 중…')}</pre>
                        : null}
          </div>
          </div>
          {!previewOnly && <aside className="preview-side" aria-label={showAi ? 'AI 요약과 버전 기록' : '버전 기록'}>
            {showAi && (
              <FileAiBrief ai={ai} latestOnly={oldVersion} enabled={aiEnabled} canMake={summarizable} busy={aiBusy} error={aiError}
                onRequest={requestAi} onTag={onTag} />
            )}
            <h3><Icon name="history" size={15} /> 버전 기록</h3>
            <ul>
              {detail.versions.map((v, i) => (
                <li key={v.id}>
                  <button type="button" className={`version-item ${current?.id === v.id ? 'on' : ''}`}
                    onClick={() => setVersionId(i === 0 ? null : v.id)} aria-pressed={current?.id === v.id}>
                    <b>v{v.versionNo}{i === 0 && <span className="version-latest">최신</span>}</b>
                    <span className="muted">{v.uploadedBy?.name ?? '알 수 없음'} · {formatBytes(v.sizeBytes)}</span>
                    <span className="muted">{formatFull(v.createdAt)}</span>
                  </button>
                </li>
              ))}
            </ul>
          </aside>}
        </div>
      )}
    </Modal>
  )
}
