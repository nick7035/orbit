import './skeleton.css'

/**
 * 불러오는 동안 보여 주는 뼈대 화면. 실제 화면과 같은 자리 · 크기의 회색 칸이에요.
 * 응답이 빨리 오면 깜빡이지 않게 잠깐(0.15초) 있다가 나타나요 (skeleton.css).
 * 화면 읽기 프로그램에는 "불러오는 중" 한 번만 읽혀요.
 */

const Bar = ({ w, h, className = '' }) => (
  <span className={`cm-skel ${className}`} style={{ width: w, height: h }} />
)

function Busy({ className, children }) {
  return (
    <div className={`cm-skel-wrap ${className}`} role="status" aria-busy="true">
      <span className="sr-only">불러오는 중</span>
      <div aria-hidden="true">{children}</div>
    </div>
  )
}

/** 설계도 카드 목록 (첫 화면 · 저장한 설계도) */
export function CardsSkeleton({ count = 6 }) {
  return (
    <Busy>
      <ul className="cm-cards">
        {Array.from({ length: count }, (_, i) => (
          <li key={i}>
            <div className="cm-card">
              <Bar className="cm-card-cover" />
              <div className="cm-skel-lines">
                <Bar w="85%" h={18} />
                <Bar w="45%" h={13} />
              </div>
              <div className="cm-skel-row">
                <Bar w={64} h={22} />
                <Bar w={72} h={22} />
                <Bar w={52} h={22} />
              </div>
              <div className="cm-card-foot">
                <Bar w={40} h={14} />
                <Bar w={40} h={14} />
              </div>
            </div>
          </li>
        ))}
      </ul>
    </Busy>
  )
}

/** 설계도 상세: 제목 판 + 왼쪽 본문 · 오른쪽 요약 */
export function DetailSkeleton() {
  return (
    <Busy className="cm-skel-detail">
      <div className="cm-detail-hero">
        <Bar w={120} h={13} />
        <Bar w="60%" h={36} />
        <div className="cm-skel-row cm-skel-author">
          <Bar w={36} h={36} className="cm-skel-round" />
          <div className="cm-skel-lines">
            <Bar w={90} h={14} />
            <Bar w={130} h={12} />
          </div>
        </div>
      </div>
      <div className="cm-detail-body has-result">
        <div className="cm-skel-panel cm-result-panel">
          <Bar className="cm-skel-cover" />
        </div>
        <div className="cm-detail-main">
          <div className="cm-skel-panel">
            <Bar w="30%" h={20} />
            <Bar w="95%" h={14} />
            <Bar w="88%" h={14} />
            <Bar w="70%" h={14} />
          </div>
        </div>
        <div className="cm-skel-panel cm-detail-side">
          <div className="cm-skel-lines">
            <Bar w="100%" h={44} />
            <Bar w="60%" h={14} />
            <Bar w="80%" h={14} />
            <Bar w="50%" h={14} />
          </div>
        </div>
      </div>
    </Busy>
  )
}

/** 그 밖의 화면 (콘테스트 · 쓰기 · 고치기): 제목과 글 몇 줄 */
export function PageSkeleton() {
  return (
    <Busy className="cm-skel-page">
      <Bar w="40%" h={30} />
      <Bar w="70%" h={14} />
      <div className="cm-skel-panel">
        <Bar w="95%" h={14} />
        <Bar w="85%" h={14} />
        <Bar w="90%" h={14} />
        <Bar w="60%" h={14} />
      </div>
    </Busy>
  )
}
