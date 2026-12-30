import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { post } from '../../api.js'
import { getLoginUser, useLoginUser } from '../../auth.js'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import TeamAvatar from '../../components/TeamAvatar.jsx'
import ThemeToggle from '../../components/ThemeToggle.jsx'
import { APP_HOME } from '../../paths.js'
import { teamHome } from './teamHome.js'

const TOKEN_KEY = 'orbit.joinQr'
const HERE = '/join/qr'

/**
 * # 뒤의 토큰을 읽어 둬요. 로그인하러 다녀오면 # 뒤가 사라져서 sessionStorage 에도 남겨요.
 * 주소의 # 는 가입이 끝날 때까지 지우지 않아요 (앱 안 브라우저에서 "다른 브라우저로 열기" 를 눌러도 남게)
 */
function readToken() {
  const hash = window.location.hash.slice(1)
  try {
    if (hash) sessionStorage.setItem(TOKEN_KEY, hash)
    return hash || sessionStorage.getItem(TOKEN_KEY) || ''
  } catch {
    return hash // 저장이 막힌 브라우저는 화면 상태로만 써요
  }
}

/** 다 쓴 토큰을 지워요. 그사이 다른 QR 을 열었으면 새 토큰은 그대로 둬요 */
function forgetToken(used) {
  try {
    if (sessionStorage.getItem(TOKEN_KEY) === used) sessionStorage.removeItem(TOKEN_KEY)
  } catch {
    // 저장이 막힌 브라우저
  }
  window.history.replaceState(window.history.state, '', window.location.pathname)
}

const isPhone = () =>
  window.matchMedia('(max-width: 640px) and (pointer: coarse), (display-mode: standalone) and (pointer: coarse)').matches

/** 휴대폰은 따로 만든 /m 화면이라 문서를 옮겨요 */
function HomeButton() {
  return isPhone()
    ? <a className="btn btn-secondary" href="/m">홈으로</a>
    : <Link className="btn btn-secondary" to={APP_HOME}>홈으로</Link>
}

/** 팀 가입 QR 을 찍고 들어온 화면 (/join/qr#토큰) */
export default function JoinQrPage() {
  const [token, setToken] = useState(readToken)

  useEffect(() => {
    const onHash = () => setToken(readToken())
    window.addEventListener('hashchange', onHash)
    return () => window.removeEventListener('hashchange', onHash)
  }, [])

  const user = useLoginUser()

  return (
    <div className="auth-shell">
      <header className="auth-top">
        <Link to="/" className="ws-brand-link" aria-label="Orbit 홈">
          <OrbitLogo variant="lockup" height={24} />
        </Link>
        <ThemeToggle />
      </header>

      <main className="auth-main">
        {token ? (
          // QR 이나 사람이 바뀌면 앞의 결과가 남지 않게 새로 만들어요
          <JoinQr key={`${token}:${user?.id ?? ''}`} token={token} user={user} />
        ) : (
          <Notice title="QR 을 다시 찍어 주세요" text="휴대폰 카메라로 팀 가입 QR 을 다시 찍으면 이어서 할 수 있어요." />
        )}
      </main>
    </div>
  )
}

function JoinQr({ token, user }) {
  const navigate = useNavigate()
  const [team, setTeam] = useState(null)
  const [loadError, setLoadError] = useState(null)
  const [joining, setJoining] = useState(false)
  const [joinError, setJoinError] = useState('')

  const load = useCallback(() => {
    setLoadError(null)
    post('/api/join/qr/preview', { token })
      .then(setTeam)
      .catch((e) => setLoadError(e))
  }, [token])

  useEffect(load, [load])

  // QR 이나 계정이 바뀌면 이 화면은 새로 만들어져요. 늦게 온 답은 옛 화면의 것이라 아무것도 하지 않아요
  const alive = useRef(true)
  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
    }
  }, [])
  const stale = () => !alive.current || getLoginUser()?.id !== user?.id

  const goTeam = async (teamId, joined = false) => {
    if (isPhone()) {
      if (stale()) return
      forgetToken(token)
      try { localStorage.setItem('orbit.homeDashboardTeam', String(teamId)) } catch { /* 저장이 막힌 경우 */ }
      window.location.replace('/m')
      return
    }
    const to = await teamHome(teamId)
    if (stale()) return
    forgetToken(token)
    navigate(to, { state: { joined } }) // 윈도우 웹은 안내 화면에서 "팀에 가입했어요" 를 보여 줘요
  }

  const join = async () => {
    setJoining(true)
    setJoinError('')
    try {
      const result = await post('/api/join/qr', { token })
      if (stale()) return
      await goTeam(result.teamId, true)
    } catch (e) {
      if (stale()) return
      setJoining(false)
      // 그사이 QR 이 끝났으면 다시 불러와서 그에 맞는 화면을 보여 줘요
      if (e.code === 'JOIN_QR_EXPIRED' || e.code === 'JOIN_QR_NOT_FOUND') load()
      else setJoinError(e.message)
    }
  }

  if (loadError) {
    return loadError.code === 'JOIN_QR_NOT_FOUND' ? (
      <Notice title="쓸 수 없는 QR 이에요" text="팀장이나 관리자에게 새 QR 을 받아 주세요." />
    ) : (
      <Notice title="팀 정보를 불러오지 못했어요" text={loadError.message}>
        <button type="button" className="btn btn-primary" onClick={load}>다시 시도</button>
      </Notice>
    )
  }
  if (!team) {
    return (
      <section className="invite-card">
        <p className="muted">팀 정보를 불러오는 중…</p>
      </section>
    )
  }

  const member = team.membership === 'MEMBER'
  const expired = team.state === 'EXPIRED'

  return (
    <section className="invite-card" aria-live="polite">
      <TeamAvatar name={team.teamName} imageUrl={team.teamImageUrl} size={76} />
      <h1 className="invite-team">{team.teamName}</h1>
      {team.teamIntro && <p className="muted join-intro">{team.teamIntro}</p>}
      <p className="muted small">
        팀원 {team.memberCount}명{team.inviterName && ` · ${team.inviterName}님의 QR`}
      </p>

      {member ? (
        <>
          <p className="muted">이미 참여 중인 팀이에요.</p>
          <button type="button" className="btn btn-primary" onClick={() => goTeam(team.teamId)}>팀으로 이동</button>
        </>
      ) : expired ? (
        <>
          <p className="error-banner">바로 가입할 수 없는 QR 이에요</p>
          {team.slug ? (
            <>
              <p className="muted small">가입 신청을 보내면 팀장이나 관리자가 수락한 뒤 참여할 수 있어요.</p>
              <Link className="btn btn-primary" to={`/join/${team.slug}`}>가입 신청 보내기</Link>
            </>
          ) : (
            <HomeButton />
          )}
        </>
      ) : !user ? (
        <>
          <p className="muted small">로그인하거나 회원가입하면 이 화면으로 돌아와요.</p>
          <Link className="btn btn-primary" to={`/login?redirect=${encodeURIComponent(HERE)}`}>로그인하고 가입하기</Link>
        </>
      ) : (
        <>
          <p className="muted">수락을 기다리지 않고 바로 팀원이 돼요.</p>
          {joinError && <p className="error-banner" role="alert">{joinError}</p>}
          <button type="button" className="btn btn-primary" onClick={join} disabled={joining}>
            {joining ? '가입하는 중…' : '바로 가입하기'}
          </button>
        </>
      )}
    </section>
  )
}

function Notice({ title, text, children }) {
  return (
    <section className="invite-card">
      <h1 className="invite-team">{title}</h1>
      <p className="muted">{text}</p>
      {children ?? <HomeButton />}
    </section>
  )
}
