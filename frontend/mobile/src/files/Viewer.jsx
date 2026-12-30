import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { api } from '../../../src/api.js'
import Modal from '../../../src/components/Modal.jsx'
import ZoomImage from '../../../src/components/ZoomImage.jsx'
import { Failure, Header, useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'
import { formatBytes } from '../../../src/format.js'
import { readHead } from '../../../src/lib/readHead.js'
import { filesUrl } from '../lib/files.js'

const Pdf = lazy(() => import('./Pdf.jsx'))
const missing = '찾을 수 없어요. 지웠거나 다른 팀의 파일이에요'
const unsupported = '여기서 볼 수 없어요. 휴대폰에 저장해서 열어 주세요'
const shareLimit = 50 * 1024 * 1024

export default function Viewer({ id }) {
  // ?version=번호: 할 일에 제출한 그때 버전으로 보여요
  const version = Number(useSearchParams()[0].get('version')) || null
  const [revision, setRevision] = useState(0)
  const { team, fail, leave, reloadTeams, exitConversation, setNotice } = useMobile()
  const base = '/m/t/' + team.id + '/files'
  const url = '/api/files/' + id
  const links = url + '/links' + (version ? '?versionId=' + version : '')
  const gone = useCallback(() => {
    setNotice(missing)
    exitConversation(base)
  }, [base, setNotice, exitConversation])
  function denied(e, checked) {
    if (!checked && e.status === 403) reloadTeams()
    if (checked && e.status === 403 && e.code === 'FORBIDDEN') leave()
    else if ([403, 404].includes(e.status)) gone()
  }
  const detail = useData(url, e => denied(e, false))
  const folder = detail.data?.file.folderId
  const list = useData(detail.data && filesUrl(team.id, folder), e => denied(e, true))
  const latest = list.data?.find(f => f.id === id)
  // 예전 버전을 볼 때는 크기 · 올린 사람 · 형식도 그 버전 것으로 보여요
  const old = version && detail.data?.versions.find(v => v.id === version)
  const file = latest && old
    ? { ...latest, sizeBytes: old.sizeBytes, uploadedBy: old.uploadedBy, kind: old.kind ?? latest.kind, mimeType: old.mimeType ?? latest.mimeType }
    : latest
  useEffect(() => {
    if (list.data && !latest) gone()
  }, [list.data, latest, gone])
  const onFailure = useCallback(e => {
    if (fail(e)) return true
    if (e.status === 403 && e.code === 'FORBIDDEN') leave()
    else if (e.status === 404 && e.code === 'NOT_FOUND') gone()
    else return false
    return true
  }, [fail, leave, gone])
  return <>
    <Header title={file?.name ?? '파일 보기'}
      sub={file && [formatBytes(file.sizeBytes), file.uploadedBy?.name].filter(Boolean).join(' · ')} back={folder ? base + '?folder=' + folder : base} />
    <Failure error={detail.error} retry={detail.reload} />
    <Failure error={list.error} retry={list.reload} />
    {file && <>
      <Preview key={id + ':' + version + ':' + revision} file={file} path={links} onFailure={onFailure}
        restart={() => setRevision(n => n + 1)} />
      <Actions file={file} path={links} onFailure={onFailure} recheck={list.reload} />
    </>}
  </>
}

function Preview({ file, path, onFailure, restart }) {
  const [links, setLinks] = useState(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  const page = useRef(1)
  const failed = useRef(false)
  const retry = useCallback((message = unsupported) => {
    if (failed.current) return
    failed.current = true
    if (!attempt) {
      setLinks(null)
      setAttempt(1)
    } else setError(message)
  }, [attempt])
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    let timer, count = 0
    failed.current = false
    async function load() {
      try {
        const result = await api(path, { signal })
        if (signal.aborted) return
        if (result.previewStatus === 'PENDING') {
          setLinks(result)
          if (++count < 72) timer = setTimeout(load, 2500)
          else setError('미리보기가 오래 걸려요. 잠시 뒤 다시 시도해 주세요')
          return
        }
        if (result.previewUrl && file.kind === 'TEXT') {
          const head = await readHead(result.previewUrl, signal)
          result.text = head.text + (head.cut ? '\n… 앞부분만 보여 줘요' : '')
        }
        if (!signal.aborted) setLinks(result)
      } catch (e) {
        if (!signal.aborted && !onFailure(e)) retry('불러오지 못했어요')
      }
    }
    load()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [path, file.kind, retry, onFailure])
  const src = links?.previewUrl
  return <main className="m-scroll m-preview" onErrorCapture={() => retry()}>
    {error === unsupported ? <p role="alert">{error}</p>
      : error ? <Failure error={error} retry={restart} />
      : !links ? <p>불러오고 있어요…</p>
      : links.previewStatus === 'PENDING' ? <p>미리보기를 만들고 있어요…</p>
      : !src ? <p>{links.previewError || unsupported}</p>
      : file.kind === 'IMAGE' ? <ZoomImage key={attempt} src={src} alt={file.name} />
      : file.kind === 'VIDEO' ? <video key={attempt} controls src={src} playsInline />
      : file.kind === 'AUDIO' ? <audio key={attempt} controls src={src} />
      : file.kind === 'TEXT' ? <pre className="m-text m-select">{links.text}</pre>
      : file.kind === 'PDF' || links.previewStatus === 'READY' ?
        <Suspense fallback={<p>문서를 열고 있어요…</p>}><Pdf url={src} current={page} onError={retry} /></Suspense>
      : <p>{unsupported}</p>}
  </main>
}

function shareable(file) {
  try {
    return file.sizeBytes <= shareLimit && navigator.canShare?.({
      files: [new File([], file.name, { type: file.mimeType || '' })],
    })
  } catch { return false }
}

function Actions({ file, path, onFailure, recheck }) {
  const { team, sheet, open, close, chat, fail, setNotice } = useMobile()
  const [ready, setReady] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const active = useRef(null)
  useEffect(() => () => active.current?.abort(), [sheet?.id])
  async function run(kind, room) {
    if (active.current) return
    const controller = new AbortController()
    active.current = controller
    const { signal } = controller
    setBusy(true)
    setError('')
    try {
      if (room) {
        await api('/api/rooms/' + room.id + '/files', {
          method: 'POST', signal, body: JSON.stringify({ fileId: file.id, newVersion: false }),
        })
        if (signal.aborted) return
        setNotice(room.name + '에 보냈어요')
        close()
      } else if (kind === 'share' && ready) {
        await navigator.share({ files: [ready] })
        if (!signal.aborted) setReady(null)
      } else {
        const { downloadUrl } = await api(path, { signal })
        if (signal.aborted) return
        if (kind === 'save') {
          const a = document.createElement('a')
          a.href = downloadUrl
          a.download = file.name
          a.click()
        } else {
          const response = await fetch(downloadUrl, { signal })
          if (!response.ok || Number(response.headers.get('content-length')) > shareLimit) throw new Error('파일을 받을 수 없어요')
          const blob = await response.blob()
          if (signal.aborted) return
          const result = new File([blob], file.name, { type: file.mimeType || blob.type })
          if (result.size > shareLimit || !navigator.canShare({ files: [result] })) throw new Error('공유할 수 없는 파일이에요')
          setReady(result)
        }
      }
    } catch (e) {
      if (signal.aborted || e.name === 'AbortError' || (room ? fail(e) : onFailure(e))) return
      if (room && [403, 404].includes(e.status)) chat.reload()
      if (room && e.status === 404) recheck()
      setError(e.message || '다시 시도해 주세요')
    } finally {
      if (active.current === controller) {
        active.current = null
        setBusy(false)
      }
    }
  }
  const alert = error && <p className="m-error" role="alert">{error}</p>
  return <footer className="m-input">
    {!sheet && alert}
    <div className="m-file-actions">
      <button disabled={busy} onClick={() => run('save')}>휴대폰에 저장</button>
      {!team.personal && <button disabled={busy} className="secondary" onClick={() => {
        setError('')
        chat.reload()
        open('rooms')
      }}>대화에 보내기</button>}
      {shareable(file) && <button disabled={busy} className="secondary" onClick={() => run('share')}>
        {ready ? '보내기' : '다른 앱으로'}
      </button>}
    </div>
    {sheet?.name === 'rooms' && <Modal title="대화방 고르기" onClose={close}>
      {alert}
      <Failure error={chat.error} retry={chat.reload} />
      {chat.rooms.map(r => <button key={r.id} disabled={busy} className="m-plain m-row" onClick={() => run('room', r)}>{r.name}</button>)}
    </Modal>}
  </footer>
}
