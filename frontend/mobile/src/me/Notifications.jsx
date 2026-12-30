import useNotificationSettings from '../../../src/features/notification/useNotificationSettings.js'
import TimeSelect, { DAYS } from '../../../src/features/notification/TimeSelect.jsx'
import '../../../src/features/notification/notification-settings.css'
import { Failure, Header } from '../shell/navigation.jsx'

export default function Notifications() {
  return <>
    <Header title="알림 설정" back="/m/me" />
    <Settings />
  </>
}

function Row({ label, on, onClick }) {
  return <button type="button" className="m-plain m-row"
    role="switch" aria-checked={on} onClick={onClick}>
    <span className="m-grow">{label}</span>
    <span className={on ? 'switch on' : 'switch'} aria-hidden="true"><span className="switch-knob" /></span>
  </button>
}

// "입력 중" 표시와 컴퓨터 알림은 컴퓨터 브라우저용이라 휴대폰에는 없어요.
function Settings() {
  const { form, message, error, saving, load, setQuiet, toggleType, toggleDay, save } = useNotificationSettings('/api/users/me/notification-settings')
  if (!form) {
    return <main className="m-scroll">{error ? <Failure error={error} retry={load} /> : <p>불러오고 있어요…</p>}</main>
  }
  const quiet = form.quietHours
  return <main className="m-scroll">
    <p>모든 팀에 똑같이 적용돼요.</p>
    <form onSubmit={save}>
      <section className="m-section">
        <h2>받을 알림</h2>
        {form.types.map(t => <Row key={t.type} label={t.label} on={t.site} onClick={() => toggleType(t.type)} />)}
      </section>

      <section className="m-section">
        <h2>방해 금지 시간</h2>
        <Row label="방해 금지 켜기" on={quiet.enabled} onClick={() => setQuiet({ enabled: !quiet.enabled })} />
        <p>이 시간에는 휴대폰 알림이 오지 않아요. 웹 화면의 알림 목록에는 남아요.</p>
        <fieldset className="ns-quiet" disabled={!quiet.enabled}>
          <TimeSelect label="시작" value={quiet.start} onChange={start => setQuiet({ start })} />
          <TimeSelect label="끝" value={quiet.end} onChange={end => setQuiet({ end })} />
          {quiet.start && quiet.end && quiet.start > quiet.end &&
            <p>밤을 넘겨요: 고른 요일 {quiet.start} 부터 다음 날 {quiet.end} 까지</p>}
          <div className="ns-days" role="group" aria-label="방해 금지 요일">
            {DAYS.map(([key, label]) => <button key={key} type="button" aria-pressed={quiet.days.includes(key)}
              className={quiet.days.includes(key) ? 'ns-day is-on' : 'ns-day'} onClick={() => toggleDay(key)}>{label}</button>)}
          </div>
          <Row label="나를 부른 알림과 1:1 메시지는 받기" on={quiet.allowMention}
            onClick={() => setQuiet({ allowMention: !quiet.allowMention })} />
        </fieldset>
      </section>

      <div className="m-stack">
        <button type="submit" disabled={saving}>{saving ? '저장 중…' : '저장'}</button>
      </div>
      {message && <p role="status">{message}</p>}
      {error && <p className="bad" role="alert">{error}</p>}
    </form>
  </main>
}
