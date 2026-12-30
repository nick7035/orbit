import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { get, put } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { CATEGORIES, labelOf } from '../common/codes.js'

/**
 * 새 의뢰 알림 켜고 끄기 (일거리 찾기 화면). 받는 분야는 내 전문가 프로필의 분야예요.
 * 마켓 알림 설정의 "새 의뢰" 와 같은 스위치예요. 분야가 없으면 켜 두어도 올 알림이 없어서, 프로필에서 분야를 고르라고 알려 줘요.
 */
export default function RequestAlertToggle() {
  const [setting, setSetting] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  useEffect(() => {
    let alive = true
    get('/api/market/request-alerts').then((s) => alive && setSetting(s)).catch(() => {})
    return () => { alive = false }
  }, [])
  if (!setting) return null

  const change = () => {
    setBusy(true)
    setError('')
    put('/api/market/request-alerts', { enabled: !setting.enabled })
      .then(setSetting).catch((e) => setError(e.message)).finally(() => setBusy(false))
  }
  const names = setting.categories.map((c) => labelOf(CATEGORIES, c)).filter(Boolean)

  return (
    <div className="rb-alert">
      <Icon name="bell" size={18} />
      <p>
        <b>새 의뢰 알림</b>
        <span>
          {names.length === 0 ? '프로필에서 분야를 고르면 딱 맞는 새 의뢰를 알려 드릴게요.'
            : setting.enabled ? `${names.join(', ')} 의뢰가 올라오면 바로 알려 드릴게요.` : '지금은 꺼져 있어요. 켜 두면 새 의뢰를 바로 알려 드릴게요.'}
          {' '}<Link to="/market/profile">{names.length === 0 ? '분야 고르기' : '분야 바꾸기'}</Link>
        </span>
        {error && <span className="rb-alert-error" role="alert">{error}</span>}
      </p>
      {names.length > 0 && (
        <button type="button" role="switch" aria-checked={setting.enabled} aria-label="새 의뢰 알림" className={`rb-switch${setting.enabled ? ' is-on' : ''}`} disabled={busy} onClick={change} />
      )}
    </div>
  )
}
