import { useEffect, useRef, useState } from 'react'
import { getFolderZipLink } from '../../client.js'
import { startMessage } from '../../../../src/lib/appStart.js'
import { launchPrompt, zipFolderName } from '../../../../src/lib/launchPrompt.js'
import { copyText } from './copyText.js'

/** ZIP 파일 이름에서 풀리는 폴더 이름 */
const unzipped = (fileName) => fileName.replace(/\.zip$/i, '')

/** 앱의 시작 단추를 쓸 수 있는지. 0.3.0 · 0.3.1 앱의 커뮤니티 창에만 있어요 (그 뒤 앱은 커뮤니티를 브라우저로 열어요) */
export const canStartInApp = () => !!window.orbitLaunch?.start

/** ZIP 을 받을 수 없는 폴더(지워짐 · 권한 없음 · 비었음 · 너무 큼). 그 밖의 실패는 잠깐일 수 있어요 */
const unusable = (e) => e.status === 400 || e.status === 403 || e.status === 404

/**
 * "AI 와 만들어 보기" 단추들. 앱에서는 Claude Code 로 시작, 그리고 파일을 넣은 발사면 보낼 말 복사 · ZIP 받기.
 * 앱의 시작은 팀 폴더가 아니라 설계도의 지금 내용으로 새 폴더를 만들어요.
 * folderId 가 바뀌면 부르는 쪽이 key 를 바꿔 새로 그려요 (늦게 온 예전 답을 버리게).
 *
 * @param locked 발사 중처럼 시작하면 안 되는 때
 * @param onStarting 앱이 여는 중인지 알려 줘요 (창을 닫지 못하게)
 */
export default function StartWithAi({ recipeId, folderId, folderName, locked, onStarting }) {
  const app = canStartInApp()
  const [zip, setZip] = useState(null) // { name } 또는 받을 수 없는 이유 { blocked }
  const [zipBusy, setZipBusy] = useState(false)
  const [copied, setCopied] = useState('')
  const [starting, setStarting] = useState(false)
  const [message, setMessage] = useState('') // 다음에 할 일
  const [fail, setFail] = useState('') // 실패한 이유
  const timer = useRef(0)
  useEffect(() => () => clearTimeout(timer.current), [])

  // 복사를 누른 뒤에 서버를 기다리면 브라우저가 복사를 막을 수 있어서 폴더 이름을 미리 받아 둬요
  useEffect(() => {
    if (folderId == null) return undefined
    let alive = true
    // 그 사이 "ZIP으로 받기"가 먼저 답을 받았으면 늦게 온 이 답은 버려요
    getFolderZipLink(folderId).then(
      ({ fileName }) => alive && setZip((now) => now ?? { name: unzipped(fileName) }),
      (e) => alive && unusable(e) && setZip((now) => now ?? { blocked: e.message }),
    )
    return () => { alive = false }
  }, [folderId])

  const copy = async () => {
    const ok = await copyText(launchPrompt(zip?.name ?? zipFolderName(folderName)))
    setCopied(ok ? '복사했어요' : '복사하지 못했어요')
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setCopied(''), 2000)
  }

  // 받기 주소는 10분 뒤에 끝나서 누를 때마다 새로 받아요
  const download = async () => {
    setZipBusy(true)
    setMessage('')
    setFail('')
    try {
      const { downloadUrl, fileName } = await getFolderZipLink(folderId)
      setZip({ name: unzipped(fileName) }) // 지금 받는 ZIP 의 이름으로 복사해요
      const a = document.createElement('a')
      a.href = downloadUrl
      a.download = fileName
      a.click()
    } catch (e) {
      if (unusable(e)) setZip({ blocked: e.message })
      else if (e.status !== 401) setFail(e.message)
    } finally {
      setZipBusy(false)
    }
  }

  const start = async () => {
    setStarting(true)
    onStarting?.(true)
    setMessage('')
    setFail('')
    let reply = null
    try {
      reply = await window.orbitLaunch.start(Number(recipeId))
    } catch {
      // 아래에서 알 수 없는 실패로 알려요
    }
    setStarting(false)
    onStarting?.(false)
    if (reply?.ok) setMessage(startMessage(reply))
    else setFail(startMessage(reply))
  }

  if (!app && folderId == null) return null
  const files = folderId != null && !zip?.blocked
  return (
    <div className="cm-follow-start">
      {app && (
        <button type="button" className="btn btn-primary" disabled={locked || starting} onClick={start}>
          {starting ? '여는 중…' : 'Claude Code 로 시작'}
        </button>
      )}
      {files && (
        <div className="cm-follow-start-files">
          <button type="button" className={`btn btn-secondary${app ? ' btn-sm' : ''}`} onClick={copy}>
            <span aria-live="polite">{copied || '보낼 말 복사'}</span>
          </button>
          <button type="button" className={`btn btn-secondary${app ? ' btn-sm' : ''}`} disabled={zipBusy} onClick={download}>
            {zipBusy ? '준비 중…' : 'ZIP으로 받기'}
          </button>
        </div>
      )}
      {zip?.blocked && <p className="cm-follow-hint">{zip.blocked}</p>}
      <p className="cm-follow-hint" role="status">{message}</p>
      {fail && <p className="cm-follow-error" role="alert">{fail}</p>}
      {!app && /Windows/.test(navigator.userAgent) && (
        <p className="cm-follow-hint">
          Windows 앱의 클라우드에서 이 폴더를 열면 버튼 하나로 시작할 수 있어요{' '}
          <a href="/download" target="_blank" rel="noopener noreferrer">앱 받기</a>
        </p>
      )}
    </div>
  )
}
