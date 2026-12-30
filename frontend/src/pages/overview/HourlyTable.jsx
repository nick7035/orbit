import { WxIcon } from './WeatherWidget.jsx'

const hourLabel = (h) => (h === 0 ? '자정' : h === 12 ? '정오' : h < 12 ? `오전 ${h}시` : `오후 ${h - 12}시`)

/**
 * 고른 날의 시간대별 예보 표 (날씨 창 안).
 * 기상청 시간대별 예보는 3~4일 뒤까지만 나와요. 그 뒤 날짜를 고르면 안내만 보여 줘요.
 * @param hours [{ date, hour, sky, text, temp, pop, rain, snow, humidity, wind }] 지금 시각부터
 */
export default function HourlyTable({ hours, date, label }) {
  const rows = hours.filter((h) => h.date === date)
  if (!rows.length) {
    return (
      <p className="muted small wxh-none" role="status">
        {hours.length > 0 && date > hours.at(-1).date ? '시간대별 예보는 3~4일 뒤까지만 나와요.' : '이 날은 남은 시간대별 예보가 없어요.'}
      </p>
    )
  }
  return (
    <div className="wxh-scroll" key={date} tabIndex={0} role="region" aria-label={`${label} 시간대별 예보`}>
      <table className="wxh-table">
        <thead>
          <tr>
            <th scope="col">시각</th>
            <th scope="col">날씨</th>
            <th scope="col">기온</th>
            <th scope="col">강수확률</th>
            <th scope="col">강수량</th>
            <th scope="col" className="wxh-extra">습도</th>
            <th scope="col" className="wxh-extra">바람</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((h) => (
            <tr key={h.hour}>
              <th scope="row" className="num">{hourLabel(h.hour)}</th>
              <td><span className="wxh-sky"><WxIcon sky={h.sky} size={20} /> <span className="wxh-sky-text">{h.text ?? '–'}</span></span></td>
              <td className="num wxh-temp">{h.temp == null ? '–' : `${h.temp}°`}</td>
              <td className={`num${h.pop >= 60 ? ' wxh-wet' : ''}`}>{h.pop == null ? '–' : `${h.pop}%`}</td>
              <td className="num wxh-amount">{[h.rain, h.snow && `눈 ${h.snow}`].filter(Boolean).join(' · ') || '–'}</td>
              <td className="num wxh-extra">{h.humidity == null ? '–' : `${h.humidity}%`}</td>
              <td className="num wxh-extra">{h.wind == null ? '–' : `${h.wind}m/s`}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
