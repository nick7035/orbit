import { usePageMenu } from '../../components/AppContextMenu.jsx'
import Icon from '../../components/Icon.jsx'
import TimeSelect, { DAYS } from './TimeSelect.jsx'
import useNotificationSettings from './useNotificationSettings.js'
import './notification-settings.css'

/** 알림 종류 아이콘 (알림 목록과 같은 아이콘) */
const TYPE_ICON = { TASK: 'check', DEADLINE: 'clock', MENTION: 'at', FILE: 'file', MARKET: 'flag', MARKET_REQUEST: 'search', MARKET_QUOTE: 'file', MARKET_DEVLOG: 'clock' }

export function Switch({ label, on, onClick }) {
  return (
    <button type="button" role="switch" aria-checked={on} aria-label={label}
      className={`switch${on ? ' on' : ''}`} onClick={onClick}>
      <span className="switch-knob" />
    </button>
  )
}

/**
 * 알림 설정 한 벌: 종류별 켜기·끄기 + 방해 금지 시간 + 저장. Orbit 과 마켓이 같이 써요 (저장하는 곳은 따로).
 *   url       불러오고 저장하는 주소
 *   menuItems 우클릭 메뉴에 더할 항목
 *   mention   방해 금지 중에도 멘션은 띄우기를 고를 수 있는지 (마켓에는 멘션이 없어요)
 *   hints     종류별 설명 { MARKET_QUOTE: '…' }
 *   fixed     끌 수 없는 종류 [{ type, label }]
 *   children  저장 버튼 위에 더 넣을 칸
 */
export default function NotificationSettingsForm({ url, menuItems = [], mention = true, hints = {}, fixed = [], children }) {
  const { form, message, error, saving, setQuiet, toggleType, toggleDay, save } = useNotificationSettings(url)

  usePageMenu(() => (form ? {
    title: '알림 설정',
    items: [
      { key: 'ns-quiet', label: form.quietHours.enabled ? '방해 금지 시간 끄기' : '방해 금지 시간 켜기', icon: 'moon', onSelect: () => setQuiet({ enabled: !form.quietHours.enabled }) },
      ...menuItems,
    ],
  } : null))

  if (!form) {
    return error ? <p className="bad" role="alert">{error}</p> : <p className="muted">불러오는 중…</p>
  }

  const quiet = form.quietHours
  const overnight = quiet.start && quiet.end && quiet.start > quiet.end

  return (
    <form onSubmit={save}>
      <section className="card">
        <h2 className="ns-h">받을 알림</h2>
        <ul className="ns-types">
          {fixed.map((t) => (
            <li key={t.type} className="ns-switch">
              <span className="ns-type"><Icon name={TYPE_ICON[t.type] ?? 'bell'} size={16} /><span>{t.label}{hints[t.type] && <small>{hints[t.type]}</small>}</span></span>
              <span className="muted small ns-fixed">항상 받아요</span>
            </li>
          ))}
          {form.types.map((t) => (
            <li key={t.type} className="ns-switch">
              <span className="ns-type"><Icon name={TYPE_ICON[t.type] ?? 'bell'} size={16} /><span>{t.label}{hints[t.type] && <small>{hints[t.type]}</small>}</span></span>
              <Switch label={t.label} on={t.site} onClick={() => toggleType(t.type)} />
            </li>
          ))}
        </ul>
        <p className="muted small">끈 종류는 알림이 아예 만들어지지 않아요.</p>
      </section>

      <section className="card">
        <div className="ns-switch">
          <span className="ns-h"><Icon name="moon" size={16} className="icon-inline" />방해 금지 시간</span>
          <Switch label="방해 금지 시간" on={quiet.enabled} onClick={() => setQuiet({ enabled: !quiet.enabled })} />
        </div>
        <p className="muted small">이 시간에 온 알림은 알림 목록에만 남고, 화면에 팝업으로 뜨지 않아요.</p>

        <fieldset className="ns-quiet" disabled={!quiet.enabled}>
          <div className="ns-times">
            <TimeSelect label="시작" value={quiet.start} onChange={(start) => setQuiet({ start })} />
            <span className="ns-tilde" aria-hidden="true">~</span>
            <TimeSelect label="끝" value={quiet.end} onChange={(end) => setQuiet({ end })} />
          </div>
          {overnight && <p className="muted small num">밤을 넘겨요: 고른 요일 {quiet.start} 부터 다음 날 {quiet.end} 까지</p>}

          <div className="ns-days" role="group" aria-label="방해 금지 요일">
            {DAYS.map(([key, label]) => (
              <button key={key} type="button" aria-pressed={quiet.days.includes(key)}
                className={`ns-day${quiet.days.includes(key) ? ' is-on' : ''}`} onClick={() => toggleDay(key)}>
                {label}
              </button>
            ))}
          </div>

          {mention && <label className="nf-check">
            <input type="checkbox" checked={quiet.allowMention} onChange={(e) => setQuiet({ allowMention: e.target.checked })} />
            방해 금지 중에도 나를 부른 알림(멘션)은 띄우기
          </label>}
        </fieldset>
      </section>

      {children}

      <div className="row ns-actions">
        <button type="submit" disabled={saving}>{saving ? '저장 중…' : '저장'}</button>
        {message && <span className="good small">{message}</span>}
        {error && <span className="bad small">{error}</span>}
      </div>
    </form>
  )
}
