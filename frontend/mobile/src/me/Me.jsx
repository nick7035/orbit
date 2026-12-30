import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import Push from './Push.jsx'
import Avatar from '../../../src/components/Avatar.jsx'
import Icon from '../../../src/components/Icon.jsx'
import { cutPhone, PhoneList, usePhonePasses } from '../../../src/components/PhonePasses.jsx'
import { addPhone, dayLabel, phoneName } from '../../../src/phonePass.js'
import { setTheme, useTheme } from '../../../src/theme.js'
import { Failure, useMobile } from '../shell/navigation.jsx'

export default function Me({ signOut }) {
  const { user } = useMobile()
  const theme = useTheme()
  useEffect(() => {
    document.querySelector('meta[name="theme-color"]').content = getComputedStyle(document.documentElement).getPropertyValue('--surface').trim()
  }, [theme])
  return <>
    <main className="m-scroll">
      <header className="m-profile">
        <Avatar user={user} size="lg" />
        <div className="m-grow"><h1>{user.name}</h1><small>{user.email}</small></div>
      </header>
      <section className="m-section">
        <Push />
        <Link className="m-row" to="/m/notifications"><span className="m-grow">알림 설정</span><Icon name="chevron" /></Link>
      </section>
      <section className="m-section">
        <div className="m-row">
          <span className="m-grow">화면 모드</span>
          <span className="m-segment" role="group" aria-label="화면 모드">
            {['light', 'dark'].map(mode => <button key={mode} className="m-plain" aria-pressed={theme === mode} onClick={() => setTheme(mode)}>
              {mode === 'light' ? '밝게' : '어둡게'}
            </button>)}
          </span>
        </div>
        <Outside />
        <Link className="m-row" to="/m/password"><span className="m-grow">비밀번호 바꾸기</span><Icon name="chevron" /></Link>
      </section>
      <section className="m-section">
        <a className="m-row" href="/app"><span className="m-grow">웹 화면으로 보기</span><Icon name="chevron" /></a>
        <button className="m-plain m-row bad" onClick={signOut}>로그아웃</button>
      </section>
    </main>
  </>
}

/** 이 휴대폰을 밖에서도 쓰기. 서버가 gate 를 안 주면(기능 꺼짐) 아무것도 안 보여요 */
function Outside() {
  const { confirm } = useMobile()
  const { data, failed, reload } = usePhonePasses()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  if (!/Android/i.test(navigator.userAgent)) return null
  if (failed) return <Failure error="밖에서 쓰기 상태를 불러오지 못했어요" retry={reload} />
  if (!data?.gate) return null
  const { current, phones } = data
  const on = current.state === 'mine'
  const others = phones.filter(phone => !phone.current)

  async function toggle() {
    setBusy(true)
    setError('')
    try {
      if (on) await cutPhone({ current: true }, confirm)
      else await addPhone(await phoneName())
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }

  return <section>
    <button className="m-plain m-row" role="switch"
      aria-checked={on} disabled={busy} onClick={toggle}>
      <span className="m-grow">이 휴대폰을 밖에서도 쓰기</span>
      <span className={on ? 'switch on' : 'switch'} aria-hidden="true"><span className="switch-knob" /></span>
    </button>
    <p>{on ? `${dayLabel(current.expiresAt)}까지. 허용된 와이파이에서 앱을 열면 저절로 늘어나요.`
      : current.state === 'other' ? '다른 계정으로 등록한 휴대폰이에요'
      : '데이터로도 열려요. 이 와이파이에서 30일에 한 번은 열어 주세요.'}</p>
    {error && <p className="bad" role="alert">{error}</p>}
    {!!others.length && <PhoneList phones={others} confirm={confirm} />}
  </section>
}
