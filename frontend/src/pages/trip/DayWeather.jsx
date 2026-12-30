import { useEffect, useState } from 'react'
import { api } from '../../api.js'
import { WxIcon } from '../overview/WeatherWidget.jsx'
import { useKstDay } from '../../useKstDay.js'
import { formatDateLabel, opensOn } from './tripCodes.js'

/**
 * 여행 일정의 날짜 옆 날씨 아이콘 (여행 날씨 GET /trip/weather 를 그대로 써요).
 * 예보는 기상청 단기·중기 예보라 대략 열흘 안쪽 날짜만 있어요. 없는 날은 아무것도 안 보여요.
 *
 *   const weather = useDayWeather(teamId)   // Map(date → 예보)
 *   <DayWeather forecast={weather.get(day)} />
 *   <DayWeatherLine forecast={weather.get(day)} />   // 여행 계획: 날씨·기온·비 올 확률까지 글자로
 *
 * 예보가 없는 여행 날짜는 { status: 'PAST' | 'NOT_YET' | 'MISSING', opensOn } 만 들어 있어요 (아이콘은 안 보이고, DayWeatherLine 은 이유를 보여요)
 */
export function useDayWeather(teamId) {
  const [byDate, setByDate] = useState(() => new Map())
  const today = useKstDay()
  useEffect(() => {
    let alive = true
    api(`/api/teams/${teamId}/trip/weather`)
      .then((data) => {
        if (!alive || data?.state !== 'READY') return
        const map = new Map()
        // 여행 기간 밖 날짜도 예보가 있으면 보여요 (upcoming), 여행 날짜 예보가 우선
        data.upcoming?.forEach((f) => map.set(f.date, f))
        data.tripDays?.forEach((d) => map.set(d.date, d.status === 'FORECAST' && d.forecast ? d.forecast : { status: d.status, opensOn: d.status === 'NOT_YET' ? opensOn(d.date) : null }))
        setByDate(map)
      })
      .catch(() => {}) // 날씨는 덤이라 실패해도 조용히 넘어가요
    return () => {
      alive = false
    }
  }, [teamId, today])
  return byDate
}

const deg = (v) => (v == null ? '–' : `${v}°`)

export function weatherText(f) {
  if (!f) return ''
  return [
    f.text,
    (f.minTemp != null || f.maxTemp != null) && `${deg(f.minTemp)} / ${deg(f.maxTemp)}`,
    f.pop != null && `비 ${f.pop}%`,
  ].filter(Boolean).join(' · ')
}

export default function DayWeather({ forecast, size = 20, className = '' }) {
  if (!forecast?.sky) return null
  const text = weatherText(forecast)
  return (
    <span className={`trip-day-wx ${className}`} title={text} aria-label={`날씨: ${text}`} role="img">
      <WxIcon sky={forecast.sky} size={size} />
    </span>
  )
}

/** 날짜 제목 옆에 날씨를 글자로: 아이콘 맑음 8° / 13° 비 20%. 지난 날이나 아직 예보가 없는 날은 그렇다고 알려 줘요 */
export function DayWeatherLine({ forecast }) {
  if (!forecast) return null
  if (!forecast.sky) {
    if (!forecast.status) return null
    const text = forecast.status === 'PAST' ? '지난 날이라 예보가 없어요'
      : forecast.status === 'MISSING' ? '예보를 받지 못했어요'
      : forecast.opensOn ? `예보는 ${formatDateLabel(forecast.opensOn, { weekday: false })}쯤 나와요` : '아직 예보가 없어요'
    return <span className="trip-day-wxline is-none">{text}</span>
  }
  return (
    <span className="trip-day-wxline" title="기상청 예보">
      <WxIcon sky={forecast.sky} size={20} />
      {forecast.text && <span>{forecast.text}</span>}
      {(forecast.minTemp != null || forecast.maxTemp != null) && (
        <b className="num"><span className="trip-wx-min">{deg(forecast.minTemp)}</span> / {deg(forecast.maxTemp)}</b>
      )}
      {forecast.pop != null && <span className="num">비 {forecast.pop}%</span>}
    </span>
  )
}
