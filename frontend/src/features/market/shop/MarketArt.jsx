// 사진이 없는 서비스에만 쓰는 분야별 포스터. 실제 작업물과 구분되도록 추상 도형으로 구성해요.
const series = (n, draw) => Array.from({ length: n }, (_, i) => <g key={i}>{draw(i)}</g>)

const posters = {
  DEV_APP: <><rect width="400" height="260" fill="#c4b8ff" />
    {series(13, i => <rect x={65+i*12} y={-54+i*10} width="174" height="230" rx="40" fill={i===12?'#242039':'#927ef7'} stroke="#211b39" strokeWidth="2" transform="rotate(28 200 130)" />)}
    <circle cx="263" cy="160" r="34" fill="#d9fc76" /></>,
  DEV_WEB: <><rect width="400" height="260" fill="#1447c7" />
    {series(24, i => <ellipse cx={38+i*14} cy="130" rx="88" ry="162" transform={`rotate(${i*6-70} ${38+i*14} 130)`} fill="none" stroke="#d6f7ff" strokeWidth="2.4" />)}</>,
  DESIGN: <><rect width="400" height="260" fill="#ffc3ad" />
    {series(16, i => <ellipse cx="200" cy="51" rx="29" ry="66" fill="#fa481b" transform={`rotate(${i*22.5} 200 130)`} />)}
    <circle cx="200" cy="130" r="52" fill="#241c1a" /></>,
  DOC: <><rect width="400" height="260" fill="#dae8bd" />
    {series(12, i => <path transform={`translate(${i*13} ${i*6})`} d="M-20 240 86 -45 268 -45 162 240Z" fill={i%2?'#0e5846':'#faf6e9'} stroke="#0e5846" strokeWidth="2" />)}</>,
  VIDEO: <><rect width="400" height="260" fill="#251938" />
    {series(18, i => <path d="M120 0 355 130 120 260Z" transform={`translate(${i*10-105} 0)`} fill="none" stroke={i%2?'#ff85de':'#ffb578'} strokeWidth="4" />)}</>,
  MARKETING: <><rect width="400" height="260" fill="#ffe16d" />
    {series(9, i => <circle cx={32+i*44} cy={210-i*22} r={18+i*8} fill="#161617" stroke="#ffe16d" strokeWidth="3" />)}</>,
}

export function ServicePoster({ category }) {
  return <svg className="market-poster" viewBox="0 0 400 260" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
    {posters[category] ?? posters.DEV_WEB}
  </svg>
}

/** 종이 한 장: 옅은 그림자 + 바탕. (x, y) 는 가운데, 안의 그림은 왼쪽 위가 0,0 */
export function Sheet({ x, y, w, h, r = 0, round = 8, fill = '#fff', children }) {
  return <g transform={`translate(${x} ${y}) rotate(${r}) translate(${-w / 2} ${-h / 2})`}>
    <rect x="3" y="6" width={w} height={h} rx={round} fill="#1c1b19" opacity=".13" />
    <rect width={w} height={h} rx={round} fill={fill} />
    {children}
  </g>
}

/**
 * 첫 화면 그림: 마켓에서 맡길 수 있는 것들을 책상에 늘어놓은 모습
 * (발표 자료 · 공연 포스터 · 예약 앱 · 빵집 명함 · 메모).
 */
export function WorkDesk() {
  return <svg className="market-print" viewBox="0 0 600 330" aria-hidden="true" fontFamily="inherit">
    {/* 발표 자료 */}
    <Sheet x={150} y={112} w={228} h={138} r={-7}>
      <text x="18" y="34" fontSize="16" fontWeight="800" fill="#1c1b19">이번 학기 결과</text>
      <rect x="18" y="44" width="72" height="5" rx="2.5" fill="#d9d6cd" />
      {[26, 38, 32, 50, 66].map((h, i) => <rect key={i} x={18 + i * 25} y={122 - h} width="17" height={h} rx="3" fill={i === 4 ? '#ff582e' : '#ffd2c2'} />)}
      <circle cx="182" cy="88" r="27" fill="#e4e1d8" />
      <path d="M182 88V61a27 27 0 1 1-25.7 35.3z" fill="#2f5d50" />
    </Sheet>
    {/* 공연 포스터 */}
    <Sheet x={318} y={142} w={150} h={208} r={4} round={5} fill="#24407a">
      <text x="16" y="42" fontSize="25" fontWeight="800" fill="#fff6e4">겨울밤</text>
      <text x="16" y="72" fontSize="25" fontWeight="800" fill="#fff6e4">음악회</text>
      <text x="17" y="92" fontSize="10.5" fill="#fff6e4" opacity=".8">1월 23일 저녁 7시</text>
      <circle cx="112" cy="122" r="17" fill="#ffd166" />
      {/* 기타 */}
      <g transform="translate(66 158) rotate(38)">
        <rect x="-4.5" y="-68" width="9" height="56" fill="#7a4a2b" />
        <rect x="-8" y="-82" width="16" height="18" rx="3" fill="#4d2d1a" />
        <path d="M0-20c13 0 19 7 18 16-1 6 7 9 7 20 0 14-11 22-25 22s-25-8-25-22c0-11 8-14 7-20-1-9 5-16 18-16z" fill="#e08a4a" />
        <circle cy="10" r="7.5" fill="#4d2d1a" />
        <rect x="-10" y="25" width="20" height="4" rx="2" fill="#4d2d1a" />
      </g>
    </Sheet>
    {/* 예약 앱 */}
    <Sheet x={476} y={158} w={126} h={250} r={8} round={22} fill="#1c1b19">
      <rect x="6" y="6" width="114" height="238" rx="17" fill="#fffdf8" />
      <text x="18" y="40" fontSize="14" fontWeight="800" fill="#1c1b19">언제 올까요?</text>
      {Array.from({ length: 20 }, (_, i) => {
        const on = i === 8
        const [cx, cy] = [23 + (i % 5) * 20, 66 + Math.floor(i / 5) * 21]
        return <g key={i}>
          {on && <circle cx={cx} cy={cy} r="9.5" fill="#ff582e" />}
          <text x={cx} y={cy + 3.5} fontSize="9.5" textAnchor="middle" fontWeight={on ? 800 : 500} fill={on ? '#fff' : '#5b5953'}>{i + 5}</text>
        </g>
      })}
      {['오후 2:00', '오후 4:30'].map((t, i) => <g key={t} transform={`translate(${16 + i * 48} 152)`}>
        <rect width="44" height="23" rx="11.5" fill={i ? '#fff' : '#ffe6dc'} stroke={i ? '#e3e1da' : '#ff582e'} />
        <text x="22" y="15" fontSize="8.5" fontWeight="700" textAnchor="middle" fill={i ? '#5b5953' : '#b83b18'}>{t}</text>
      </g>)}
      <rect x="16" y="198" width="94" height="30" rx="15" fill="#1c1b19" />
      <text x="63" y="217" fontSize="11" fontWeight="700" textAnchor="middle" fill="#fff">예약하기</text>
    </Sheet>
    {/* 빵집 명함 */}
    <Sheet x={196} y={246} w={186} h={108} r={5} round={7} fill="#f7e3c3">
      <g transform="translate(18 20)">
        <path d="M2 30C2 12 16 4 33 4s31 8 31 26c0 9-5 14-12 14H14C7 44 2 39 2 30z" fill="#c9762f" />
        <path d="M7 28C7 14 19 8 33 8s26 6 26 20z" fill="#eaa75c" />
        <path d="M20 13l6 13M32 11l6 14M45 14l5 11" stroke="#fdebd0" strokeWidth="3.5" strokeLinecap="round" />
      </g>
      <text x="96" y="45" fontSize="20" fontWeight="800" fill="#6b3a17">오븐일기</text>
      <text x="96" y="61" fontSize="9.5" fill="#6b3a17" opacity=".75">매일 아침 구워요</text>
      <path d="M18 82h150" stroke="#6b3a17" strokeOpacity=".25" />
      <text x="18" y="97" fontSize="9" fill="#6b3a17" opacity=".75">골목 끝 파란 문</text>
    </Sheet>
    {/* 메모 */}
    <Sheet x={58} y={226} w={104} h={96} r={-10} round={2} fill="#ffe17a">
      <text x="13" y="34" fontSize="13.5" fontWeight="700" fill="#4b3f12">로고는</text>
      <text x="13" y="53" fontSize="13.5" fontWeight="700" fill="#4b3f12">조금만 더</text>
      <text x="13" y="72" fontSize="13.5" fontWeight="700" fill="#4b3f12">따뜻하게!</text>
      <path d="M13 79q14 5 30 1t30 0" fill="none" stroke="#ff582e" strokeWidth="2.5" strokeLinecap="round" />
    </Sheet>
  </svg>
}
