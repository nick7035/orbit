import { useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { logout, useLoginUser } from '../../../src/auth.js'
import { mayLogout } from '../../../src/components/askLogout.js'
import Icon from '../../../src/components/Icon.jsx'
import OrbitLogo from '../../../src/components/OrbitLogo.jsx'
import CmIcon from './CmIcon.jsx'
import { getMe } from '../client.js'
import { loginUrl } from '../lib/links.js'
import { toggleTheme, useDark } from '../lib/theme.js'
import { useLoad } from '../lib/useLoad.js'
import { clearDrafts } from '../pages/edit/draft.js'
import { clearKept } from '../lib/kept.js'
import NicknameDialog, { NICKNAME_CHANGED } from './NicknameDialog.jsx'
import ProfileAvatar from './ProfileAvatar.jsx'
import ProfileDialog, { PROFILE_CHANGED } from './ProfileDialog.jsx'
import { profilePath } from '../lib/avatars.js'
import NoticeBell from './NoticeBell.jsx'

/** 위쪽 메뉴. 실명·이메일·사진은 보여 주지 않고 커뮤니티 닉네임만 써요 */
export default function Header() {
  const user = useLoginUser()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const [params] = useSearchParams()
  const q = pathname === '/' ? (params.get('q') ?? '') : ''
  const [text, setText] = useState(q)
  // 뒤로 가기 · 카드의 도구 누르기처럼 주소가 바뀌면 칸도 따라가요
  useEffect(() => setText(q), [q])

  /** 목록에서 찾으면 고른 도구 · 정렬은 그대로 두고 검색어만 바꿔요 */
  const search = (e) => {
    e.preventDefault()
    const word = text.trim()
    if (!word) return // 칸을 비우거나 빈 칸에서 Enter 를 눌러도 보던 화면에 그대로 있어요
    const next = new URLSearchParams(pathname === '/' ? params : undefined)
    next.set('q', word)
    navigate(`/?${next}`)
  }

  return (
    <header className="cm-header">
      <div className="cm-header-inner">
        <Link to="/" className="cm-brand" aria-label="orbit Launchpad 첫 화면">
          <OrbitLogo variant="mark" height={22} />
          <span className="cm-brand-name">orbit</span>
          <span className="cm-brand-sub">Launchpad</span>
        </Link>
        <nav className="cm-nav" aria-label="커뮤니티 메뉴">
          <Link to="/" aria-current={pathname === '/' || pathname.startsWith('/blueprint/') ? 'page' : undefined}>설계도</Link>
          <Link to="/contests" aria-current={pathname.startsWith('/contests') ? 'page' : undefined}>콘테스트</Link>
          {user && <Link className="cm-nav-mine" to="/mine" aria-current={pathname === '/mine' ? 'page' : undefined}>내 설계도</Link>}
          {user && <Link to="/saved" aria-current={pathname === '/saved' ? 'page' : undefined}>저장한 설계도</Link>}
          <Link className={user ? 'cm-nav-help' : undefined} to="/help" aria-current={pathname === '/help' ? 'page' : undefined}>도움말</Link>
        </nav>
        <form className="cm-search" role="search" onSubmit={search}>
          <CmIcon name="search" size={16} />
          <input
            type="search"
            name="q"
            value={text}
            maxLength={100}
            onChange={(e) => setText(e.target.value)}
            placeholder="설계도, 도구, MCP 찾기"
            aria-label="설계도 찾기"
          />
        </form>
        <nav className="cm-services" aria-label="다른 서비스">
          {/* Orbit · 마켓은 따로 만든 화면이라 <Link> 가 아니라 <a> 로 가요 */}
          <a href="/app">Orbit ↗</a>
          <a href="/market">마켓 ↗</a>
        </nav>
        <div className="cm-account">
          <ThemeButton />
          {user ? (
            <>
              <NoticeBell key={user.id} user={user} />
              <UserMenu key={`menu-${user.id}`} userId={user.id} />
            </>
          ) : (
            <a className="cm-login" href={loginUrl()}>
              <OrbitLogo variant="mark" height={15} />
              <span><span className="cm-hide-sm">Orbit 계정으로 </span>로그인</span>
            </a>
          )}
        </div>
      </div>
    </header>
  )
}

/** 어두운 모드 켜고 끄기 (로그인 여부와 관계없이 머리말에 보여요) */
function ThemeButton() {
  const dark = useDark()
  return (
    <button type="button" className="cm-theme-button" aria-pressed={dark} aria-label="어두운 모드" title={dark ? '밝은 모드로' : '어두운 모드로'} onClick={toggleTheme}>
      <Icon name={dark ? 'sun' : 'moon'} size={18} />
    </button>
  )
}

/** 이름표를 누르면 열리는 메뉴. Esc 나 바깥을 누르면 닫혀요 */
function UserMenu({ userId }) {
  const { pathname } = useLocation()
  const [open, setOpen] = useState(false)
  const box = useRef(null)
  const button = useRef(null)
  const { data: me, error, retry } = useLoad(getMe, 'me')
  const [naming, setNaming] = useState(false)
  const [changed, setChanged] = useState(null) // 이 화면에서 새로 정한 닉네임
  const nickname = changed ?? me?.nickname ?? null
  const name = nickname ?? (me ? '닉네임 정하기' : error ? '내 메뉴' : '…')
  const [profile, setProfile] = useState(null)
  const avatar = (profile ? profile.avatar : me?.avatar) ?? null

  // 올리기 · 질문 화면에서 정한 닉네임도 이름표에 바로 보여요
  useEffect(() => {
    const onChanged = (e) => setChanged(e.detail)
    window.addEventListener(NICKNAME_CHANGED, onChanged)
    const onProfile = ({ detail }) => setProfile({ avatar: detail.avatar ?? null })
    window.addEventListener(PROFILE_CHANGED, onProfile)
    return () => {
      window.removeEventListener(NICKNAME_CHANGED, onChanged)
      window.removeEventListener(PROFILE_CHANGED, onProfile)
    }
  }, [])

  const closeNaming = () => {
    setNaming(false)
    button.current.focus()
  }

  useEffect(() => setOpen(false), [pathname])

  useEffect(() => {
    if (!open) return undefined
    const onKey = (e) => {
      if (e.key !== 'Escape') return
      setOpen(false)
      button.current.focus()
    }
    const onOutside = (e) => {
      if (!box.current.contains(e.target)) setOpen(false)
    }
    document.addEventListener('keydown', onKey)
    document.addEventListener('pointerdown', onOutside)
    // 키보드(Tab)로 메뉴를 벗어날 때도 닫아요
    document.addEventListener('focusin', onOutside)
    return () => {
      document.removeEventListener('keydown', onKey)
      document.removeEventListener('pointerdown', onOutside)
      document.removeEventListener('focusin', onOutside)
    }
  }, [open])

  return (
    <div className="cm-menu" ref={box}>
      <button
        ref={button}
        type="button"
        className="cm-avatar-button"
        aria-expanded={open}
        aria-controls="cm-user-menu"
        aria-label={`내 메뉴 (${name})`}
        onClick={() => {
          if (!open && error) retry() // 처음에 못 받았으면 열 때 다시 물어요
          setOpen(!open)
        }}
      >
        {nickname ? <ProfileAvatar nickname={nickname} avatar={avatar} size={40} /> : <CmIcon name="user" size={18} />}
      </button>
      {open && (
        <ul className="cm-menu-list" id="cm-user-menu">
          <li className="cm-menu-name" aria-hidden="true">{nickname ?? name}</li>
          {nickname && <li><Link to={profilePath(nickname)} onClick={() => setOpen(false)}>내 프로필</Link></li>}
          {/* 1100px 이하에서는 상단바에서 내 설계도가 숨겨져서 여기서 보여요 */}
          <li className="cm-menu-mine"><Link to="/mine" onClick={() => setOpen(false)}>내 설계도</Link></li>
          {/* 위쪽 메뉴에 넣으면 좁은 창에서 머리말이 두 줄이 돼서 여기에만 있어요 */}
          <li><Link to="/following" onClick={() => setOpen(false)}>팔로잉</Link></li>
          <li className="cm-menu-help">
            <Link to="/help" aria-current={pathname === '/help' ? 'page' : undefined} onClick={() => setOpen(false)}>도움말</Link>
          </li>
          {me?.admin && <li><Link to="/admin" onClick={() => setOpen(false)}>운영자 화면</Link></li>}
          <li>
            <button
              type="button"
              onClick={() => {
                setOpen(false)
                setNaming(nickname ? { nickname, avatar } : true)
              }}
            >
              {nickname ? '프로필 꾸미기' : '닉네임 정하기'}
            </button>
          </li>
          <li>
            <button
              type="button"
              onClick={async () => {
                if (!(await mayLogout())) return
                clearDrafts(userId)
                clearKept(userId)
                logout()
              }}
            >
              로그아웃
            </button>
          </li>
        </ul>
      )}
      {naming === true && <NicknameDialog onDone={closeNaming} onClose={closeNaming} />}
      {naming && naming !== true && <ProfileDialog current={naming} onClose={closeNaming} />}
    </div>
  )
}
