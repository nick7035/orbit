import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { get, post } from '../../api.js'
import { getSavedEmail, logout, setSavedEmail } from '../../auth.js'
import Modal from '../../components/Modal.jsx'
import { openMarket } from '../../paths.js'
import './leave-account.css'

/** 탈퇴 사유. 서버의 AccountLeaveDtos.Reason 과 같은 값이에요 */
const REASONS = [
  ['RARELY_USED', '자주 쓰지 않아요'],
  ['HARD_TO_USE', '쓰기 어렵거나 불편해요'],
  ['MISSING_FEATURE', '필요한 기능이 없어요'],
  ['ERRORS', '오류가 자주 생겨요'],
  ['OTHER_SERVICE', '다른 서비스를 쓰기로 했어요'],
  ['PRIVACY', '개인정보가 걱정돼요'],
  ['REJOIN', '다른 계정으로 다시 가입하려고요'],
  ['OTHER', '기타 (직접 입력)'],
]

const KINDS = {
  PAYMENT_WAITING: { label: '입금 대기', action: '외주 확인하기' },
  CONTRACT_LIVE: { label: '진행 중인 외주', action: '외주 확인하기' },
  EARNINGS: { label: '수익금', action: '수익 관리 열기' },
  TEAM_LEADER: { label: '팀장', action: '팀 설정 열기' },
}

const CONFIRM = '탈퇴합니다'

/** 내 정보 맨 아래: 회원 탈퇴 */
export default function LeaveAccountCard({ email }) {
  const [open, setOpen] = useState(false)
  return (
    <section className="card">
      <h2>회원 탈퇴</h2>
      <div className="row wrap between">
        <p className="muted small leave-lead">탈퇴하면 계정과 개인 정보가 바로 지워지고 되돌릴 수 없어요.</p>
        <button type="button" className="danger small" onClick={() => setOpen(true)}>회원 탈퇴</button>
      </div>
      {open && <LeaveDialog email={email} onClose={() => setOpen(false)} />}
    </section>
  )
}

function LeaveDialog({ email, onClose }) {
  const [check, setCheck] = useState(null)
  const [error, setError] = useState('')
  const [checking, setChecking] = useState(true)
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    setChecking(true)
    setError('')
    try {
      setCheck(await get('/api/users/me/leave'))
    } catch (e) {
      setError(e.message)
    } finally {
      setChecking(false)
    }
  }, [])

  useEffect(() => {
    load()
  }, [load])

  // 막는 것이 수익금뿐이면 여기서 전액 출금해요 (최소 출금액보다 적어도 돼요)
  const withdrawAll = async () => {
    setBusy(true)
    setError('')
    try {
      setCheck(await post('/api/users/me/leave/withdraw'))
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  const close = () => !busy && onClose()

  if (!check) {
    return (
      <Modal title="회원 탈퇴" onClose={close}>
        {error ? <p className="bad small" role="alert">{error}</p> : <p className="muted">확인하는 중…</p>}
        {error && (
          <div className="row end">
            <button type="button" className="secondary" onClick={load} disabled={checking}>다시 확인하기</button>
          </div>
        )}
      </Modal>
    )
  }
  return (
    <Modal title="회원 탈퇴" onClose={close}>
      {check.blockers.length > 0
        ? <Blocked blockers={check.blockers} checking={checking} error={error} busy={busy} onWithdraw={withdrawAll} onRetry={load} onClose={close} />
        : <LeaveForm check={check} email={email} busy={busy} setBusy={setBusy} onBlocked={load} onClose={close} />}
    </Modal>
  )
}

/** 먼저 정리할 것이 남아 있을 때 */
function Blocked({ blockers, checking, error, busy, onWithdraw, onRetry, onClose }) {
  const [popupBlocked, setPopupBlocked] = useState(false)
  return (
    <>
      <p><strong>아직 탈퇴할 수 없어요.</strong> 아래를 먼저 정리해 주세요.</p>
      <ul className="leave-blockers">
        {blockers.map((b) => {
          const kind = KINDS[b.kind] ?? { label: '확인 필요', action: '확인하기' }
          return (
            <li key={`${b.kind}:${b.link}`}>
              <div className="grow">
                <span className="leave-kind">{kind.label}</span>
                <p>{b.message}</p>
              </div>
              {b.withdrawAll
                ? <button type="button" className="small" onClick={onWithdraw} disabled={busy}>{busy ? '출금하는 중…' : '전액 출금'}</button>
                : b.kind === 'TEAM_LEADER' ? (
                  <Link className="btn btn-secondary btn-sm" to={b.link} onClick={onClose}>{kind.action}</Link>
                ) : (
                  <button type="button" className="secondary small" onClick={() => setPopupBlocked(!openMarket(b.link))}>
                    {kind.action}
                  </button>
                )}
            </li>
          )
        })}
      </ul>
      {popupBlocked && <p className="bad small" role="alert">브라우저가 새 창을 막았어요. 팝업을 허용한 뒤 다시 눌러 주세요.</p>}
      {error && <p className="bad small" role="alert">{error}</p>}
      <div className="row end">
        <button type="button" className="secondary" onClick={onClose}>닫기</button>
        <button type="button" onClick={onRetry} disabled={checking || busy}>{checking ? '확인하는 중…' : '다시 확인하기'}</button>
      </div>
    </>
  )
}

function LeaveForm({ check, email, busy, setBusy, onBlocked, onClose }) {
  const navigate = useNavigate()
  const [reason, setReason] = useState('')
  const [detail, setDetail] = useState('')
  const [proof, setProof] = useState('') // 비밀번호 또는 확인 문구
  const [error, setError] = useState('')
  const { needsPassword, deletedTeams } = check
  const ready = reason && (reason !== 'OTHER' || detail.trim()) && (needsPassword ? proof : proof.trim() === CONFIRM)

  const submit = async (e) => {
    e.preventDefault()
    if (!ready || busy) return
    setBusy(true)
    setError('')
    try {
      await post('/api/users/me/leave', {
        reason,
        detail: reason === 'OTHER' ? detail.trim() : null,
        deletedTeamIds: check.deletedTeamIds, // 여기서 보여 준 팀만 지우게 해요. 그사이 늘었으면 서버가 멈춰요
        ...(needsPassword ? { password: proof } : { confirm: proof.trim() }),
      })
    } catch (err) {
      setBusy(false)
      if (err.code === 'ACCOUNT_LEAVE_BLOCKED') onBlocked() // 그사이 새로 생긴 이유나 지워질 팀을 다시 보여 줘요
      setError(err.fields?.[0]?.reason || err.message)
      return
    }
    if (getSavedEmail().toLowerCase() === email.toLowerCase()) setSavedEmail(null)
    logout() // 로그인 화면은 로그인한 사람을 되돌려 보내서, 먼저 로그아웃해요
    navigate('/login?left=1', { replace: true })
  }

  return (
    <form onSubmit={submit} noValidate>
      <label className="field">
        <span>탈퇴하는 이유</span>
        <select value={reason} disabled={busy} onChange={(e) => { setReason(e.target.value); setError('') }}>
          <option value="" disabled>이유를 골라 주세요</option>
          {REASONS.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </label>
      {reason === 'OTHER' && (
        <label className="field">
          <span>자세한 이유</span>
          <textarea value={detail} maxLength={500} rows={3} disabled={busy}
            onChange={(e) => { setDetail(e.target.value); setError('') }} placeholder="어떤 점 때문인지 알려 주세요" />
        </label>
      )}

      <ul className="leave-notes">
        <li>이메일·이름·사진·소셜 로그인 연결이 바로 지워지고, 되돌릴 수 없어요.</li>
        <li>팀에 쓴 채팅·파일과 커뮤니티 글은 남고, 이름은 ‘탈퇴한 회원’처럼 익명으로 보여요.</li>
        <li>끝난 외주의 거래·출금 기록은 남아요.</li>
        {deletedTeams.length > 0 && (
          <li className="bad">혼자 쓰던 팀 {deletedTeams.length}개는 할 일·파일까지 모두 지워져요: {deletedTeams.join(', ')}</li>
        )}
      </ul>

      <label className="field">
        <span>{needsPassword ? '비밀번호' : <>확인을 위해 <strong>{CONFIRM}</strong> 를 그대로 입력해 주세요</>}</span>
        <input type={needsPassword ? 'password' : 'text'} autoComplete={needsPassword ? 'current-password' : 'off'}
          maxLength={72} value={proof} disabled={busy}
          onChange={(e) => { setProof(e.target.value); setError('') }} />
      </label>
      {error && <p className="bad small" role="alert">{error}</p>}
      <div className="row end">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>취소</button>
        <button type="submit" className="danger-solid" disabled={!ready || busy}>{busy ? '탈퇴하는 중…' : '탈퇴하기'}</button>
      </div>
    </form>
  )
}
