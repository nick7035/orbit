import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { WxIcon } from '../overview/WeatherWidget.jsx'
import { useKstDay } from '../../useKstDay.js'
import RegionField, { RegionsFail, guessRegion, regionHome, useRegions } from './RegionField.jsx'
import { formatDateLabel } from './tripCodes.js'

const NO_FORECAST = { PAST: '지난 날', NOT_YET: '아직 예보가 없어요', MISSING: '예보를 받지 못했어요' }

const temp = (v) => (v == null ? '–' : `${v}°`)

/**
 * 여행 대시보드 · 여행지 날씨 (기상청, 여행 정보의 지역 대표 도시 기준).
 * 예보는 오늘부터 최대 10일 뒤까지라서, 더 먼 여행 날짜는 "아직 예보가 없어요" 로 보여요.
 * 지역을 아직 안 골랐으면 이 자리에서 골라요: 팀장·관리자는 여행 정보에 저장, 팀원은 저장 없이 미리 보기.
 */
export default function TripWeatherCard({ teamId, canEdit, info, onInfoSaved }) {
  const [data, setData] = useState(null)
  const [error, setError] = useState('')
  const [preview, setPreview] = useState('') // 팀원이 미리 보는 지역 코드

  const today = useKstDay()

  const seq = useRef(0) // 지역을 연달아 바꾸면 마지막 답만 써요
  const load = useCallback(() => {
    const mine = ++seq.current
    setError('')
    setData(null)
    const q = preview ? `?region=${encodeURIComponent(preview)}` : ''
    api(`/api/teams/${teamId}/trip/weather${q}`)
      .then((d) => mine === seq.current && setData(d))
      .catch((e) => mine === seq.current && setError(e.message))
  }, [teamId, preview])
  useEffect(() => {
    load()
    return () => { seq.current += 1 }
  }, [load, today])

  return (
    <section className="sheet trip-wx">
      <div className="trip-sheet-head">
        <h2>여행지 날씨</h2>
        {data?.regionLabel && (
          <span className="trip-wx-region">
            <span className="pill">{data.regionLabel}{preview ? ' · 미리 보기' : ''}</span>
            {preview && (
              <button type="button" className="link-button small" onClick={() => setPreview('')}>지우기</button>
            )}
          </span>
        )}
      </div>
      <Body data={data} error={error} reload={load} teamId={teamId} canEdit={canEdit} info={info}
        onPreview={setPreview} onInfoSaved={onInfoSaved} />
    </section>
  )
}

/** 지역 고르기 (날씨 카드 안). 고르면 바로 날씨를 보여 줘요 */
function PickRegion({ teamId, canEdit, info, onPreview, onInfoSaved }) {
  const [regions, regionsError, reloadRegions] = useRegions()
  const [value, setValue] = useState('')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  // 여행지로 짐작되는 지역을 먼저 채워 둬요 (고르기 전까지는 저장 안 해요)
  useEffect(() => {
    if (regions.length) setValue((v) => v || guessRegion(regions, info?.destination) || '')
  }, [regions, info?.destination])

  const apply = (code) => {
    setValue(code)
    if (!code) return
    if (!canEdit || !info) {
      onPreview(code)
      return
    }
    setSaving(true)
    setError('')
    // 지역만 보내요. 날짜·예산까지 보내면 그 사이 다른 사람이 바꾼 것을 옛 값으로 덮어요
    // (여행지는 아직 비어 있을 때만 서버가 채워요)
    api(`/api/teams/${teamId}/trip/region`, {
      method: 'PATCH',
      body: JSON.stringify({ regionCode: code, destination: regionHome(code) }),
    })
      .then((next) => onInfoSaved?.(next))
      .catch((e) => setError(e.message))
      .finally(() => setSaving(false))
  }

  return (
    <div className="trip-wx-pick">
      <p className="muted small">
        {canEdit ? '날씨를 볼 지역을 골라 주세요. 여행 정보에도 저장돼요.' : '날씨를 볼 지역을 골라 보세요. 저장은 리더·관리자만 할 수 있어요.'}
      </p>
      <div className="trip-wx-pick-row">
        <RegionField regions={regions} value={value} onChange={apply} disabled={saving} placeholder="지역" />
        <button type="button" className="btn btn-primary btn-sm" disabled={!value || saving} onClick={() => apply(value)}>
          {saving ? '저장하는 중…' : canEdit ? '날씨 보기' : '미리 보기'}
        </button>
      </div>
      <RegionsFail error={regionsError} onRetry={reloadRegions} />
      {error && <p className="bad small" role="alert">{error}</p>}
    </div>
  )
}

function Body({ data, error, reload, teamId, canEdit, info, onPreview, onInfoSaved }) {
  if (error) {
    return (
      <div className="trip-wx-state" role="alert">
        <strong>불러오지 못했어요</strong>
        <p className="muted small">{error}</p>
        <button type="button" className="btn btn-secondary btn-sm" onClick={reload}>다시 시도</button>
      </div>
    )
  }
  if (!data) return <p className="muted small">날씨를 불러오는 중…</p>

  if (data.state === 'NO_KEY') {
    return (
      <div className="trip-wx-state">
        <strong>설정이 필요해요</strong>
        <p className="muted small">기상청 키 <code className="trip-code">KMA_SERVICE_KEY</code> 를 서버 .env 에 넣으면 보여요.</p>
      </div>
    )
  }
  if (data.state === 'NO_REGION') {
    return <PickRegion teamId={teamId} canEdit={canEdit} info={info} onPreview={onPreview} onInfoSaved={onInfoSaved} />
  }
  if (data.state === 'ERROR') {
    return (
      <div className="trip-wx-state" role="alert">
        <strong>불러오지 못했어요</strong>
        <p className="muted small">{data.message}</p>
        <button type="button" className="btn btn-secondary btn-sm" onClick={reload}>다시 시도</button>
      </div>
    )
  }

  const anyForecast = data.tripDays.some((d) => d.status === 'FORECAST')
  return (
    <>
      {data.tripDays.length > 0 && (
        <ul className="trip-wx-days">
          {data.tripDays.map((d, i) => (
            <li key={d.date} className={d.status !== 'FORECAST' ? 'is-empty' : ''}>
              <span className="trip-wx-date">
                <b>{i + 1}일차</b> {formatDateLabel(d.date)}
              </span>
              {d.status === 'FORECAST' ? (
                <>
                  <span className="trip-wx-sky"><WxIcon sky={d.forecast.sky} size={22} /> {d.forecast.text ?? ''}</span>
                  <span className="trip-wx-temp num">
                    <span className="trip-wx-min">{temp(d.forecast.minTemp)}</span> / <span>{temp(d.forecast.maxTemp)}</span>
                  </span>
                  <span className="trip-wx-pop num">{d.forecast.pop != null ? `비 ${d.forecast.pop}%` : ''}</span>
                </>
              ) : (
                <span className="trip-wx-none muted">{NO_FORECAST[d.status] ?? '아직 예보가 없어요'}</span>
              )}
            </li>
          ))}
        </ul>
      )}

      {!anyForecast && data.upcoming.length === 0 && (
        <p className="muted small">
          지금 날씨를 받지 못했어요. <button type="button" className="link-button" onClick={reload}>다시 시도</button>
        </p>
      )}
      {!anyForecast && data.upcoming.length > 0 && (
        <>
          <p className="muted small trip-wx-sub">
            {data.tripDays.length && data.forecastUntil ? `예보는 ${formatDateLabel(data.forecastUntil)}까지 나와요. ` : ''}지금 {data.regionLabel} 날씨
          </p>
          <ul className="trip-wx-now">
            {data.upcoming.map((d) => (
              <li key={d.date}>
                <span className="muted small">{formatDateLabel(d.date)}</span>
                <WxIcon sky={d.sky} size={26} />
                <span className="num trip-wx-temp"><span className="trip-wx-min">{temp(d.minTemp)}</span> / {temp(d.maxTemp)}</span>
              </li>
            ))}
          </ul>
        </>
      )}

      {data.message && <p className="muted small">{data.message}</p>}
      <p className="trip-wx-source muted">기상청 · {data.city} 기준</p>
    </>
  )
}
