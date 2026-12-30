/**
 * 분야 그림: 사진이 없는 서비스 표지에 쓰는 선 그림 한 벌.
 * 같은 굵기의 선과 같은 둥글기로 그려서 분야가 달라도 한 시리즈로 보여요.
 * 색은 currentColor 라서 표지(.st-cover)가 분야 색을 정해 줘요.
 */
const S = { fill: 'none', stroke: 'currentColor', strokeWidth: 2, strokeLinecap: 'round', strokeLinejoin: 'round' }
const F = { fill: 'currentColor', stroke: 'none' }

const ART = {
  // 앱: 겹친 휴대폰 두 대, 앞 화면에 목록
  DEV_APP: (
    <>
      <rect x="92" y="14" width="52" height="96" rx="10" {...S} opacity=".45" />
      <rect x="56" y="26" width="52" height="96" rx="10" {...S} />
      <path d="M74 34h16" {...S} />
      <rect x="64" y="46" width="36" height="14" rx="4" {...F} opacity=".22" />
      <path d="M64 70h36M64 80h26M64 90h32M64 100h20" {...S} opacity=".7" />
    </>
  ),
  // 웹사이트: 브라우저 창과 화면 칸
  DEV_WEB: (
    <>
      <rect x="28" y="22" width="120" height="88" rx="8" {...S} />
      <path d="M28 38h120" {...S} />
      <circle cx="38" cy="30" r="2" {...F} /><circle cx="46" cy="30" r="2" {...F} /><circle cx="54" cy="30" r="2" {...F} />
      <rect x="38" y="48" width="58" height="30" rx="4" {...F} opacity=".22" />
      <path d="M104 50h34M104 60h28M104 70h32" {...S} opacity=".7" />
      <rect x="38" y="88" width="30" height="14" rx="3" {...S} opacity=".7" />
      <rect x="74" y="88" width="30" height="14" rx="3" {...S} opacity=".7" />
      <rect x="110" y="88" width="28" height="14" rx="3" {...S} opacity=".7" />
    </>
  ),
  // 디자인: 겹친 동그라미·네모와 베지어 곡선(조절점 둘)
  DESIGN: (
    <>
      <circle cx="78" cy="64" r="34" {...F} opacity=".18" />
      <rect x="84" y="30" width="54" height="54" rx="6" {...S} />
      <path d="M30 112C52 60 98 120 140 92" {...S} />
      <path d="M30 112L44 78M140 92L124 112" {...S} opacity=".5" />
      <rect x="40" y="74" width="8" height="8" rx="1.5" {...F} />
      <rect x="120" y="108" width="8" height="8" rx="1.5" {...F} />
      <circle cx="30" cy="112" r="3.5" {...S} /><circle cx="140" cy="92" r="3.5" {...S} />
    </>
  ),
  // PPT·문서: 겹친 슬라이드와 막대그래프
  DOC: (
    <>
      <rect x="52" y="16" width="96" height="66" rx="6" {...S} opacity=".45" />
      <rect x="34" y="34" width="96" height="66" rx="6" {...S} />
      <path d="M46 48h40" {...S} />
      <rect x="48" y="74" width="10" height="16" rx="2" {...F} opacity=".35" />
      <rect x="64" y="66" width="10" height="24" rx="2" {...F} opacity=".55" />
      <rect x="80" y="58" width="10" height="32" rx="2" {...F} />
      <path d="M100 62h20M100 72h16M100 82h18" {...S} opacity=".7" />
      <path d="M82 100v14M70 114h24" {...S} />
    </>
  ),
  // 영상: 편집 타임라인 (위 화면 + 아래 두 줄 클립)
  VIDEO: (
    <>
      <rect x="40" y="16" width="96" height="58" rx="6" {...S} />
      <path d="M80 34v22l18-11z" {...F} />
      <path d="M24 88h128" {...S} opacity=".45" />
      <rect x="28" y="94" width="40" height="10" rx="3" {...F} opacity=".35" />
      <rect x="72" y="94" width="58" height="10" rx="3" {...F} opacity=".6" />
      <rect x="44" y="108" width="52" height="10" rx="3" {...S} opacity=".7" />
      <path d="M104 82v40" {...S} />
    </>
  ),
  // 마케팅: 오르는 막대와 추세선
  MARKETING: (
    <>
      <path d="M26 112h124" {...S} opacity=".45" />
      <rect x="36" y="84" width="16" height="28" rx="3" {...F} opacity=".25" />
      <rect x="62" y="70" width="16" height="42" rx="3" {...F} opacity=".4" />
      <rect x="88" y="52" width="16" height="60" rx="3" {...F} opacity=".6" />
      <rect x="114" y="30" width="16" height="82" rx="3" {...F} />
      <path d="M34 72L62 56L90 40L130 16" {...S} />
      <path d="M118 16h12v12" {...S} />
    </>
  ),
}

// 분야 없음: 점 격자
const NONE = (
  <g {...F} opacity=".35">
    {Array.from({ length: 30 }, (_, i) => <circle key={i} cx={40 + (i % 6) * 20} cy={24 + Math.floor(i / 6) * 20} r="2.2" />)}
  </g>
)

export default function CatArt({ category, className = 'cat-art' }) {
  return (
    <svg className={className} viewBox="0 0 176 128" aria-hidden="true" focusable="false">
      {ART[category] ?? NONE}
    </svg>
  )
}
