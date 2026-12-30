import { Sheet } from './MarketArt.jsx'

// 전문가 찾기 · 일거리 찾기 머리의 그림. 첫 화면 그림(WorkDesk)과 같은 종이·색을 써요. 이름과 금액은 지어낸 예시예요.
const INK = '#1c1b19'
const SUB = '#5b5953'
const RED = '#ff582e'
const NAVY = '#24407a'
const GREEN = '#2f5d50'

const Label = ({ x, y, size, children, fill = INK, bold, ...rest }) => (
  <text x={x} y={y} fontSize={size} fontWeight={bold ? 800 : 500} fill={fill} {...rest}>{children}</text>
)
function Pill({ x, y, w, h = 20, fill = '#efede7', ink = SUB, size = 9.5, children }) {
  return <>
    <rect x={x} y={y} width={w} height={h} rx={h / 2} fill={fill} />
    <text x={x + w / 2} y={y + h / 2 + size * 0.36} fontSize={size} fontWeight="700" textAnchor="middle" fill={ink}>{children}</text>
  </>
}
const Heart = ({ x, y, size, fill }) => (
  <path transform={`translate(${x} ${y}) scale(${size})`} fill={fill} d="M0 8C-12 0-10-9-5-9-2-9 0-6 0-5 0-6 2-9 5-9 10-9 12 0 0 8z" />
)

const HAIR = {
  bob: (c) => <path d="M-21 8C-25-26-12-31 0-31S25-26 21 8L15 9C17-8 12-14 4-16-4-10-12-10-15-7L-15 9z" fill={c} />,
  short: (c) => <path d="M-17-6C-20-27-8-31 2-30 15-30 20-20 17-5 14-13 9-17 2-16-6-15-13-15-17-6z" fill={c} />,
  bun: (c) => <><circle cy="-32" r="8" fill={c} /><path d="M-17-4C-20-24-10-28 0-28S20-24 17-4C13-14 8-18 0-18S-13-14-17-4z" fill={c} /></>,
  cap: (c) => <><path d="M-17-10C-17-25-9-29 0-29S17-25 17-10z" fill={c} /><rect x="-19" y="-12" width="30" height="5" rx="2.5" fill={c} /></>,
}
/** 동그라미 안의 사람. name 은 오려 내기 이름이라 한 화면에서 겹치면 안 돼요 */
function Face({ name, x, y, r, bg, skin, hair, color, cloth }) {
  return <g transform={`translate(${x} ${y}) scale(${r / 40})`}>
    <clipPath id={`mk-face-${name}`}><circle r="40" /></clipPath>
    <circle r="40" fill={bg} />
    <g clipPath={`url(#mk-face-${name})`}>
      <path d="M-32 46C-32 24-18 19 0 19S32 24 32 46z" fill={cloth} />
      <rect x="-6" y="8" width="12" height="16" rx="6" fill={skin} />
      <ellipse cy="-4" rx="16" ry="18" fill={skin} />
      {HAIR[hair](color)}
      <circle cx="-6" cy="-2" r="1.8" fill={INK} /><circle cx="6" cy="-2" r="1.8" fill={INK} />
      <path d="M-5 5q5 5 10 0" fill="none" stroke={INK} strokeWidth="1.8" strokeLinecap="round" />
    </g>
  </g>
}

/** 전문가 찾기: 프로필 카드 둘레에 작업 모음 · 팀 · 끝낸 작업 · 후기 */
export function ExpertDesk() {
  return <svg className="mk-art" viewBox="0 0 600 330" aria-hidden="true" fontFamily="inherit">
    <Sheet x={128} y={118} w={196} h={150} r={-8} round={10} fill={NAVY}>
      <Label x={18} y={34} size={15} bold fill="#fff6e4">작업 모음</Label>
      <rect x="18" y="48" width="74" height="82" rx="6" fill="#ffd166" />
      <circle cx="55" cy="82" r="18" fill={RED} />
      <path d="M18 124V108q18-16 37 0t37-6v28H24a6 6 0 0 1-6-6z" fill={GREEN} />
      <rect x="102" y="48" width="76" height="37" rx="6" fill="#ffd2c2" />
      <path d="M112 74l16-14 12 9 24-14" fill="none" stroke="#b83b18" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" />
      <rect x="102" y="93" width="76" height="37" rx="6" fill="#fff6e4" />
      {[14, 22, 30].map((h, i) => <rect key={h} x={116 + i * 17} y={123 - h} width="10" height={h} rx="2" fill={i === 2 ? RED : '#e0b9a8'} />)}
    </Sheet>
    <Sheet x={484} y={120} w={200} h={156} r={7} round={12} fill="#e3f3e9">
      <Face name="a" x={68} y={48} r={21} bg="#ffd166" skin="#f3c9a5" hair="short" color="#4d2d1a" cloth={GREEN} />
      <circle cx="100" cy="48" r="23.5" fill="#e3f3e9" />
      <Face name="b" x={100} y={48} r={21} bg="#ffc3ad" skin="#e9b48c" hair="bun" color={INK} cloth={NAVY} />
      <circle cx="132" cy="48" r="23.5" fill="#e3f3e9" />
      <Face name="c" x={132} y={48} r={21} bg="#c9ddff" skin="#f6d3b4" hair="cap" color="#7a4a2b" cloth={RED} />
      <Label x={46} y={96} size={17} bold fill="#17402f">새벽공방</Label>
      <Label x={46} y={114} size={10.5} fill="#17402f" opacity=".8">셋이서 웹사이트를 만들어요</Label>
      <Pill x={46} y={124} w={38} fill={GREEN} ink="#fff">팀</Pill>
    </Sheet>
    <Sheet x={296} y={168} w={206} h={244} r={-1.5} round={14}>
      <path d="M0 74V14A14 14 0 0 1 14 0h178a14 14 0 0 1 14 14v60z" fill="#dbe7ff" />
      <circle cx="103" cy="74" r="41" fill="#fff" />
      <Face name="d" x={103} y={74} r={37} bg="#ffd2c2" skin="#f3c9a5" hair="bob" color="#3b2618" cloth={NAVY} />
      <Heart x={182} y={24} size={1.15} fill={RED} />
      <Label x={103} y={137} size={20} bold textAnchor="middle">김하늘</Label>
      <Label x={103} y={155} size={11} fill={SUB} textAnchor="middle">따뜻한 로고를 그려요</Label>
      <Pill x={41} y={166} w={56}>디자인</Pill>
      <Pill x={103} y={166} w={62}>브랜드</Pill>
      <Pill x={22} y={200} w={162} h={30} size={11.5} fill={INK} ink="#fff">맡겨 보기</Pill>
    </Sheet>
    <Sheet x={468} y={254} w={168} h={82} r={-5} round={4} fill="#ffe17a">
      {[0, 1, 2, 3, 4].map((i) => <path key={i} transform={`translate(${22 + i * 17} 24) scale(.7)`} fill={RED} d="M0-10 2.9-3.6 9.8-2.9 4.6 1.8 6.1 8.6 0 5.1-6.1 8.6-4.6 1.8-9.8-2.9-2.9-3.6z" />)}
      <Label x={14} y={50} size={14} bold fill="#4b3f12">말이 잘 통해서</Label>
      <Label x={14} y={68} size={14} bold fill="#4b3f12">편했어요!</Label>
    </Sheet>
    <Sheet x={118} y={254} w={132} h={66} r={6} round={10}>
      <circle cx="30" cy="33" r="15" fill={GREEN} />
      <path d="M23 33l5 5 9-10" fill="none" stroke="#fff" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" />
      <Label x={54} y={30} size={10} fill={SUB}>끝낸 작업</Label>
      <Label x={54} y={49} size={16} bold>24건</Label>
    </Sheet>
  </svg>
}

const TODO = ['메뉴 소개', '찾아오는 길', '단체 주문 받기']
const NEW_JOBS = [['로고', '30만원', '#ffe6dc', RED], ['영상', '50만원', '#dbe7ff', NAVY], ['앱', '200만원', '#e3f3e9', GREEN]]

/** 일거리 찾기: 의뢰서 · 마감 달력 · 새 일거리가 뜬 휴대폰 · 지원 편지 */
export function JobDesk() {
  return <svg className="mk-art" viewBox="0 0 600 330" aria-hidden="true" fontFamily="inherit">
    <Sheet x={150} y={128} w={216} h={178} r={-7}>
      <Label x={20} y={36} size={17} bold>빵집 홈페이지 만들기</Label>
      <Pill x={20} y={48} w={52} fill="#e3f3e9" ink={GREEN}>웹사이트</Pill>
      <Pill x={77} y={48} w={50}>3주</Pill>
      {TODO.map((t, i) => <g key={t} transform={`translate(20 ${86 + i * 22})`}>
        <rect width="14" height="14" rx="4" fill={i < 2 ? RED : '#fff'} stroke={i < 2 ? 'none' : '#d9d6cd'} strokeWidth="1.5" />
        {i < 2 && <path d="M3.5 7l2.7 2.8L10.8 4.6" fill="none" stroke="#fff" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />}
        <Label x={22} y={11.5} size={11.5} fill={SUB}>{t}</Label>
      </g>)}
      <Label x={196} y={162} size={17} bold fill="#b83b18" textAnchor="end">120만원</Label>
    </Sheet>
    <Sheet x={336} y={132} w={140} h={150} r={4}>
      <path d="M0 40V8a8 8 0 0 1 8-8h124a8 8 0 0 1 8 8v32z" fill={RED} />
      <rect x="31" y="-8" width="6" height="17" rx="3" fill={INK} /><rect x="103" y="-8" width="6" height="17" rx="3" fill={INK} />
      <Label x={70} y={26} size={14} bold fill="#fff" textAnchor="middle">마감까지</Label>
      <Label x={70} y={100} size={46} bold textAnchor="middle">D-3</Label>
      <Label x={70} y={128} size={11} fill={SUB} textAnchor="middle">서둘러 지원해요</Label>
    </Sheet>
    <Sheet x={480} y={158} w={126} h={250} r={8} round={22} fill={INK}>
      <rect x="6" y="6" width="114" height="238" rx="17" fill="#fffdf8" />
      <Label x={18} y={38} size={14} bold>새 일거리</Label>
      {NEW_JOBS.map(([name, price, bg, dot], i) => <g key={name} transform={`translate(14 ${52 + i * 46})`}>
        <rect width="98" height="39" rx="9" fill={bg} />
        <circle cx="18" cy="19.5" r="9" fill={dot} />
        <Label x={33} y={17} size={9.5} fill={SUB}>{name}</Label>
        <Label x={33} y={30} size={11} bold>{price}</Label>
      </g>)}
      <Pill x={16} y={200} w={94} h={30} size={11} fill={INK} ink="#fff">지원하기</Pill>
    </Sheet>
    <Sheet x={282} y={258} w={190} h={102} r={-4} round={6} fill="#f7e3c3">
      <path d="M0 6l88 50q7 4 14 0L190 6a6 6 0 0 0-6-6H6a6 6 0 0 0-6 6z" fill="#eccf9f" />
      <path d="M2 4l86 52q7 4 14 0L188 4" fill="none" stroke="#6b3a17" strokeOpacity=".3" strokeWidth="1.5" />
      <circle cx="95" cy="54" r="15" fill={RED} />
      <Heart x={95} y={55} size={0.85} fill="#fff" />
      <Label x={16} y={90} size={12} bold fill="#6b3a17">제가 해 볼게요!</Label>
    </Sheet>
    <Sheet x={82} y={262} w={112} h={84} r={8} round={2} fill="#ffe17a">
      <Label x={13} y={31} size={13.5} bold fill="#4b3f12">이거 딱</Label>
      <Label x={13} y={51} size={13.5} bold fill="#4b3f12">내 일인데?</Label>
      <path d="M13 60q14 5 30 1t30 0" fill="none" stroke={RED} strokeWidth="2.5" strokeLinecap="round" />
    </Sheet>
  </svg>
}
