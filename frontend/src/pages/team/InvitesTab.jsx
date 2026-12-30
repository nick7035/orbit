import { useState } from 'react'
import { api } from '../../api.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import TeamJoinQr from '../../components/TeamJoinQr.jsx'
import useSlugCheck from '../join/useSlugCheck.js'
import TeamAddress from './TeamAddress.jsx'
import './team-pages.css'

/**
 * 초대 탭: 팀 가입 주소 하나
 * - 모두: 주소 보기·복사
 * - 팀장: 주소 바꾸기 (바꾸면 예전 주소는 열리지 않아요)
 * - 팀장·관리자: 팀 가입 QR (보관한 팀 · 외주 작업공간에는 없어요)
 */
export default function InvitesTab({ teamId, slug, isLeader, onChanged, travel = false, canManage, archivedAt, contractId, listed }) {
  // 팀 목록(보관 · 외주 여부)을 받기 전에는 버튼을 보여 주지 않아요
  const qrAllowed = canManage && listed && !archivedAt && !contractId
  return (
    <>
      <section className="card">
        <h2>{travel ? '여행 초대 주소' : '팀 주소'}</h2>
        <p className="muted small">
          {travel
            ? '이 주소로 가입 신청을 받아요. 리더·관리자가 수락하면 함께할 수 있어요.'
            : '이 주소로 가입 신청을 받아요. 팀장·관리자가 수락하면 팀원이 돼요.'}
        </p>
        <TeamAddress slug={slug} />
      </section>
      {qrAllowed && <JoinQrCard teamId={teamId} />}
      {isLeader && <ChangeSlug teamId={teamId} slug={slug} onChanged={onChanged} />}
    </>
  )
}

function JoinQrCard({ teamId }) {
  const [open, setOpen] = useState(false)
  return (
    <section className="card">
      <h2>팀 가입 QR</h2>
      <p className="muted small">10분 동안 이 QR 로 들어온 사람은 수락 없이 바로 팀원이 돼요.</p>
      <button type="button" className="btn btn-primary" onClick={() => setOpen(true)}>QR 띄우기</button>
      {open && <TeamJoinQr teamId={teamId} onClose={() => setOpen(false)} />}
    </section>
  )
}

function ChangeSlug({ teamId, slug, onChanged }) {
  const [value, setValue] = useState('')
  const [saving, setSaving] = useState(false)
  const [saved, setSaved] = useState(false)
  const [error, setError] = useState('')
  const next = value.trim()
  const changed = next !== '' && next !== slug
  const check = useSlugCheck(changed ? next : '')

  const save = async (e) => {
    e.preventDefault()
    setSaving(true)
    setError('')
    try {
      await api(`/api/teams/${teamId}/slug`, { method: 'PATCH', body: JSON.stringify({ slug: next }) })
      setValue('')
      setSaved(true)
      onChanged()
      notifyTeamsChanged()
    } catch (err) {
      setError(err.message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <section className="card">
      <h2>주소 바꾸기</h2>
      <form onSubmit={save}>
        <div className="tp-slug">
          <span>{window.location.origin}/join/</span>
          <input
            value={value}
            onChange={(e) => {
              setValue(e.target.value.toLowerCase())
              setSaved(false)
              setError('')
            }}
            placeholder={slug}
            maxLength={30}
            aria-label="새 팀 주소"
          />
          <button type="submit" className="btn btn-primary" disabled={saving || !changed || check?.available === false}>
            {saving ? '저장 중…' : '저장'}
          </button>
        </div>
        <p className="muted small">영어 소문자·숫자·하이픈 3~30자</p>
        {check && (
          <p className={`small ${check.available ? 'good' : 'bad'}`} aria-live="polite">
            {check.available ? '쓸 수 있는 주소예요' : check.message}
          </p>
        )}
        {changed && <p className="small tp-slug-warn">주소를 바꾸면 예전 주소는 더 이상 열리지 않아요</p>}
        {saved && <p className="small good" role="status">주소를 바꿨어요</p>}
        {error && <p className="bad small" role="alert">{error}</p>}
      </form>
    </section>
  )
}
