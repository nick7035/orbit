import Icon from '../../components/Icon.jsx'
import MarketingLayout, { CtaBand, openFromSite } from './MarketingLayout.jsx'
import { BoardPreview } from './Previews.jsx'
import { APP_HOME } from '../../paths.js'

/**
 * / · /about — Orbit 소개 (소개 사이트 첫 페이지). 디스코드처럼 짧게:
 * 큰 제목 · Orbit 열기(새 창) · 큰 미리보기 · 세 줄 소개 · 마무리 띠.
 * 기능·AI·용도별 자세한 내용은 /features · /ai · /use-cases 페이지(푸터 링크)에 있어요.
 */
export default function AboutPage() {
  return (
    <MarketingLayout>
      <div className="om-wrap">
        <section className="om-hero om-short-hero">
          <h1 className="om-h1 om-rise">팀 프로젝트의 모든 것을<br />하나의 궤도 위에</h1>
          <p className="om-lead om-rise d1">대화, 자료, 할 일, 회의까지 한 팀 공간에서.</p>
          <div className="om-short-actions om-rise d2">
            {/* 새 창으로 열어서 이 소개 페이지는 그대로 남아요 */}
            <a className="btn btn-primary om-btn-lg" href={APP_HOME} target="_blank" rel="noopener" onClick={openFromSite}>
              Orbit 열기
            </a>
          </div>
          <div className="om-hero-shot om-rise d3">
            <BoardPreview />
          </div>
        </section>

        <section className="om-short-points">
          <div>
            <span className="om-ic"><Icon name="checklist" size={18} /></span>
            <h3>누가 뭘 하는지 보여요</h3>
            <p>할 일 보드에 담당자와 마감이 붙어 있어요.</p>
          </div>
          <div>
            <span className="om-ic"><Icon name="chat" size={18} /></span>
            <h3>대화가 일이 돼요</h3>
            <p>투표로 정하고, 밀린 대화는 AI 가 할 일로 정리해요.</p>
          </div>
          <div>
            <span className="om-ic"><Icon name="history" size={18} /></span>
            <h3>최신 파일이 하나예요</h3>
            <p>팀 클라우드가 버전을 쌓아 두니까 언제든 되돌려요.</p>
          </div>
        </section>
      </div>
      <CtaBand />
    </MarketingLayout>
  )
}
