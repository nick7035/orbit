// 사진 없는 설계도 카드에 그리는 "궤도와 행성" 그림.
// 글 번호(id)로 색 · 궤도 기울기 · 행성 자리를 정해서 같은 글은 늘 같은 그림이에요.
import './OrbitCover.css'

export default function OrbitCover({ id, label }) {
  const n = Math.abs(Math.trunc(Number(id))) || 0
  const tint = n % 4
  const tilt = -18 + (n % 5) * 9
  const a = (((n * 47) % 360) * Math.PI) / 180
  const px = Math.round(140 + 118 * Math.cos(a))
  const py = Math.round(88 + 40 * Math.sin(a))

  return (
    <span className="cm-orbit-cover" data-tint={tint}>
      <svg aria-hidden="true" focusable="false" viewBox="0 0 280 175" preserveAspectRatio="xMidYMid slice">
        <g transform={`rotate(${tilt} 140 88)`} fill="none" stroke="currentColor" strokeOpacity=".28" strokeWidth="1.5">
          <ellipse cx="140" cy="88" rx="118" ry="40" />
          <ellipse cx="140" cy="88" rx="74" ry="25" />
          <circle cx={px} cy={py} r="6" fill="currentColor" fillOpacity=".8" stroke="none" />
        </g>
        <circle cx="140" cy="88" r="15" fill="currentColor" />
      </svg>
      {label && <span className="cm-orbit-chip">{label}</span>}
    </span>
  )
}
