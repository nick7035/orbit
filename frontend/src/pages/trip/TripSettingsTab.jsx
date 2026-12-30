import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api, upload } from '../../api.js'
import { notifyTeamsChanged } from '../../components/AppShell.jsx'
import Icon from '../../components/Icon.jsx'
import MoneyInput from './MoneyInput.jsx'
import { DestinationField, RegionHint, RegionsFail, guessRegion, regionHome, useRegions } from './RegionField.jsx'
import { todayKey, tripDatesError } from './tripCodes.js'
import './trip.css'

/**
 * 팀 설정 → 여행 정보 (여행 팀에서만). 여행지·출발·도착일·예산·대표 사진.
 * 날짜를 아직 안 정했으면 오늘로 채워 두고, 두 날짜가 모두 있어야 저장돼요.
 * 바꾸기는 팀장·관리자만, 보기는 누구나.
 * 팀을 막 만들고 들어왔으면(?setup=1) 저장한 뒤 여행 계획으로 넘어가요.
 */
export default function TripSettingsTab({ teamId }) {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const setup = params.get('setup') === '1'
  const planPath = `/teams/${teamId}/itinerary`
  const [info, setInfo] = useState(null)
  const [regions, regionsError, reloadRegions] = useRegions()
  const [form, setForm] = useState(null)
  const [error, setError] = useState('')
  const [saved, setSaved] = useState('')
  const [saving, setSaving] = useState(false)
  const [uploading, setUploading] = useState(false)
  const fileRef = useRef(null)

  const load = useCallback(() => {
    setError('')
    api(`/api/teams/${teamId}/trip`)
      .then((i) => {
        setInfo(i)
        // 바꿀 수 없는 사람에게는 채운 날짜를 보여 주지 않아요 (정해진 날짜로 오해해요)
        const start = i.startDate ?? (i.canEdit ? todayKey() : '')
        setForm({
          destination: i.destination || regionHome(i.regionCode),
          regionCode: i.regionCode ?? '',
          startDate: start,
          endDate: i.endDate ?? start,
          budget: i.budget ? String(i.budget) : '',
        })
      })
      .catch((e) => setError(e.message))
  }, [teamId])
  useEffect(load, [load])

  // 지역을 아직 안 골랐으면 여행지로 짐작해 미리 채워 둬요 (저장해야 정해져요)
  useEffect(() => {
    if (!regions.length || !info?.canEdit || info.regionCode) return
    setForm((f) => (f && !f.regionCode && f.destination ? { ...f, regionCode: guessRegion(regions, f.destination) || '' } : f))
  }, [regions, info?.canEdit, info?.regionCode])

  if (error && !info) return (
    <section className="card">
      <p className="bad" role="alert">여행 정보를 불러오지 못했어요. {error}</p>
      <button type="button" className="btn btn-secondary" onClick={load}>다시 시도</button>
    </section>
  )
  if (!info || !form) return <section className="card"><p className="muted">불러오는 중…</p></section>

  const locked = !info.canEdit
  const set = (key) => (e) => {
    setError('')
    setSaved('')
    const v = e.target.value
    // 출발일을 넣거나 도착일보다 늦게 바꾸면 도착일도 같은 날로 맞춰요
    if (key === 'startDate' && v && (!form.endDate || form.endDate < v)) setForm({ ...form, startDate: v, endDate: v })
    else setForm({ ...form, [key]: v })
  }
  // 날씨 지역은 여행지에 맞춰 저절로 정해요 (예: 강릉·속초 → 강원 영동)
  const changeDestination = (destination) => {
    setSaved('')
    setForm((f) => ({ ...f, destination, regionCode: guessRegion(regions, destination) || '' }))
  }

  const submit = (e) => {
    e.preventDefault()
    const missing = [!form.startDate && '떠나는 날', !form.endDate && '돌아오는 날'].filter(Boolean)
    if (missing.length) {
      setSaved('')
      setError(`${missing.join('·')}을 정해 주세요`)
      return
    }
    const badDates = tripDatesError(form.startDate, form.endDate)
    if (badDates) {
      setSaved('')
      setError(badDates)
      return
    }
    setSaving(true)
    setError('')
    setSaved('')
    api(`/api/teams/${teamId}/trip`, {
      method: 'PUT',
      body: JSON.stringify({
        destination: form.destination,
        regionCode: form.regionCode || null,
        startDate: form.startDate,
        endDate: form.endDate,
        budget: form.budget === '' ? 0 : Number(form.budget),
      }),
    })
      .then((i) => {
        setInfo(i)
        setSaved('저장했어요')
        notifyTeamsChanged() // 돌아오는 날이 팀의 마감일이라, 캘린더 · 마감 위젯도 바로 바뀌게
        // 처음 정하는 중이면 여행 계획으로
        if (setup) navigate(planPath, { replace: true })
      })
      .catch((err) => setError(err.message))
      .finally(() => setSaving(false))
  }

  const pickCover = (e) => {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    setUploading(true)
    setError('')
    upload(`/api/teams/${teamId}/trip/cover`, file).promise
      .then((res) => setInfo((i) => ({ ...i, coverUrl: res.coverUrl })))
      .catch((err) => setError(err.message))
      .finally(() => setUploading(false))
  }

  const removeCover = () => {
    setError('')
    api(`/api/teams/${teamId}/trip/cover`, { method: 'DELETE' })
      .then(() => setInfo((i) => ({ ...i, coverUrl: null })))
      .catch((err) => setError(err.message))
  }

  return (
    <section className="card trip-settings">
      <h2>여행 정보</h2>
      <p className="muted small">팀 하나가 여행 하나예요. 국내 여행만 지원해요.{locked && ' 리더·관리자만 바꿀 수 있어요.'}</p>

      <div className="trip-cover-edit">
        <div className={`trip-cover-preview${info.coverUrl ? '' : ' is-empty'}`}
          style={info.coverUrl ? { backgroundImage: `url(${info.coverUrl})` } : undefined}>
          {!info.coverUrl && <span>대표 사진 없음</span>}
        </div>
        {!locked && (
          <div className="trip-cover-actions">
            <input ref={fileRef} type="file" accept="image/png,image/jpeg,image/webp" hidden onChange={pickCover} />
            <button type="button" className="btn btn-secondary btn-sm" disabled={uploading} onClick={() => fileRef.current?.click()}>
              <Icon name="upload" size={14} /> {uploading ? '올리는 중…' : info.coverUrl ? '사진 바꾸기' : '사진 올리기'}
            </button>
            {info.coverUrl && <button type="button" className="btn btn-ghost btn-sm" onClick={removeCover}>사진 빼기</button>}
            <p className="muted small">PNG·JPG·WEBP, 5MB 까지. 여행 계획 맨 위에 크게 보여요.</p>
          </div>
        )}
      </div>

      <form className="trip-form" onSubmit={submit}>
        <div className="field">
          <label htmlFor="trip-dest-input">여행지</label>
          <DestinationField id="trip-dest-input" regions={regions} value={form.destination} disabled={locked}
            onChange={changeDestination}
            onPick={(destination, regionCode) => { setSaved(''); setForm((f) => ({ ...f, destination, regionCode })) }} />
          <RegionHint regions={regions} destination={form.destination} regionCode={form.regionCode} />
          {!locked && <RegionsFail error={regionsError} onRetry={reloadRegions} />}
        </div>
        <label className="field">
          <span>예산</span>
          <MoneyInput value={form.budget} onChange={(budget) => { setSaved(''); setForm({ ...form, budget }) }} disabled={locked} placeholder="0" aria-label="예산 (원)" />
        </label>
        <label className="field">
          <span>떠나는 날</span>
          <input type="date" value={form.startDate} onChange={set('startDate')} disabled={locked} />
        </label>
        <label className="field">
          <span>돌아오는 날</span>
          <input type="date" value={form.endDate} min={form.startDate || undefined} onChange={set('endDate')} disabled={locked} />
        </label>
        {!locked && !info.startDate && form.startDate && form.endDate && <p className="muted small trip-wide">아직 정한 날짜가 없어서 오늘로 채워 뒀어요. 저장해야 정해져요.</p>}
        {error && <p className="bad small trip-wide" role="alert">{error}</p>}
        {!locked && (
          <div className="trip-wide trip-form-foot">
            {saved && <span className="good small">{saved}</span>}
            {setup && (
              <button type="button" className="btn btn-ghost" onClick={() => navigate(planPath, { replace: true })}>나중에 정하기</button>
            )}
            <button type="submit" className="btn btn-primary" disabled={saving}>
              {saving ? '저장하는 중…' : setup ? '저장하고 여행 계획으로' : '저장'}
            </button>
          </div>
        )}
      </form>
    </section>
  )
}
