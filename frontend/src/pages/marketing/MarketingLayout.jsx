import { useEffect, useRef, useState } from 'react'
import { Link, NavLink, useLocation } from 'react-router-dom'
import DesktopDownloads from '../../components/DesktopDownloads.jsx'
import Icon from '../../components/Icon.jsx'
import OrbitAppAsk, { launchOrbitApp } from '../../components/OpenOrbitApp.jsx'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import { USE_CASES } from './content.js'
import './marketing.css'
import { APP_HOME } from '../../paths.js'
import { blocksOrbit } from '../../lib/webGate.js'
import { getLoginUser, useLoginUser } from '../../auth.js'

/** "Orbit 열기" 의 onClick. 윈도우 브라우저에서는 새 창 대신 앱을 열어요 (저장 못 한 글이 있으면 링크 그대로 /app) */
export function openFromSite(e) {
  if (!blocksOrbit(getLoginUser()?.id)) return
  e.preventDefault()
  launchOrbitApp()
}

/**
 * 소개·다운로드 같은 공개 페이지(마케팅 페이지)의 공통 틀: 상단 메뉴 + 본문 + 푸터.
 * 로그인 여부와 상관없이 같은 모양으로 보여요 (App.jsx 에서 사이드바 없는 단독 화면으로 열어요).
 */
// 위 메뉴는 디스코드처럼 꼭 필요한 것만 (나머지 페이지는 맨 아래 푸터에 다 있어요)
const NAV = [
  { label: '다운로드', to: '/download' },
  { label: '외주 마켓', to: '/marketplace' },
  { label: '커뮤니티', to: '/launchpad' },
  { label: '도움말', to: '/help' },
]

const FOOTER = [
  {
    title: '제품',
    links: [
      ['/about', 'Orbit 소개'],
      ['/features', '기능'],
      ['/ai', 'Orbit AI'],
      ['/whats-new', '새로운 소식'],
      ['/download', '다운로드'],
    ],
  },
  { title: '용도별', links: USE_CASES.map((u) => [`/use-cases#${u.key}`, u.name]) },
  {
    title: '리소스',
    links: [
      ['/marketplace', '외주 마켓'],
      ['/launchpad', '커뮤니티'],
      ['/help', '도움말 센터'],
      ['/status', '서비스 상태'],
      ['/security', '보안·개인정보'],
    ],
  },
  {
    title: '회사',
    links: [
      ['/about', 'Orbit 소개'],
      ['/whats-new', '새로운 소식'],
      ['/security', '보안·개인정보'],
      ['/status', '서비스 상태'],
    ],
  },
  {
    title: '시작하기',
    links: [
      ['/signup', '무료로 시작하기'],
      ['/login', '로그인'],
      ['/teams', '팀 주소로 참여하기'],
    ],
  },
]

export default function MarketingLayout({ children }) {
  const user = useLoginUser()
  const { pathname, hash } = useLocation()
  const [open, setOpen] = useState(null) // 펼친 드롭다운 이름
  const [mobile, setMobile] = useState(false)
  const navRef = useRef(null)

  // 다른 페이지로 가면 메뉴를 닫고 맨 위(또는 #구역)로
  useEffect(() => {
    setOpen(null)
    setMobile(false)
    if (hash) {
      const el = document.getElementById(decodeURIComponent(hash.slice(1)))
      if (el) {
        el.scrollIntoView({ block: 'start' })
        return
      }
    }
    window.scrollTo(0, 0)
  }, [pathname, hash])

  // 바깥을 누르거나 Esc 를 누르면 드롭다운을 닫아요
  useEffect(() => {
    if (!open) return
    const onDown = (e) => {
      if (navRef.current && !navRef.current.contains(e.target)) setOpen(null)
    }
    const onKey = (e) => {
      if (e.key === 'Escape') setOpen(null)
    }
    document.addEventListener('pointerdown', onDown)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('pointerdown', onDown)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  return (
    <div className="om">
      <header className="om-top">
        <div className="om-top-in" ref={navRef}>
          <Link to="/" className="om-brand" aria-label="Orbit 홈">
            <OrbitLogo variant="lockup" height={24} />
          </Link>

          <nav className={`om-nav${mobile ? ' is-open' : ''}`} aria-label="주요 메뉴">
            {NAV.map((item) =>
              item.to ? (
                <NavLink key={item.label} to={item.to} className="om-nav-btn">
                  {item.label}
                </NavLink>
              ) : (
                <div
                  key={item.label}
                  className={`om-nav-group${open === item.label ? ' is-open' : ''}`}
                  onMouseEnter={() => window.matchMedia('(hover: hover)').matches && setOpen(item.label)}
                  onMouseLeave={() => window.matchMedia('(hover: hover)').matches && setOpen(null)}
                >
                  <button
                    type="button"
                    className="om-nav-btn"
                    aria-expanded={open === item.label}
                    // 마우스가 있는 기기는 올리면 이미 열려 있어서, 클릭으로 닫지 않고 열린 채로 둬요
                    onClick={() => setOpen((o) => (o === item.label && !window.matchMedia('(hover: hover)').matches ? null : item.label))}
                  >
                    {item.label}
                    <Icon name="chevron" size={14} className="om-nav-caret" />
                  </button>
                  <div className="om-drop" role="menu">
                    {item.groups.map((g) => (
                      <div key={g.title} className="om-drop-col">
                        <span className="om-drop-title">{g.title}</span>
                        {g.items.map((it) => (
                          <Link key={it.to + it.label} to={it.to} className="om-drop-item" role="menuitem">
                            <span className="om-drop-ic"><Icon name={it.icon} size={16} /></span>
                            <span>
                              <strong>{it.label}</strong>
                              <small>{it.desc}</small>
                            </span>
                          </Link>
                        ))}
                      </div>
                    ))}
                  </div>
                </div>
              ),
            )}
          </nav>

          <div className="om-top-actions">
            {/* 디스코드처럼 버튼 하나: 로그인했으면 Orbit 열기, 아니면 로그인 */}
            {user ? (
              <a className="btn btn-primary btn-sm om-top-cta" href={APP_HOME} target="_blank" rel="noopener" onClick={openFromSite}>Orbit 열기</a>
            ) : (
              <Link className="btn btn-primary btn-sm om-top-cta" to="/login">로그인</Link>
            )}
            <button
              type="button"
              className="btn btn-ghost btn-sm om-burger"
              aria-label={mobile ? '메뉴 닫기' : '메뉴 열기'}
              aria-expanded={mobile}
              onClick={() => setMobile((m) => !m)}
            >
              <Icon name={mobile ? 'close' : 'menu'} size={18} />
            </button>
          </div>
        </div>
      </header>

      <main className="om-main">{children}</main>

      <footer className="om-foot">
        <div className="om-foot-in">
          <div className="om-foot-brand">
            <OrbitLogo variant="lockup" height={22} />
            <p className="muted small">대학·부트캠프 팀 프로젝트를 위한 통합 워크스페이스</p>
            <Link className="btn btn-surface btn-sm" to="/download">
              <Icon name="download" size={14} /> 데스크톱 앱 받기
            </Link>
          </div>
          {FOOTER.map((col) => (
            <div key={col.title} className="om-foot-col">
              <h3>{col.title}</h3>
              <ul>
                {col.links.map(([to, label]) => (
                  <li key={to + label}><Link to={to}>{label}</Link></li>
                ))}
              </ul>
            </div>
          ))}
        </div>
        <div className="om-foot-bottom">
          <span>© 2026 Orbit 팀</span>
          <span className="om-foot-links">
            <Link to="/">Orbit 홈</Link>
            <Link to="/security">보안·개인정보</Link>
            <Link to="/status">서비스 상태</Link>
            <Link to="/help">도움말</Link>
          </span>
        </div>
      </footer>
      {/* 데스크톱 앱에서 설치 파일 등을 받을 때 진행 상황 (브라우저에서는 그리지 않아요) */}
      <DesktopDownloads />
      <OrbitAppAsk />
    </div>
  )
}

/** 페이지 첫머리 (작은 영문 머리표 + 제목 + 설명) */
export function PageHead({ eyebrow, title, children, center = true }) {
  return (
    <section className={`om-head${center ? ' is-center' : ''}`}>
      {eyebrow && <span className="om-eyebrow">{eyebrow}</span>}
      <h1>{title}</h1>
      {children && <p className="om-lead">{children}</p>}
    </section>
  )
}

/** 페이지 아래 공통 행동 유도 띠 */
export function CtaBand({ title = '오늘 팀 공간을 만들어 보세요', text = '팀을 만들고 팀 주소를 공유하면 바로 함께 쓸 수 있어요.' }) {
  const user = useLoginUser()
  return (
    <section className="om-cta">
      <h2>{title}</h2>
      <p>{text}</p>
      <div className="om-cta-actions">
        {user ? (
          <a className="btn btn-primary om-btn-lg" href="/teams/new" target="_blank" rel="noopener">새 팀 만들기</a>
        ) : (
          <Link className="btn btn-primary om-btn-lg" to="/signup">무료로 시작하기</Link>
        )}
        <Link className="btn btn-surface om-btn-lg" to="/download">
          <Icon name="download" size={16} /> 데스크톱 앱 받기
        </Link>
      </div>
    </section>
  )
}
