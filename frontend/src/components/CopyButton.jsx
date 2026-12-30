import { useEffect, useRef, useState } from 'react'
import Icon from './Icon.jsx'

/**
 * 복사 버튼. 누르면 아이콘이 체크로 톡 바뀌고 글자가 위로 굴러 "복사됨" 이 돼요.
 *   <CopyButton text={url} />
 *   <CopyButton text={url} label="주소 복사" onError={() => setError('...')} />
 * 모양은 motion/motion.css 의 .copy-btn 에 있어요.
 */
export default function CopyButton({
  text,
  label = '복사',
  doneLabel = '복사됨',
  className = 'btn btn-secondary',
  onCopied,
  onError,
}) {
  const [done, setDone] = useState(false)
  const timer = useRef(0)

  useEffect(() => () => clearTimeout(timer.current), [])

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text)
    } catch {
      onError?.()
      return
    }
    setDone(true)
    onCopied?.()
    clearTimeout(timer.current)
    timer.current = setTimeout(() => setDone(false), 1800)
  }

  return (
    <button type="button" className={`${className} copy-btn${done ? ' is-done' : ''}`} onClick={copy}>
      <span className="copy-btn-icon" aria-hidden="true">
        <Icon name="copy" size={15} className="is-copy" />
        <Icon name="check" size={15} className="is-check" filled />
      </span>
      <span className="copy-btn-label">
        <span className="is-idle-text" aria-hidden={done}>{label}</span>
        <span className="is-done-text" aria-hidden={!done}>{doneLabel}</span>
      </span>
      <span className="sr-only" aria-live="polite">{done ? doneLabel : ''}</span>
    </button>
  )
}
