import { useEffect, useRef, useState } from 'react'
import Icon from '../../../src/components/Icon.jsx'

// 서버가 빨리 끝나도 버튼이 이만큼은 채워져요. 너무 빨리 끝나면 무엇이 됐는지 보이지 않아서요
const FILL_MS = 800
// "발사 완료"를 이만큼 보여 준 뒤 처음 모습으로 돌아가요 (다른 팀에 또 발사할 수 있게)
const DONE_MS = 1200

/**
 * 발사 버튼 (조용한 버전): 누르면 버튼이 왼쪽부터 채워지고 → 체크와 함께 "발사 완료" → onDone(결과).
 * 움직임은 motion.css 의 .cm-launch 예요. 알림(토스트)은 부르는 쪽이 띄워요 (창이 닫혀도 남게).
 *
 *   <LaunchButton onLaunch={() => followRecipe(id, teamId)} onDone={(result) => ...} note="할 일 카드 1장과 파일로 만들어요" />
 *
 * 실패하면 처음 모습으로 돌아가고 onError 로 에러를 넘겨요 (에러 문구는 부르는 쪽이 보여 줘요).
 * onBusyChange(true/false): 누른 때부터 "발사 완료" 연출이 끝날 때까지(실패하면 바로) true 예요.
 * 그 사이 창이 닫혀 버튼이 사라져도 성공이면 연출 없이 바로 onDone, 실패면 onError 를 불러요.
 */
export default function LaunchButton({
  onLaunch,
  onDone,
  onError,
  onBusyChange,
  label = '내 Orbit 으로 발사',
  doneLabel = '발사 완료',
  note,
  disabled = false,
  secondary = false,
}) {
  const [state, setState] = useState('idle') // idle | loading | done
  const alive = useRef(true)
  // 개발 모드(StrictMode)는 붙였다 뗐다 다시 붙여요. 다시 붙을 때 true 로 돌려놔야 결과를 버리지 않아요
  useEffect(() => {
    alive.current = true
    return () => { alive.current = false }
  }, [])

  const launch = async () => {
    if (state !== 'idle') return
    setState('loading')
    onBusyChange?.(true)
    try {
      const [result] = await Promise.all([onLaunch(), new Promise((ok) => setTimeout(ok, FILL_MS))])
      if (!alive.current) {
        // 버튼이 이미 사라졌어요. 연출을 기다리지 않고 결과만 알려요
        onBusyChange?.(false)
        onDone?.(result)
        return
      }
      setState('done')
      await new Promise((ok) => setTimeout(ok, DONE_MS))
      onBusyChange?.(false)
      onDone?.(result)
      if (alive.current) setState('idle')
    } catch (e) {
      onBusyChange?.(false)
      if (alive.current) setState('idle')
      onError?.(e)
    }
  }

  return (
    <div className="cm-launch-wrap">
      <button
        type="button"
        className={`cm-launch${secondary ? ' is-secondary' : ''}${state === 'done' ? ' is-done' : ''}`}
        style={{ '--cm-launch-ms': `${FILL_MS}ms` }}
        disabled={disabled || state !== 'idle'}
        aria-busy={state === 'loading'}
        onClick={launch}
      >
        {state === 'loading' && <span className="cm-launch-fill" aria-hidden="true" />}
        {state === 'done' && <Icon name="check" size={18} className="cm-launch-check" />}
        {state === 'idle' ? label : state === 'loading' ? '발사하는 중…' : doneLabel}
      </button>
      {note && <p className="cm-launch-note">{note}</p>}
    </div>
  )
}
