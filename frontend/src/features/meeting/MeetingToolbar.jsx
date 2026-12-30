import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import Icon from '../../components/Icon.jsx'
import { showCopy } from '../../components/AskDialog.jsx'

/**
 * 회의 아래 조작 막대. transitions.dev 커뮤니티의 "Snapshot Toolbar"(Simon Rico) 구조를 옮겼어요.
 *   [패널 고르기(늘어나는 선택 표시) · 마이크 | 더보기 ▾ | 화면 공유(글자 모핑 + 아이콘 교체)] 빨간 나가기
 * 선택 표시는 motion/springs.js 가 .mt-bar-modes 를 찾아 그려요. 숫자(시간·곡선)는 meeting.css 의 --tb-* 에 있어요.
 */
export default function MeetingToolbar({
  panel, setPanel, peopleCount,
  micOn, canSpeak, onToggleMic,
  camOn, camBusy, onToggleCam, onPickDevice,
  splitOpen, onToggleSplit,
  sharing, onToggleShare,
  canEnd, ending, onEndAll, onLeave, meetingLink, recording, recordBusy, onToggleRecord,
}) {
  const barRef = useRef(null)
  const tip = useTooltip(barRef)
  const [menu, setMenu] = useState('closed') // closed | open | closing
  const [copied, setCopied] = useState(false)
  const optRef = useRef(null)

  const closeMenu = () => setMenu((m) => (m === 'open' ? 'closing' : m))
  useEffect(() => {
    if (menu !== 'closing') return undefined
    const t = setTimeout(() => setMenu('closed'), 150)
    return () => clearTimeout(t)
  }, [menu])
  useEffect(() => {
    if (menu !== 'open') return undefined
    const onDoc = (e) => { if (!optRef.current?.contains(e.target)) closeMenu() }
    const onKey = (e) => { if (e.key === 'Escape') closeMenu() }
    document.addEventListener('pointerdown', onDoc)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('pointerdown', onDoc)
      document.removeEventListener('keydown', onKey)
    }
  }, [menu])

  const copyLink = async () => {
    try {
      await navigator.clipboard.writeText(meetingLink)
      setCopied(true)
      setTimeout(() => setCopied(false), 1400)
    } catch {
      showCopy({ title: '회의 주소', description: '회의 주소를 복사해 주세요 (Ctrl+C)', value: meetingLink, confirmText: '닫기' })
    }
  }

  const micLive = micOn && canSpeak
  const togglePanel = (p) => setPanel(panel === p ? null : p)

  return (
    <footer className="mt-dock">
      <div className="mt-bar" ref={barRef} onPointerLeave={tip.hide}>
        <div className="mt-bar-modes" role="group" aria-label="옆 패널">
          <button type="button" className="mt-bar-icon" aria-pressed={panel === 'chat'} aria-label="회의 채팅"
            onClick={() => togglePanel('chat')} {...tip.trigger('회의 채팅')}>
            <Icon name="chat" size={19} />
          </button>
          <button type="button" className="mt-bar-icon" aria-pressed={panel === 'people'} aria-label={`참여자 ${peopleCount}명`}
            onClick={() => togglePanel('people')} {...tip.trigger(`참여자 ${peopleCount}명`)}>
            <Icon name="users" size={19} />
          </button>
        </div>

        <span className="mt-bar-sep" aria-hidden="true" />

        <button type="button" className={`mt-bar-icon mic ${micLive ? '' : 'is-off'}`} onClick={onToggleMic}
          onContextMenu={(e) => { tip.hide(); onPickDevice(e, 'mic') }}
          aria-pressed={!micLive} aria-label={micLive ? '마이크 끄기' : '마이크 켜기'}
          {...tip.trigger(`${micLive ? '마이크 끄기' : '마이크 켜기'} · 우클릭: 마이크·헤드셋 선택`)}>
          <IconSwap on={!micLive} a="mic" b="micOff" size={19} />
        </button>

        <button type="button" className={`mt-bar-icon cam ${camOn ? 'is-on' : 'is-off'}`} onClick={onToggleCam}
          onContextMenu={(e) => { tip.hide(); onPickDevice(e, 'cam') }}
          disabled={camBusy} aria-pressed={camOn} aria-label={camOn ? '카메라 끄기' : '카메라 켜기'}
          {...tip.trigger(`${camOn ? '카메라 끄기' : '카메라 켜기'} · 우클릭: 카메라 선택`)}>
          <IconSwap on={!camOn} a="video" b="videoOff" size={19} />
        </button>

        {onToggleRecord && (
          <button type="button" className={`mt-bar-icon rec ${recording ? 'is-on' : ''}`} onClick={onToggleRecord}
            disabled={recordBusy} aria-pressed={recording} aria-label={recording ? '녹음 중지' : '녹음 시작'}
            {...tip.trigger(recording ? '녹음 중지' : '녹음 시작')}>
            <Icon name="record" size={19} />
          </button>
        )}

        <span className="mt-bar-sep" aria-hidden="true" />

        <button type="button" className={`mt-bar-icon split ${splitOpen ? 'is-on' : ''}`} onClick={onToggleSplit}
          aria-pressed={splitOpen} aria-label={splitOpen ? '화면 분할 닫기' : '화면 분할 (파일 같이 보기)'}
          {...tip.trigger(splitOpen ? '화면 분할 닫기' : '화면 분할 · 파일 보기')}>
          <Icon name="split" size={19} />
        </button>

        <div className="mt-bar-opt-wrap" ref={optRef}>
          <button type="button" className="mt-bar-opt" aria-haspopup="menu" aria-expanded={menu === 'open'}
            onPointerEnter={tip.hide} onClick={() => { tip.hide(); if (menu === 'open') closeMenu(); else setMenu('open') }}>
            <span>더보기</span>
            <Icon name="chevronDown" size={14} />
          </button>
          {menu !== 'closed' && (
            <div className={`mt-bar-menu ${menu === 'open' ? 'is-open' : 'is-closing'}`} role="menu">
              <button type="button" role="menuitem" className="mt-bar-item" onClick={copyLink}>
                <span className="mt-bar-item-ic"><IconSwap on={copied} a="link" b="check" size={15} /></span>
                <span className="mt-bar-item-label"><MorphText text={copied ? '복사했어요' : '회의 주소 복사'} /></span>
              </button>
              {canEnd && (
                <button type="button" role="menuitem" className="mt-bar-item is-danger" disabled={ending}
                  onClick={() => { closeMenu(); onEndAll() }}>
                  <span className="mt-bar-item-ic"><Icon name="close" size={15} /></span>
                  <span className="mt-bar-item-label">모두 끝내기</span>
                </button>
              )}
            </div>
          )}
        </div>

        <button type="button" className={`mt-bar-cap ${sharing ? 'is-on' : ''}`} onPointerEnter={tip.hide}
          onClick={() => { closeMenu(); onToggleShare() }}
          aria-pressed={sharing}>
          <IconSwap on={sharing} a="screen" b="close" size={18} />
          <MorphText text={sharing ? '공유 중지' : '화면 공유'} />
        </button>

        <span className="mt-bar-tip" role="tooltip" aria-hidden={!tip.state.show} data-show={tip.state.show}
          style={{ '--tip-x': `${tip.state.x}px`, width: tip.state.w || undefined }}>
          <span ref={tip.textRef}>{tip.state.text}</span>
        </span>
      </div>

      {/* 나가기: 화면 공유 바로 옆 빨간 동그라미 (디스코드처럼) */}
      <button type="button" className="mt-dock-leave" onClick={onLeave} aria-label="회의에서 나가기" title="회의에서 나가기">
        <Icon name="leave" size={18} />
      </button>
    </footer>
  )
}

/** 두 아이콘을 겹쳐 두고 크기·흐림·투명도로 바꿔요 (Icon swap) */
function IconSwap({ on, a, b, size }) {
  return (
    <span className="mt-swap" data-state={on ? 'b' : 'a'} aria-hidden="true">
      <span className="mt-swap-ic" data-icon="a"><Icon name={a} size={size} /></span>
      <span className="mt-swap-ic" data-icon="b"><Icon name={b} size={size} /></span>
    </span>
  )
}

/**
 * 글자가 바뀔 때 같은 앞뒤 글자는 두고, 바뀐 글자만 한 자씩 흐려졌다 올라와요 (Text morph).
 * React 는 빈 span 만 그리고 글자는 여기서 직접 넣어요 (렌더링과 부딪히지 않게).
 */
function MorphText({ text }) {
  const ref = useRef(null)
  const prevRef = useRef(null)

  useLayoutEffect(() => {
    const el = ref.current
    const prev = prevRef.current
    prevRef.current = text
    if (prev == null || prev === text || matchMedia('(prefers-reduced-motion: reduce)').matches) {
      el.textContent = text
      return undefined
    }
    let a = 0
    while (a < prev.length && a < text.length && prev[a] === text[a]) a++
    let b = 0
    while (b < prev.length - a && b < text.length - a && prev[prev.length - 1 - b] === text[text.length - 1 - b]) b++
    const oldPart = prev.slice(a, prev.length - b)
    const newPart = text.slice(a, text.length - b)

    const chars = (cls, str) => {
      const host = document.createElement('span')
      host.className = cls
      host.setAttribute('aria-hidden', 'true')
      ;[...str].forEach((c, i) => {
        const s = document.createElement('span')
        s.className = 'mt-morph-ch'
        s.style.setProperty('--i', i)
        s.textContent = c
        host.append(s)
      })
      return host
    }
    const swap = document.createElement('span')
    swap.className = 'mt-morph-swap'
    const out = chars('mt-morph-old', oldPart)
    const inn = chars('mt-morph-new', newPart)
    swap.append(out, inn)
    el.textContent = ''
    el.append(text.slice(0, a), swap, text.slice(text.length - b))
    swap.style.width = `${out.getBoundingClientRect().width}px`
    void swap.offsetWidth
    swap.classList.add('is-morphing')
    swap.style.width = `${inn.getBoundingClientRect().width}px`
    const t = setTimeout(() => { el.textContent = text }, 180 + 35 * Math.max(oldPart.length, newPart.length) + 120)
    return () => clearTimeout(t)
  }, [text])

  return <span className="mt-morph" ref={ref} aria-live="polite" aria-label={text} />
}

/** 막대 안 버튼들이 같이 쓰는 말풍선. 버튼 사이를 옮겨 다니며 너비가 맞춰져요 */
function useTooltip(barRef) {
  const [state, setState] = useState({ show: false, text: '', x: 0, w: 0, instant: true })
  const textRef = useRef(null)
  const pending = useRef(null)

  useLayoutEffect(() => {
    if (!pending.current || !textRef.current || !barRef.current) return
    const trigger = pending.current
    pending.current = null
    const w = Math.ceil(textRef.current.scrollWidth + 24)
    const bar = barRef.current.getBoundingClientRect()
    const r = trigger.getBoundingClientRect()
    setState((s) => ({ ...s, show: true, w, x: Math.round(r.left - bar.left + r.width / 2 - w / 2) }))
  }, [state.text, barRef])

  const show = (e, text) => {
    pending.current = e.currentTarget
    setState((s) => (s.text === text ? s : { ...s, text }))
    if (state.text === text) {
      // 같은 글이면 바로 자리만 옮겨요
      const bar = barRef.current.getBoundingClientRect()
      const r = e.currentTarget.getBoundingClientRect()
      setState((s) => ({ ...s, show: true, x: Math.round(r.left - bar.left + r.width / 2 - s.w / 2) }))
      pending.current = null
    }
  }
  const hide = () => setState((s) => ({ ...s, show: false }))

  return {
    state,
    textRef,
    hide,
    trigger: (text) => ({
      onPointerEnter: (e) => show(e, text),
      onFocus: (e) => show(e, text),
      onBlur: hide,
    }),
  }
}
