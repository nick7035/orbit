/**
 * 소개 사이트를 빌드할 때 미리 HTML 로 그려 두는 입구 (npm run build 의 두 번째 단계).
 * 브라우저에서는 쓰지 않아요. 앱(App.jsx)이 소개 주소에서 그리는 것과 똑같은 모양으로 그려야
 * 화면이 뜬 뒤 React 가 그 HTML 을 그대로 이어받아요 (main.jsx 의 hydrateRoot).
 */
import { StrictMode } from 'react'
import { prerenderToNodeStream } from 'react-dom/static'
import { StaticRouter } from 'react-router'
import { MARKETING_ROUTES, MarketingRoute } from '../pages/marketing/routes.jsx'

export const PATHS = MARKETING_ROUTES.map(([p]) => p)

/** 검색 결과·링크 미리보기에 나오는 제목과 한 줄 설명 */
export const META = {
  '/': ['Orbit — 팀 프로젝트 통합 워크스페이스', '대화·할 일·파일·회의를 한 팀 공간에서. 팀 프로젝트를 한곳에서 관리해요.'],
  '/about': ['Orbit 소개', '대화·할 일·파일·회의를 한 팀 공간에서. 팀 프로젝트를 한곳에서 관리해요.'],
  '/features': ['기능 — Orbit', '할 일 보드, 팀 대화, 클라우드, 회의실까지 Orbit 의 기능을 한눈에.'],
  '/ai': ['Orbit AI', '대화 요약, 할 일 제안, AI 비서, 회의록까지 팀 일을 덜어 주는 AI.'],
  '/use-cases': ['이런 팀에게 — Orbit', '조별 과제, 개발 프로젝트, 여행까지 팀에 맞게 시작하는 템플릿.'],
  '/marketplace': ['외주 마켓 — Orbit', '팀·전문가를 찾고, 의뢰를 올리고, 안전결제로 외주를 맡겨요.'],
  '/launchpad': ['커뮤니티 — Orbit', 'AI로 만든 것과 만든 과정을 설계도로 나누고, 마음에 드는 설계도는 내 Orbit 으로 발사해요.'],
  '/download': ['다운로드 — Orbit', 'Windows 데스크톱 앱으로 알림을 놓치지 않고 Orbit 을 써요.'],
  '/whats-new': ['새로운 소식 — Orbit', 'Orbit 에서 최근에 바뀐 것.'],
  '/status': ['서비스 상태 — Orbit', '지금 Orbit 서버가 잘 동작하는지 확인해요.'],
  '/security': ['보안·개인정보 — Orbit', 'Orbit 이 데이터를 어떻게 다루는지 알려 드려요.'],
  '/help': ['도움말 센터 — Orbit', '자주 묻는 질문과 사용 방법.'],
}

/** 주소 하나를 HTML 조각으로. 나눠 불러오는 화면(lazy)까지 다 기다려요 */
export async function render(url) {
  const page = MARKETING_ROUTES.find(([p]) => p === url)?.[1]
  if (!page) throw new Error(`소개 페이지가 아니에요: ${url}`)
  const { prelude } = await prerenderToNodeStream(
    <StrictMode>
      <StaticRouter location={url}>
        <MarketingRoute page={page} />
      </StaticRouter>
    </StrictMode>,
  )
  let html = ''
  for await (const chunk of prelude) html += chunk
  return html
}
