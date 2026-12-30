import { useEffect, useRef, useState } from 'react'
import { api } from '../../../src/api.js'
import { getLoginUser, onAuthChange } from '../../../src/auth.js'
import { formatBytes } from '../../../src/format.js'
import Modal from '../../../src/components/Modal.jsx'
import { useMobile } from '../shell/navigation.jsx'
import { cloudUpload, MB, preparePhoto, rename, sendDirect } from './transfer.js'

export default function Attach(props) {
  const { close } = useMobile()
  return <Modal title="붙이기" onClose={close}>
    <Picker {...props} />
  </Modal>
}

export function Picker({ folder, room, peerId, task, destination, done, onUnavailable, onCancel, disabled }) {
  const { open, team, user, chat, fail, leave, leavingUpload, finishUpload } = useMobile()
  const [file, setFile] = useState(null)
  const [name, setName] = useState('')
  const [photo, setPhoto] = useState(false)
  const [src, setSrc] = useState('')
  const [processing, setProcessing] = useState(false)
  const [progress, setProgress] = useState(null)
  const [error, setError] = useState('')
  const [uploaded, setUploaded] = useState(null)
  const active = useRef(null)
  const generation = useRef(0)
  const camera = useRef(null)
  const gallery = useRef(null)
  const files = useRef(null)
  const busy = progress != null
  const limit = peerId && file?.size > 50 * MB
  useEffect(() => {
    if (!busy) return
    function beforeUnload(e) {
      if (!active.current || getLoginUser()?.id !== user.id) return
      e.preventDefault()
      e.returnValue = true
    }
    window.addEventListener('beforeunload', beforeUnload)
    return () => window.removeEventListener('beforeunload', beforeUnload)
  }, [busy, user.id])
  useEffect(() => {
    if (!photo || !file) return
    const url = URL.createObjectURL(file)
    setSrc(url)
    return () => URL.revokeObjectURL(url)
  }, [photo, file])
  useEffect(() => () => {
    generation.current++
    if (active.current) {
      active.current.abort()
      leavingUpload.current = null
    }
  }, [leavingUpload])

  async function pick(e, picture) {
    const chosen = e.target.files[0]
    e.target.value = ''
    if (!chosen || active.current || uploaded) return
    const n = ++generation.current
    setProcessing(true)
    setError('')
    try {
      const result = picture ? await preparePhoto(chosen) : chosen
      if (n !== generation.current) return
      setPhoto(picture)
      setFile(result)
      setName(result.name)
      setSrc('')
    } catch {
      if (n === generation.current) setError("이 사진은 줄일 수 없어요. '파일' 로 올려 주세요(위치 정보가 남을 수 있어요)")
    } finally {
      if (n === generation.current) setProcessing(false)
    }
  }
  function cancel() {
    active.current?.abort()
    active.current = null
    finishUpload()
    setProgress(null)
  }
  async function send() {
    if (active.current || disabled || processing || limit || !name.trim()) return
    if (getLoginUser()?.id !== user.id) return
    const controller = new AbortController()
    const { signal } = controller
    active.current = controller
    leavingUpload.current = cancel
    const off = onAuthChange(() => {
      if (active.current === controller && getLoginUser()?.id !== user.id) cancel()
    })
    signal.addEventListener('abort', off, { once: true })
    setError('')
    setProgress(0)
    let result = uploaded
    const report = p => { if (!signal.aborted) setProgress(p) }
    try {
      const selected = rename(file, name.trim())
      let message
      if (peerId) await sendDirect(peerId, selected, signal, report)
      else {
        result ??= await cloudUpload({ teamId: team.id, folder, task, room, file: selected, signal, progress: report })
        if (signal.aborted) return
        if (room) {
          setUploaded(result)
          message = await api('/api/rooms/' + room.id + '/files', {
            method: 'POST', signal, body: JSON.stringify({ fileId: result.file.id, newVersion: !!result.newVersion }),
          })
        }
      }
      if (signal.aborted) return
      finishUpload()
      setError('')
      done(room ? message : result?.file)
    } catch (e) {
      if (signal.aborted || fail(e)) return
      if (!result && !peerId && e.status === 403 && e.code === 'FORBIDDEN') return leave()
      // 방이 남아 있어도 올린 파일이 지워지면 404가 와요.
      if (room && result && e.status === 404) {
        chat.reload()
        setUploaded(null)
        setError('올린 파일이 지워졌어요. 다시 올려 주세요')
        return
      }
      if ([403, 404].includes(e.status) && onUnavailable) return onUnavailable(e)
      setError(e.message)
    } finally {
      off()
      if (active.current === controller) {
        active.current = null
        finishUpload()
        setProgress(null)
      }
    }
  }

  return <div className="m-stack">
    <input hidden ref={camera} type="file" accept="image/*" capture="environment" onChange={e => pick(e, true)} />
    <input hidden ref={gallery} type="file" accept="image/*" onChange={e => pick(e, true)} />
    <input hidden ref={files} type="file" onChange={e => pick(e, false)} />
    {processing && <p>사진을 줄이고 있어요…</p>}
    {error && <p className="m-error" role="alert">{error}</p>}
    {room && <p>{room.privateRoom ? '이 방에 없는 팀원도 볼 수 있어요. 팀 클라우드에 저장되고 팀에 알림이 가요' : '팀 클라우드에도 저장돼요'}</p>}
    {file && <>
      {photo && src && <img className="m-photo m-picked-photo" src={src} alt="고른 사진" />}
      <span>보낼 곳 · {destination} · {formatBytes(file.size)}</span>
      <label>이름<input value={name} maxLength={255} disabled={busy || !!uploaded} onChange={e => setName(e.target.value)} /></label>
      {limit ? <p className="m-error">파일은 50MB까지 보낼 수 있어요</p>
        : peerId && file.size > 10 * MB && file.type.startsWith('image/') && <p>10MB가 넘어 파일로 보내요</p>}
      {busy ? <>
        <progress max="1" value={progress} aria-label="올리는 중" />
        <button className="secondary" onClick={cancel}>취소</button>
      </> : <button disabled={disabled || processing || !!limit || !name.trim()} onClick={send}>
        {uploaded ? '방에 다시 보내기' : '올리기'}
      </button>}
    </>}
    {room && !file && !processing && <button className="secondary" onClick={() => open('vote')}>투표 만들기</button>}
    {!busy && !processing && !uploaded && <>
      <button className="secondary" disabled={disabled} onClick={() => camera.current.click()}>{file ? '다시 찍기' : '사진 찍기'}</button>
      <button className="secondary" disabled={disabled} onClick={() => gallery.current.click()}>사진 고르기</button>
      <button className="secondary" disabled={disabled} onClick={() => files.current.click()}>파일 고르기</button>
    </>}
    {!busy && onCancel && <button className="secondary" onClick={onCancel}>붙이기 취소</button>}
  </div>
}
