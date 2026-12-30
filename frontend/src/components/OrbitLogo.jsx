/**
 * orbit 브랜드 로고 (공식 오픈 궤도 링 + 코발트 위성 점 벡터 컴포넌트)
 * - 약 -34° 기울어진 슬림 타원 궤도 링 + 우상단 절단 개구부에 밀착한 코발트 위성 도트 + 기하학적 소문자 orbit 워드마크
 * @param {'lockup' | 'mark' | 'appIcon'} variant
 * @param {string} [suffix] lockup 뒤에 이어 붙일 서비스 이름 (예: '마켓' → "orbit마켓").
 *   orbit 글자와 같은 글꼴·굵기·기준선으로 같은 그림 안에 그려서 한 덩어리 로고로 보여요. 색은 CSS 의 --brand-suffix
 */
export default function OrbitLogo({ variant = 'lockup', height = 24, suffix }) {
  if (variant === 'appIcon') {
    return (
      <svg
        width={height}
        height={height}
        viewBox="0 0 64 64"
        fill="none"
        aria-hidden="true"
        className="orbit-logo-svg"
      >
        <rect width="64" height="64" rx="16" fill="#111214" />
        <g transform="rotate(-34 32 33)">
          <path
            d="M46.5 22.8A23 11.6 0 1 0 51.8 39.2"
            stroke="#F5F6F2"
            strokeWidth="5.1"
            strokeLinecap="butt"
          />
          <circle cx="51.6" cy="30.2" r="5.2" fill="var(--brand-dot, #0047ff)" />
        </g>
      </svg>
    )
  }

  if (variant === 'mark') {
    return (
      <svg
        width={Math.round(height * 1.32)}
        height={height}
        viewBox="0 0 54 40"
        fill="none"
        aria-hidden="true"
        className="orbit-logo-svg"
      >
        <g transform="rotate(-34 26 21)">
          <path
            d="M39.2 12.2A21.2 10.4 0 1 0 43.8 27.2"
            stroke="currentColor"
            strokeWidth="4.4"
            strokeLinecap="butt"
          />
          <circle cx="43.8" cy="19.1" r="4.6" fill="var(--brand-dot, #0047ff)" />
        </g>
      </svg>
    )
  }

  // 이어 붙일 이름이 있으면 그만큼 그림을 넓혀요 (한글 한 글자 ≈ 30, 앞 간격 4)
  const extra = suffix ? 4 + [...suffix].length * 30 : 0
  const width = Math.round((height * (148 + extra)) / 40)
  return (
    <svg
      width={width}
      height={height}
      viewBox={`0 0 ${148 + extra} 40`}
      fill="none"
      role="img"
      aria-label={suffix ? `orbit ${suffix}` : 'orbit'}
      className="orbit-logo-svg"
    >
      <g transform="rotate(-34 25 22)">
        <path
          d="M37.8 13.4A20.5 10 0 1 0 42.3 27.6"
          stroke="currentColor"
          strokeWidth="4.2"
          strokeLinecap="butt"
        />
        <circle cx="42.4" cy="19.8" r="4.5" fill="var(--brand-dot, #0047ff)" />
      </g>
      <text
        x="52"
        y="30.5"
        fill="currentColor"
        style={{ fontFamily: 'var(--font-display)' }}
        fontWeight="800"
        fontSize="29.5"
        letterSpacing="-0.035em"
      >
        orbit
        {suffix && <tspan dx="4" fill="var(--brand-suffix, currentColor)">{suffix}</tspan>}
      </text>
    </svg>
  )
}
