import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { safeNotice } from '../../format.js'
import { useAsk } from '../../components/AskDialog.jsx'

/**
 * 내 GitHub 계정 연결 (내 정보 화면).
 * 연결하면 실시간 코딩에서 내 이름으로 커밋하고, 팀 저장소에 협업자로 자동 초대돼요.
 */
export default function GitHubConnect() {
  const [params, setParams] = useSearchParams()
  const [status, setStatus] = useState(null)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const dialog = useAsk()

  const [loadFailed, setLoadFailed] = useState(false)
  const load = () => api('/api/github/account')
    .then((s) => { setStatus(s); setLoadFailed(false) })
    .catch((e) => { setLoadFailed(true); setError(e.message) }) // 못 불러와도 "불러오는 중…" 에 멈추지 않게
  useEffect(() => { load() }, [])

  // GitHub 에서 돌아왔을 때 (?github=connected | cancelled | error&reason=...)
  useEffect(() => {
    const r = params.get('github')
    if (!r) return
    if (r === 'connected') setMessage('GitHub 계정을 연결했어요. 팀 저장소에 협업자로 자동 초대하고 있어요.')
    else if (r === 'cancelled') setError('GitHub 연결을 취소했어요.')
    else setError(safeNotice(params.get('reason'), 'GitHub 연결에 실패했어요.'))
    const p = new URLSearchParams(params)
    p.delete('github')
    p.delete('reason')
    setParams(p, { replace: true })
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  // GitHub 화면에서 뒤로 가기로 돌아오면(저장돼 있던 화면) 버튼이 "이동 중…" 에 멈춰 있어서 풀어요
  useEffect(() => {
    const onShow = (e) => { if (e.persisted) setBusy(false) }
    window.addEventListener('pageshow', onShow)
    return () => window.removeEventListener('pageshow', onShow)
  }, [])

  const connect = async () => {
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const { url } = await api('/api/github/oauth/start', {
        method: 'POST',
        body: JSON.stringify({ origin: window.location.origin, returnTo: '/me' }),
      })
      window.location.assign(url)
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  const disconnect = async () => {
    const ok = await dialog.confirm({
      title: 'GitHub 연결을 끊을까요?',
      description: '실시간 코딩에서 불러오기·커밋을 할 수 없게 돼요.',
      confirmText: '연결 끊기',
      danger: true,
    })
    if (!ok) return
    setBusy(true)
    setError('') // 앞의 오류·안내는 지우고 이번 결과만 보여요
    setMessage('')
    try {
      await api('/api/github/account', { method: 'DELETE' })
      setMessage('GitHub 연결을 끊었어요.')
      await load()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card">
      <h2>GitHub 계정</h2>
      <p className="muted small">연결하면 실시간 코딩에서 내 GitHub 이름으로 커밋하고, 팀 저장소에 협업자로 자동 초대돼요.</p>
      {message && <p className="good small" role="status">{message}</p>}
      {error && <p className="bad small" role="alert">{error}</p>}
      {!status ? (
        loadFailed ? (
          <button type="button" className="btn btn-ghost" onClick={() => { setError(''); load() }}>새로고침</button>
        ) : <p className="muted">불러오는 중…</p>
      ) : status.connected ? (
        <div className="row wrap" style={{ justifyContent: 'space-between' }}>
          <div className="row">
            {status.avatarUrl && <img src={status.avatarUrl} alt="" width="32" height="32" style={{ borderRadius: '50%' }} />}
            <div>
              <b>@{status.login}</b>
              <div className="muted small">연결한 날 {new Date(status.connectedAt).toLocaleDateString('ko-KR')}</div>
            </div>
          </div>
          <button type="button" className="secondary small" onClick={disconnect} disabled={busy}>연결 끊기</button>
        </div>
      ) : !status.configured ? (
        <p className="muted small">
          현재 GitHub 연동이 비활성화되어 있어요. 관리자에게 문의해 주세요.
        </p>
      ) : (
        <button type="button" onClick={connect} disabled={busy}>{busy ? 'GitHub 으로 이동 중…' : 'GitHub 계정 연결'}</button>
      )}
      {dialog.node}
    </section>
  )
}
