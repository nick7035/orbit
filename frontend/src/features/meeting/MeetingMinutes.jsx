import { useCallback, useEffect, useRef, useState } from 'react'
import { get, post } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import VoiceStatus from './VoiceStatus.jsx'

function toMarkdown(title, content, truncated, limitMinutes) {
  const lines = [`# ${title || '회의'} 회의록`]
  if (truncated) {
    lines.push('', `> ${limitMinutes ? `현재 플랜 기준 처음 ${limitMinutes}분까지 정리했어요.` : '회의나 채팅이 길어서 일부만 정리했어요.'}`)
  }
  if (content.overview) {
    lines.push('', '## 핵심 요약', content.overview)
  }
  if (content.agendas?.length) {
    lines.push('', '## 안건별 논의')
    content.agendas.forEach((a, i) => {
      lines.push('', `### ${i + 1}. ${a.title}`)
      ;(a.points ?? []).forEach((p) => lines.push(`- ${p}`))
    })
  }
  if (content.decided?.length) {
    lines.push('', '## 결정 사항')
    content.decided.forEach((d) => lines.push(`- ${d}`))
  }
  if (content.discussing?.length) {
    lines.push('', '## 추가 논의')
    content.discussing.forEach((d) => lines.push(`- ${d}`))
  }
  if (content.actionItems?.length) {
    lines.push('', '## 할 일')
    content.actionItems.forEach((item) => {
      const meta = [item.assignee, item.dueDate].filter(Boolean).join(' · ')
      lines.push(`- [ ] ${item.title}${meta ? ` (${meta})` : ''}`)
      if (item.reason) lines.push(`  - ${item.reason}`)
    })
  }
  return lines.join('\n')
}

/** 회의 내역의 AI 회의록 (수동 생성 + 비동기 큐 완료 실시간 반영) */
export default function MeetingMinutes({ meetingId, title, live = false }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [copied, setCopied] = useState(false)
  const seq = useRef(0)
  const dialog = useAsk()

  const load = useCallback(async () => {
    const n = ++seq.current
    try {
      const res = await get(`/api/meetings/${meetingId}/minutes`)
      if (n === seq.current) {
        setData(res)
        setError('')
      }
    } catch (e) {
      if (n === seq.current) setError(e.message)
    }
  }, [meetingId])

  useEffect(() => {
    setData(null)
    setError('')
    load()
    const off = subscribe('/user/queue/meetings', (e) => {
      if (String(e.meetingId) !== String(meetingId)) return
      if (e.event === 'MINUTES_CHANGED' || e.event === 'TRANSCRIPT_CHANGED'
        || e.event === 'RECORDING_STARTED' || e.event === 'RECORDING_STOPPED'
        || e.event === 'MEETING_ENDED' || e.event === 'MEETING_CHANGED') {
        load()
      }
    })
    // onStatus 는 지금 상태로 바로 한 번 불러요. 위에서 이미 불렀으니 그건 건너뛰고, 다시 붙을 때만 새로 받아요
    let firstStatus = true
    const offStatus = onStatus((s) => {
      const init = firstStatus
      firstStatus = false
      if (s === 'connected' && !init) load()
    })
    return () => { seq.current += 1; off(); offStatus() }
  }, [meetingId, load, live])

  // 음성을 글로 바꾸길 기다리는 중이면, 기다리는 시간이 지나 만들 수 있게 됐는지 가끔 다시 봐요
  const waitingParts = data?.waitingParts ?? 0
  const blocked = !!data && !data.canGenerate
  useEffect(() => {
    if (!waitingParts || !blocked) return undefined
    const t = setInterval(load, 60_000)
    return () => clearInterval(t)
  }, [waitingParts, blocked, load])

  const generate = async () => {
    if (waitingParts > 0) {
      const ok = await dialog.confirm({
        title: '음성 일부를 빼고 만들까요?',
        description: `아직 글로 바뀌지 않은 음성이 ${waitingParts}개 있어요. 지금 만들면 그 말은 회의록에 들어가지 않아요. 나중에 다시 만들 수 있어요.`,
        confirmText: '빼고 만들기',
      })
      if (!ok) return
    }
    if (waitingParts === 0 && data?.status === 'DONE' && data.content) {
      const ok = await dialog.confirm({
        title: 'AI 회의록을 다시 만들까요?',
        description: '기존 회의록은 새로 작성한 내용으로 바뀌어요.',
        confirmText: '다시 만들기',
      })
      if (!ok) return
    }
    setBusy(true)
    setError('')
    // 만드는 사이 실시간 알림으로 다시 받은 게 있으면 그게 더 새것이에요 (순번으로 가려요)
    const n = ++seq.current
    try {
      const res = await post(`/api/meetings/${meetingId}/minutes`)
      if (n === seq.current) setData(res)
    } catch (e) {
      setError(e.message)
      load()
    } finally {
      setBusy(false)
    }
  }

  const copy = async () => {
    if (!data?.content) return
    try {
      await navigator.clipboard.writeText(toMarkdown(title, data.content, data.truncated, data.limitMinutes))
      setCopied(true)
      setTimeout(() => setCopied(false), 1400)
    } catch {
      setError('복사하지 못했어요. 글을 직접 골라서 복사해 주세요.')
    }
  }

  const status = data?.status ?? 'NONE'
  const working = status === 'PENDING' || status === 'RUNNING'
  const content = data?.content
  const limitHint = data?.planLimitMinutes > 0
    ? `현재 기본 플랜은 처음 ${data.planLimitMinutes}분까지 정리해요.`
    : ''

  return (
    <section className="mt-minutes" aria-label="AI 회의록" ref={menuScope(() => ({
      title: 'AI 회의록',
      items: [
        data?.available && !working && { key: 'mn-make', label: status === 'DONE' ? '회의록 다시 만들기' : 'AI 회의록 만들기', icon: 'sparkles', disabled: busy || !data.canGenerate, onSelect: generate },
        { key: 'mn-load', label: '회의록 새로고침', icon: 'refresh', onSelect: load },
      ],
    }))}>
      <div className="mt-voice-head">
        <h3 className="mt-sec">AI 회의록</h3>
        {content && (
          <button type="button" className="btn btn-sm" onClick={copy}>
            <Icon name={copied ? 'check' : 'copy'} size={14} /> {copied ? '복사했어요' : '전체 복사'}
          </button>
        )}
        {data?.available && !working && (
          <button
            type="button"
            className={`btn btn-sm ${status === 'NONE' || status === 'FAILED' ? 'btn-primary' : ''}`}
            onClick={generate}
            disabled={busy || !data.canGenerate}
          >
            {status === 'DONE' ? '다시 만들기' : 'AI 회의록 만들기'}
          </button>
        )}
      </div>

      {error && (
        <div className="error-banner" role="alert">
          {error}{' '}
          <button type="button" className="btn btn-sm" onClick={load}>새로고침</button>
        </div>
      )}

      <VoiceStatus meetingId={meetingId} />

      {data === null && !error && <p className="muted">회의록 상태를 불러오는 중…</p>}

      {data && !data.available && (
        <p className="muted">{data.blockReason || 'AI 회의록 기능을 아직 사용할 수 없어요.'}</p>
      )}

      {data?.available && working && (
        <p className="mt-voice-state" role="status">
          <span className="mt-min-spinner" aria-hidden="true" />
          <span>AI가 음성 기록과 회의 채팅을 정리하고 있어요. 끝나면 여기에 바로 나타나요.</span>
        </p>
      )}

      {data?.available && status === 'FAILED' && (
        <p className="mt-voice-state is-bad" role="alert">
          <Icon name="alert" size={15} />
          <span>{data.error || 'AI 회의록을 만들지 못했어요.'}</span>
        </p>
      )}

      {data?.available && status === 'NONE' && (
        <p className="muted">
          {data.blockReason
            ? data.blockReason
            : `음성 기록과 회의 채팅을 바탕으로 안건·결정 사항·할 일을 정리해 드려요.${limitHint ? ` ${limitHint}` : ''}`}
        </p>
      )}

      {content && (
        <div className="mt-min-doc">
          {data.truncated && (
            <p className="mt-min-limit" role="note">
              <Icon name="clock" size={14} />
              <span>
                {data.limitMinutes
                  ? `현재 플랜 기준 처음 ${data.limitMinutes}분까지 정리했어요.`
                  : '회의나 채팅이 길어서 일부만 정리했어요.'}
              </span>
            </p>
          )}

          {content.overview && (
            <div className="mt-min-group">
              <h4>핵심 요약</h4>
              <p className="mt-min-overview">{content.overview}</p>
            </div>
          )}

          {content.agendas?.length > 0 && (
            <div className="mt-min-group">
              <h4>안건별 논의 <span className="num">{content.agendas.length}</span></h4>
              <ol className="mt-min-agendas">
                {content.agendas.map((a, i) => (
                  <li key={`${a.title}-${i}`}>
                    <b>{i + 1}. {a.title}</b>
                    {a.points?.length > 0 && (
                      <ul>
                        {a.points.map((pt, j) => <li key={j}>{pt}</li>)}
                      </ul>
                    )}
                  </li>
                ))}
              </ol>
            </div>
          )}

          {content.decided?.length > 0 && (
            <div className="mt-min-group">
              <h4>결정 사항 <span className="num">{content.decided.length}</span></h4>
              <ul className="mt-min-marks">
                {content.decided.map((d, i) => (
                  <li key={i}><span className="mt-min-dot is-filled" aria-hidden="true" /><span>{d}</span></li>
                ))}
              </ul>
            </div>
          )}

          {content.discussing?.length > 0 && (
            <div className="mt-min-group">
              <h4>추가 논의 <span className="num">{content.discussing.length}</span></h4>
              <ul className="mt-min-marks">
                {content.discussing.map((d, i) => (
                  <li key={i}><span className="mt-min-dot is-open" aria-hidden="true" /><span>{d}</span></li>
                ))}
              </ul>
            </div>
          )}

          {content.actionItems?.length > 0 && (
            <div className="mt-min-group">
              <h4>할 일 <span className="num">{content.actionItems.length}</span></h4>
              <ul className="mt-min-actions">
                {content.actionItems.map((item, i) => (
                  <li key={i}>
                    <div className="mt-min-action-top">
                      <b>{item.title}</b>
                      {item.assignee && <span className="badge">{item.assignee}</span>}
                      {item.dueDate && <span className="badge num">{item.dueDate}</span>}
                    </div>
                    {item.reason && <p className="muted">{item.reason}</p>}
                  </li>
                ))}
              </ul>
            </div>
          )}

          <p className="muted mt-voice-note mt-min-foot">
            <Icon name="sparkles" size={13} className="icon-inline" />
            AI가 음성 기록과 회의 채팅을 바탕으로 정리했어요.{limitHint && !data.truncated ? ` ${limitHint}` : ''}
          </p>
        </div>
      )}

      {dialog.node}
    </section>
  )
}
