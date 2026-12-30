import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import { DestinationField, RegionHint, RegionsFail, guessRegion, regionHome, useRegions } from './RegionField.jsx'
import { formatDateLabel, todayKey, tripDatesError } from './tripCodes.js'

/**
 * 여행 팀의 여행 정보 (내 팀 관리 카드 · 팀 설정). [info, reload, error]
 * info 는 아직 못 받았으면 null. 다시 불러오다 실패하면 받아 둔 것을 그대로 두고 error 만 적어요
 */
export function useTripSummary(teamId, enabled) {
  const [info, setInfo] = useState(null)
  const [error, setError] = useState('')
  const seq = useRef(0)
  const reload = useCallback(() => {
    const mine = ++seq.current // 늦게 온 답(앞 요청 · 다른 팀)은 버려요
    setError('')
    if (!enabled) return
    api(`/api/teams/${teamId}/trip`)
      .then((got) => mine === seq.current && setInfo(got))
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId, enabled])
  useEffect(() => {
    setInfo(null) // 팀이 바뀌면 다시 불러요
    reload()
    return () => { seq.current += 1 }
  }, [reload])
  return [info, reload, error]
}

/** 카드의 짧은 정보 줄 (여행지 · 날짜) */
export function TripFacts({ info }) {
  const dates = info?.startDate
    ? `${formatDateLabel(info.startDate)} ~ ${formatDateLabel(info.endDate ?? info.startDate)}`
    : '미정'
  return (
    <>
      <div><dt>여행지</dt><dd>{info?.destination || '미정'}</dd></div>
      <div><dt>여행 날짜</dt><dd className="num">{dates}</dd></div>
    </>
  )
}

/**
 * 팀 설정 → 팀 정보 (여행 팀): 여행 이름 · 여행지 · 출발하는 날 · 돌아오는 날.
 * 날짜를 아직 안 정했으면 오늘로 채워 두고, 두 날짜가 모두 있어야 저장돼요.
 * 팀 이름은 팀 정보에, 나머지는 여행 정보에 저장해요 (최종 마감일 = 돌아오는 날. 여행 정보를 저장하면 서버가 맞춰요).
 * onChange: 다시 고치기 시작했을 때 (앞의 저장 결과 문구를 지울 수 있게)
 */
export default function TravelTeamEdit({ team, info, onCancel, onSaved, onError, onChange }) {
  const [regions, regionsError, reloadRegions] = useRegions()
  const start = info.startDate ?? todayKey()
  const [form, setFormState] = useState({
    name: team.name,
    destination: info.destination || regionHome(info.regionCode),
    regionCode: info.regionCode ?? '',
    startDate: start,
    endDate: info.endDate ?? start,
  })
  const [saving, setSaving] = useState(false)
  const setForm = (next) => {
    onChange?.()
    setFormState(next)
  }

  const datesBad = tripDatesError(form.startDate, form.endDate)
  const noDates = !form.startDate || !form.endDate
  const set = (key) => (e) => setForm({ ...form, [key]: e.target.value })
  // 출발일을 도착일보다 늦게 바꾸면 도착일도 같은 날로 맞춰요 (여행 정보 탭과 같아요)
  const setStart = (e) => {
    const v = e.target.value
    setForm((f) => ({ ...f, startDate: v, endDate: v && (!f.endDate || f.endDate < v) ? v : f.endDate }))
  }

  const save = async (e) => {
    e.preventDefault()
    if (saving) return
    setSaving(true)
    let half = false // 여행 정보만 저장되고 이름은 못 바꿨는지
    try {
      await api(`/api/teams/${team.id}/trip`, {
        method: 'PUT',
        body: JSON.stringify({
          destination: form.destination.trim(),
          regionCode: form.regionCode || null,
          startDate: form.startDate,
          endDate: form.endDate,
          // 예산은 이 화면에 없어서 보내지 않아요 (서버가 그대로 둬요)
        }),
      })
      half = true
      if (form.name.trim() !== team.name) {
        await api(`/api/teams/${team.id}`, {
          method: 'PATCH',
          body: JSON.stringify({
            name: form.name,
            projectName: team.projectName ?? '',
            intro: team.intro ?? '',
            finalDeadline: form.endDate,
          }),
        })
      }
      onSaved(`"${form.name}" 여행 정보를 저장했어요.`)
    } catch (err) {
      const reason = err.fields?.[0]?.reason || err.message
      if (half) notifyTeamsChanged() // 날짜는 바뀌었으니 캘린더·마감 위젯은 맞춰요
      onError(new Error(half ? `여행지와 날짜는 저장했고, 여행 이름은 바꾸지 못했어요. ${reason}` : reason))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form className="tp-edit" onSubmit={save}>
      <div className="tp-fields">
        <label className="tp-wide">
          <span>여행 이름 <em>필수</em></span>
          <input value={form.name} onChange={set('name')} maxLength={100} />
        </label>
        <div className="tp-field-box tp-wide">
          <label htmlFor={`tte-dest-${team.id}`}>여행지</label>
          <DestinationField id={`tte-dest-${team.id}`} regions={regions} value={form.destination}
            onChange={(destination) => setForm((f) => ({
              ...f, destination, regionCode: guessRegion(regions, destination) || '',
            }))}
            onPick={(destination, regionCode) => setForm((f) => ({ ...f, destination, regionCode }))} />
          <RegionHint regions={regions} destination={form.destination} regionCode={form.regionCode} />
          <RegionsFail error={regionsError} onRetry={reloadRegions} />
        </div>
        <label>
          <span>출발하는 날</span>
          <input type="date" value={form.startDate} onChange={setStart} />
        </label>
        <label>
          <span>돌아오는 날</span>
          <input type="date" value={form.endDate} min={form.startDate || undefined} onChange={set('endDate')} />
          {datesBad && !noDates && <small className="bad">{datesBad}</small>}
        </label>
      </div>
      {!info.startDate && !noDates && <p className="muted small">아직 정한 날짜가 없어서 오늘로 채워 뒀어요. 저장해야 정해져요.</p>}
      {noDates && <p className="bad small" role="alert">출발하는 날과 돌아오는 날을 모두 정해 주세요</p>}
      <p className="muted small">예산과 대표 사진은 여행 정보 탭에서 바꿔요.</p>
      <div className="tp-edit-actions">
        {onCancel && <button type="button" className="btn btn-secondary" onClick={onCancel}>취소</button>}
        <button type="submit" className="btn btn-primary" disabled={saving || !form.name.trim() || noDates || !!datesBad}>
          {saving ? '저장 중…' : '저장'}
        </button>
      </div>
    </form>
  )
}
