import { useEffect, useState } from 'react'
import Icon from './Icon.jsx'
import './desktop-downloads.css'

/** 끝난 다운로드는 이만큼 지나면 목록에서 사라져요 */
const DONE_HIDE_MS = 10000

function size(n) {
  if (!n || n < 0) return '0 B'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  if (n < 1024 * 1024 * 1024) return `${(n / 1024 / 1024).toFixed(1)} MB`
  return `${(n / 1024 / 1024 / 1024).toFixed(2)} GB`
}

/**
 * 데스크톱 앱에서 파일을 내려받을 때 오른쪽 아래에 진행 상황을 보여 줘요.
 * 브라우저(웹)는 자체 다운로드 표시가 있어서 데스크톱 앱에서만 그려요.
 */
export default function DesktopDownloads() {
  const api = typeof window !== 'undefined' ? window.orbitDesktop?.downloads : null
  const [list, setList] = useState([]) // [{ id, name, received, total, state, doneAt }]

  useEffect(() => {
    if (!api?.onUpdate) return undefined
    return api.onUpdate((d) => {
      setList((cur) => {
        const done = d.state !== 'progressing'
        const prev = cur.find((x) => x.id === d.id)
        const next = { ...d, doneAt: done ? (prev?.doneAt ?? Date.now()) : null }
        return prev ? cur.map((x) => (x.id === d.id ? next : x)) : [...cur, next]
      })
    })
  }, [api])

  // 끝난 것은 잠시 뒤 사라져요 (마우스를 올려 두면 기다려요)
  const [hover, setHover] = useState(false)
  useEffect(() => {
    if (hover) return undefined
    const done = list.filter((d) => d.doneAt)
    if (!done.length) return undefined
    const soonest = Math.min(...done.map((d) => d.doneAt + DONE_HIDE_MS))
    const t = setTimeout(() => {
      const now = Date.now()
      setList((cur) => cur.filter((d) => {
        const drop = d.doneAt && d.doneAt + DONE_HIDE_MS <= now
        if (drop) api?.forget?.(d.id)
        return !drop
      }))
    }, Math.max(soonest - Date.now(), 0) + 50)
    return () => clearTimeout(t)
  }, [list, hover, api])

  if (!api || !list.length) return null

  const close = (id) => {
    api.forget?.(id)
    setList((cur) => cur.filter((d) => d.id !== id))
  }

  return (
    <section className="dl-stack" aria-label="내려받기" aria-live="polite"
      onMouseEnter={() => setHover(true)} onMouseLeave={() => setHover(false)}>
      {list.map((d) => {
        const pct = d.total > 0 ? Math.min(100, Math.round((d.received / d.total) * 100)) : null
        const busy = d.state === 'progressing'
        const ok = d.state === 'completed'
        const status = busy
          ? (pct != null ? `${size(d.received)} / ${size(d.total)} · ${pct}%` : `${size(d.received)} 받는 중`)
          : ok ? `다 받았어요 · ${size(d.total || d.received)}`
            : d.state === 'cancelled' ? '취소했어요' : '받지 못했어요'
        return (
          <div key={d.id} className={`dl-item is-${d.state}`}>
            <span className="dl-icon" aria-hidden="true">
              <Icon name={ok ? 'checkCircle' : busy ? 'download' : 'alert'} size={18} />
            </span>
            <div className="dl-body">
              <b className="dl-name" title={d.name}>{d.name}</b>
              <span className="dl-status num">{status}</span>
              {busy && (
                <span className={`dl-bar${pct == null ? ' is-unknown' : ''}`} role="progressbar"
                  aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct ?? undefined} aria-label={`${d.name} 받는 중`}>
                  <span style={pct != null ? { width: `${pct}%` } : undefined} />
                </span>
              )}
              {ok && (
                <span className="dl-acts">
                  <button type="button" className="dl-link" onClick={() => api.open(d.id)}>열기</button>
                  <button type="button" className="dl-link" onClick={() => api.show(d.id)}>폴더에서 보기</button>
                </span>
              )}
            </div>
            {busy
              ? <button type="button" className="icon-btn dl-x" aria-label={`${d.name} 내려받기 취소`} title="취소" onClick={() => api.cancel(d.id)}><Icon name="close" size={14} /></button>
              : <button type="button" className="icon-btn dl-x" aria-label="닫기" onClick={() => close(d.id)}><Icon name="close" size={14} /></button>}
          </div>
        )
      })}
    </section>
  )
}
