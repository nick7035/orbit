import { useRef } from 'react'

/**
 * 숫자가 바뀌면 굴러가며 바뀌어요: 늘면 아래에서 위로, 줄면 위에서 아래로 (motion.css 의 .cm-roll).
 * 처음 그릴 때는 움직이지 않아요.
 */
export default function RollNumber({ value }) {
  const prev = useRef(value)
  const dir = useRef('')
  if (prev.current !== value) {
    dir.current = value > prev.current ? 'is-up' : 'is-down'
    prev.current = value
  }
  return (
    <span className={`cm-roll ${dir.current}`}>
      {/* key: 값이 바뀌면 새로 그려서 움직임이 다시 시작돼요 */}
      <span key={value}>{value.toLocaleString()}</span>
    </span>
  )
}
