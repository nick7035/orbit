import { useState } from 'react'
import { api } from '../../api.js'
import { notifyTeamsChanged, useWorkspace } from '../../components/AppShell.jsx'
import TravelTeamEdit, { useTripSummary } from '../trip/TravelTeamEdit.jsx'
import './team-pages.css'

/**
 * 팀 설정 → 팀 정보 (팀장만): 팀 이름 · 프로젝트 이름 · 최종 마감일 · 한 줄 소개.
 * 여행 팀은 여행 이름 · 여행지 · 날짜를 고쳐요 (예산·대표 사진은 여행 정보 탭).
 * 예전에는 내 팀 관리 카드의 "정보 수정"에서 했어요.
 */
export default function TeamInfoTab({ teamId }) {
  const { teams, teamsError, reloadTeams } = useWorkspace()
  const team = teams?.find((t) => String(t.id) === String(teamId)) ?? null
  const [result, setResult] = useState(null) // { ok, text }

  if (!team && teamsError) return <LoadFailed message={teamsError} onRetry={reloadTeams} />
  if (!team) return <section className="card"><p className="muted">불러오는 중…</p></section>

  const done = (text) => {
    setResult({ ok: true, text })
    notifyTeamsChanged() // 사이드바·내 팀 관리의 이름도 바로 바뀌어요
  }
  const fail = (err) => setResult({ ok: false, text: err.message })

  return (
    <section className={`card${team.template === 'TRAVEL' ? ' is-travel' : ''}`}>
      <h2>{team.template === 'TRAVEL' ? '여행 정보 수정' : '팀 정보'}</h2>
      {team.template === 'TRAVEL'
        ? <TravelInfo key={team.id} team={team} onSaved={done} onError={fail} onChange={() => setResult(null)} />
        : <TeamInfoForm key={team.id} team={team} onSaved={done} onError={fail} onChange={() => setResult(null)} />}
      {result && <p className={`hint ${result.ok ? 'good' : 'bad'}`} role="status">{result.text}</p>}
    </section>
  )
}

function LoadFailed({ message, onRetry }) {
  return (
    <section className="card">
      <p className="bad" role="alert">정보를 불러오지 못했어요. {message}</p>
      <button type="button" className="btn btn-secondary" onClick={onRetry}>다시 시도</button>
    </section>
  )
}

function TravelInfo({ team, onSaved, onError, onChange }) {
  const [trip, reloadTrip, tripError] = useTripSummary(team.id, true)
  // 여행 정보를 못 받았는데 빈 칸을 보여 주면, 저장할 때 정해 둔 여행지와 날짜가 지워져요
  if (!trip) {
    return tripError ? (
      <>
        <p className="bad" role="alert">여행 정보를 불러오지 못했어요. {tripError}</p>
        <button type="button" className="btn btn-secondary" onClick={reloadTrip}>다시 시도</button>
      </>
    ) : <p className="muted">여행 정보를 불러오는 중…</p>
  }
  return (
    <TravelTeamEdit team={team} info={trip}
      onError={onError} onChange={onChange}
      onSaved={(message) => {
        reloadTrip()
        onSaved(message)
      }} />
  )
}

function TeamInfoForm({ team, onSaved, onError, onChange }) {
  const initial = {
    name: team.name,
    projectName: team.projectName ?? '',
    intro: team.intro ?? '',
    finalDeadline: team.finalDeadline ?? '',
  }
  const [form, setForm] = useState(initial)
  const [saving, setSaving] = useState(false)
  const unchanged = Object.keys(initial).every((k) => form[k] === initial[k])

  const change = (key) => (e) => {
    setForm({ ...form, [key]: e.target.value })
    onChange()
  }

  const save = (e) => {
    e.preventDefault()
    setSaving(true)
    api(`/api/teams/${team.id}`, {
      method: 'PATCH',
      body: JSON.stringify({ ...form, finalDeadline: form.finalDeadline || null }),
    })
      .then(() => onSaved(`"${form.name}" 팀 정보를 저장했어요.`))
      .catch((err) => onError(new Error(err.fields?.[0]?.reason || err.message)))
      .finally(() => setSaving(false))
  }

  return (
    <form className="tp-edit" onSubmit={save}>
      <div className="tp-fields">
        <label className="tp-wide">
          <span>팀 이름 <em>필수</em></span>
          <input value={form.name} onChange={change('name')} maxLength={100} />
        </label>
        <label>
          <span>프로젝트 이름</span>
          <input value={form.projectName} onChange={change('projectName')} maxLength={100} />
        </label>
        <label>
          <span>최종 마감일</span>
          <input type="date" value={form.finalDeadline} onChange={change('finalDeadline')} />
        </label>
        <label className="tp-wide">
          <span>한 줄 소개</span>
          <input value={form.intro} onChange={change('intro')} maxLength={200} />
        </label>
      </div>
      <div className="tp-edit-actions">
        <button type="button" className="btn btn-secondary" disabled={saving || unchanged}
          onClick={() => { setForm(initial); onChange() }}>되돌리기</button>
        <button type="submit" className="btn btn-primary" disabled={saving || unchanged || !form.name.trim()}>
          {saving ? '저장 중…' : '저장'}
        </button>
      </div>
    </form>
  )
}
