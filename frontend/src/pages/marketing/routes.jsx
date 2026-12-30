import { lazy, Suspense } from 'react'

/**
 * 공개 마케팅 페이지 주소. App.jsx 가 이 주소들을 사이드바 없는 단독 화면으로 열어요 (로그인해도 같아요).
 * 처음 들어올 때만 내려받게 나눠 불러요 (팀 화면 번들을 키우지 않게).
 */
const About = lazy(() => import('./AboutPage.jsx'))
const Download = lazy(() => import('./DownloadPage.jsx'))
const Features = lazy(() => import('./ProductPages.jsx').then((m) => ({ default: m.FeaturesPage })))
const Ai = lazy(() => import('./ProductPages.jsx').then((m) => ({ default: m.AiPage })))
const UseCases = lazy(() => import('./ProductPages.jsx').then((m) => ({ default: m.UseCasesPage })))
const Marketplace = lazy(() => import('./ProductPages.jsx').then((m) => ({ default: m.MarketplacePage })))
const Launchpad = lazy(() => import('./LaunchpadPage.jsx'))
const WhatsNew = lazy(() => import('./ResourcePages.jsx').then((m) => ({ default: m.WhatsNewPage })))
const Status = lazy(() => import('./ResourcePages.jsx').then((m) => ({ default: m.StatusPage })))
const Security = lazy(() => import('./ResourcePages.jsx').then((m) => ({ default: m.SecurityPage })))
const Help = lazy(() => import('./ResourcePages.jsx').then((m) => ({ default: m.HelpPage })))

export const MARKETING_ROUTES = [
  ['/', About], // 첫 화면 = 소개 (앱은 /app)
  ['/about', About],
  ['/features', Features],
  ['/ai', Ai],
  ['/use-cases', UseCases],
  ['/marketplace', Marketplace],
  ['/launchpad', Launchpad],
  ['/download', Download],
  ['/whats-new', WhatsNew],
  ['/status', Status],
  ['/security', Security],
  ['/help', Help],
]

const PATHS = new Set(MARKETING_ROUTES.map(([p]) => p))

export function isMarketingPath(pathname) {
  return PATHS.has(pathname.toLowerCase().replace(/\/+$/, '') || '/') // 대소문자는 안 가려요 (React Router 와 같게)
}

export function MarketingRoute({ page: Page }) {
  return (
    <Suspense fallback={<div className="om" style={{ minHeight: '100vh' }} />}>
      <Page />
    </Suspense>
  )
}
