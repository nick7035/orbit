import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api } from '../../api.js'
import { useLoginUser } from '../../auth.js'
import OrbitLogo from '../../components/OrbitLogo.jsx'
import TeamAvatar from '../../components/TeamAvatar.jsx'
import ThemeToggle from '../../components/ThemeToggle.jsx'
import { APP_HOME } from '../../paths.js'
import { teamHome } from './teamHome.js'

/**
 * 팀 가입 주소로 들어온 화면 (/join/:slug)
 */
export default function JoinPage() {
  const { slug } = useParams()
  const userId = useLoginUser()?.id
  // 주소(slug)나 계정이 바뀌면 '보냄'·오류 상태가 남지 않게, 늦게 온 앞 답도 섞이지 않게 새로 만들어요
  return <Join key={`${userId}:${slug}`} slug={slug} />
}

function Join({ slug }) {
  const navigate = useNavigate()
  const user = useLoginUser()

  const [team, setTeam] = useState(null)
  const [loadError, setLoadError] = useState(null)
  const [sending, setSending] = useState(false)
  const [sent, setSent] = useState(false)
  const [sendError, setSendError] = useState('')

  const load = useCallback(() => {
    setLoadError(null)
    api(`/api/join/${encodeURIComponent(slug)}`)
      .then(setTeam)
      .catch((e) => setLoadError(e))
  }, [slug])

  useEffect(load, [load])

  const accept = async () => {
    if (!user) {
      navigate(`/login?redirect=${encodeURIComponent(`/join/${slug}`)}`)
      return
    }
    setSending(true)
    setSendError('')
    try {
      await api(`/api/join/${encodeURIComponent(slug)}/requests`, { method: 'POST' })
      setSent(true)
    } catch (e) {
      setSendError(e.message)
      if (['ALREADY_TEAM_MEMBER', 'JOIN_REQUEST_ALREADY_PENDING', 'TEAM_ARCHIVED_NO_JOIN'].includes(e.code)) load()
    } finally {
      setSending(false)
    }
  }

  const decline = () => navigate(user ? APP_HOME : '/', { replace: true })

  const goTeam = async () => navigate(await teamHome(team.teamId))

  return (
    <div className="auth-shell">
      <header className="auth-top">
        <Link to="/" className="ws-brand-link" aria-label="Orbit 홈">
          <OrbitLogo variant="lockup" height={24} />
        </Link>
        <ThemeToggle />
      </header>

      <main className="auth-main">
        {loadError ? (
          <JoinError error={loadError} />
        ) : !team ? (
          <section className="invite-card">
            <p className="muted">팀 정보를 불러오는 중…</p>
          </section>
        ) : (
          <section className="invite-card" aria-live="polite">
            <TeamAvatar name={team.teamName} imageUrl={team.teamImageUrl} size={76} />
            <h1 className="invite-team">{team.teamName}</h1>
            {team.teamIntro && <p className="muted join-intro">{team.teamIntro}</p>}
            <p className="muted small">팀원 {team.memberCount}명</p>

            {sent ? (
              <>
                <p className="ok-banner">가입 신청을 보냈어요</p>
                <p className="muted small">팀장이나 관리자가 수락하면 팀 공간에 바로 참여돼요.</p>
                <Link className="btn btn-primary" to={APP_HOME} style={{ marginTop: 8 }}>홈으로</Link>
              </>
            ) : team.membership === 'MEMBER' ? (
              <>
                <p className="muted">이미 참여 중인 팀이에요.</p>
                <button type="button" className="btn btn-primary" onClick={goTeam} style={{ marginTop: 8 }}>
                  팀으로 이동
                </button>
              </>
            ) : team.archived ? (
              <>
                <p className="muted">보관한 팀이라 새 팀원을 받지 않아요.</p>
                <p className="muted small">같이 하려면 팀장에게 보관을 풀어 달라고 해 주세요.</p>
                <Link className="btn btn-secondary" to={user ? APP_HOME : '/'} style={{ marginTop: 8 }}>홈으로</Link>
              </>
            ) : team.membership === 'PENDING' ? (
              <>
                <p className="muted">이미 가입 신청을 보냈어요.</p>
                <p className="muted small">팀장이나 관리자가 수락하면 알림으로 알려드릴게요.</p>
                <Link className="btn btn-secondary" to={APP_HOME} style={{ marginTop: 8 }}>홈으로</Link>
              </>
            ) : (
              <>
                <p className="muted">이 팀에 가입 신청을 보낼까요?</p>
                {!user && (
                  <p className="muted small">가입 신청을 하려면 로그인이 필요해요. 로그인 후 이 화면으로 돌아와요.</p>
                )}
                {sendError && <p className="error-banner">{sendError}</p>}
                <div className="row center">
                  <button type="button" className="btn btn-secondary" onClick={decline} disabled={sending}>
                    취소
                  </button>
                  <button type="button" className="btn btn-primary" onClick={accept} disabled={sending}>
                    {sending ? '보내는 중…' : '가입 신청'}
                  </button>
                </div>
              </>
            )}
          </section>
        )}
      </main>
    </div>
  )
}

function JoinError({ error }) {
  const notFound = error.code === 'TEAM_NOT_FOUND'
  return (
    <section className="invite-card">
      <h1 className="invite-team">{notFound ? '없는 팀 주소예요' : '팀 정보를 불러오지 못했어요'}</h1>
      <p className="muted">
        {notFound ? '주소가 바뀌었거나 잘못됐어요. 팀원에게 새 주소를 확인해 주세요.' : error.message}
      </p>
      <Link className="btn btn-secondary" to={APP_HOME} style={{ marginTop: 8 }}>홈으로</Link>
    </section>
  )
}
