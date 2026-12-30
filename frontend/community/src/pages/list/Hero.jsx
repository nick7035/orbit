import { Link } from 'react-router-dom'
import CmIcon from '../../components/CmIcon.jsx'

/** 첫 화면 맨 위 소개. 설계도가 바로 보이게 제목 · 한 줄 설명 · 올리기 버튼만 짧게 둬요. */
export default function Hero() {
  return (
    <section className="cm-hero" aria-labelledby="cm-hero-title">
      <div className="cm-hero-text">
        {/* 한 줄에 다 안 들어가면 쉼표 뒤에서 줄이 바뀌어요 */}
        <h1 id="cm-hero-title">
          <span>만든 과정을 올리면,</span> <span>누군가 그대로 발사해요</span>
        </h1>
        <p>AI로 만든 것과 만든 과정을 설계도로 나누는 곳이에요.</p>
      </div>
      {/* 로그인 전이면 /new 가 로그인 화면으로 보내고, 로그인 뒤 다시 돌아와요 */}
      <Link to="/new" className="cm-upload">
        <CmIcon name="plus" size={16} />
        설계도 올리기
      </Link>
    </section>
  )
}
