import { useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { api } from '../../api.js'
import { safeNotice } from '../../format.js'
import { useAsk } from '../../components/AskDialog.jsx'

/**
 * 내 카카오 계정 연결 (내 정보 화면).
 * 연결해 두면 카카오로 로그인해도 지금 계정으로 들어와요.
 */
export default function KakaoConnect() {
  const [params, setParams] = useSearchParams()
  const [status, setStatus] = useState(null)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const dialog = useAsk()
  const card = useRef(null)
  const [cameBack] = useState(() => params.has('kakao')) // 카카오에서 돌아왔으면 이 카드를 보여 줘요

  const [loadFailed, setLoadFailed] = useState(false)
  const load = () => api('/api/auth/oauth/kakao/account')
    .then((s) => { setStatus(s); setLoadFailed(false) })
    .catch((e) => { setLoadFailed(true); setError(e.message) }) // 못 불러와도 "불러오는 중…" 에 멈추지 않게
  useEffect(() => { load() }, [])

  useEffect(() => {
    if (cameBack && status) card.current?.scrollIntoView({ block: 'center' })
  }, [cameBack, status !== null]) // eslint-disable-line react-hooks/exhaustive-deps

  // 카카오에서 돌아왔을 때 (?kakao=connected | cancelled | error&reason=...)
  useEffect(() => {
    const r = params.get('kakao')
    if (!r) return
    if (r === 'connected') setMessage('카카오 계정을 연결했어요. 이제 카카오로 로그인해도 이 계정으로 들어와요.')
    else if (r === 'cancelled') setError('카카오 연결을 취소했어요.')
    else setError(safeNotice(params.get('reason'), '카카오 연결에 실패했어요.'))
    const p = new URLSearchParams(params)
    p.delete('kakao')
    p.delete('reason')
    setParams(p, { replace: true })
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  const connect = async () => {
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const { url } = await api('/api/auth/oauth/kakao/link/start', {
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
      title: '카카오 연결을 끊을까요?',
      description: '카카오로 로그인할 수 없게 돼요.',
      confirmText: '연결 끊기',
      danger: true,
    })
    if (!ok) return
    setBusy(true)
    setError('') // 앞의 오류·안내는 지우고 이번 결과만 보여요
    setMessage('')
    try {
      await api('/api/auth/oauth/kakao/account', { method: 'DELETE' })
      setMessage('카카오 연결을 끊었어요.')
      await load()
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="card" ref={card}>
      <h2>카카오 계정</h2>
      <p className="muted small">연결해 두면 카카오로 로그인해도 이 계정으로 들어와요.</p>
      {message && <p className="good small" role="status">{message}</p>}
      {error && <p className="bad small" role="alert">{error}</p>}
      {!status ? (
        loadFailed ? (
          <button type="button" className="btn btn-ghost" onClick={() => { setError(''); load() }}>새로고침</button>
        ) : <p className="muted">불러오는 중…</p>
      ) : status.connected ? (
        <div className="row wrap" style={{ justifyContent: 'space-between' }}>
          <div className="row">
            {status.avatarUrl && (
              <img src={status.avatarUrl} alt="" width="32" height="32" referrerPolicy="no-referrer"
                style={{ borderRadius: '50%' }} />
            )}
            <div>
              <b>{status.nickname}</b>
              <div className="muted small">연결한 날 {new Date(status.connectedAt).toLocaleDateString('ko-KR')}</div>
            </div>
          </div>
          <button type="button" className="secondary small" onClick={disconnect} disabled={busy}>연결 끊기</button>
        </div>
      ) : !status.configured ? (
        <p className="muted small">
          현재 카카오 연동이 비활성화되어 있어요. 관리자에게 문의해 주세요.
        </p>
      ) : (
        <button type="button" onClick={connect} disabled={busy}>{busy ? '카카오로 이동 중…' : '카카오 계정 연결'}</button>
      )}
      {dialog.node}
    </section>
  )
}
