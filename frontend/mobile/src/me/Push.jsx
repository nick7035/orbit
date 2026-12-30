import { useEffect, useState } from 'react'
import { get } from '../../../src/api.js'
import { getLoginUser } from '../../../src/auth.js'
import { askedKey, cancelSubscription, clearRevokedPush, currentSubscription, device, dropPush, rememberDevice,
  saveSubscription, withDevice } from '../../../src/pushDevice.js'
import { useMobile } from '../shell/navigation.jsx'

function supported() {
  return /Android/i.test(navigator.userAgent) && navigator.serviceWorker && window.PushManager && window.Notification
}

function bytes(key) {
  return Uint8Array.from(atob(key.replaceAll('-', '+').replaceAll('_', '/')), c => c.charCodeAt(0))
}

async function register() {
  const registration = await navigator.serviceWorker.register('/m-sw.js', { scope: '/m/' })
  if (registration.active) return registration
  const worker = registration.installing || registration.waiting
  await new Promise((resolve, reject) => {
    function check() {
      if (worker.state === 'activated') resolve()
      if (worker.state === 'redundant') reject(new Error('알림을 준비하지 못했어요'))
    }
    worker.addEventListener('statechange', check)
    check()
  })
  return registration
}

async function subscribe(user, key, fresh) {
  if (getLoginUser()?.id !== user.id) return
  const old = device()
  if (!fresh && (old?.user !== user.id || old.dropping)) return
  let sub = await currentSubscription()
  const applicationServerKey = bytes(key)
  const actual = sub?.options?.applicationServerKey && new Uint8Array(sub.options.applicationServerKey)
  if (fresh || old?.publicKey !== key || (actual && !applicationServerKey.every((b, i) => actual[i] === b))) {
    await cancelSubscription(sub)
    if (fresh && old?.dropping) rememberDevice(null)
    sub = null
  }
  const registration = await register()
  const created = !sub
  if (!fresh && Notification.permission !== 'granted') {
    return clearRevokedPush(user.id, Notification.permission)
  }
  sub ??= await registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey })
  try {
    await saveSubscription(user, sub, key)
  } catch (e) {
    // 구독을 못 끊어도 기록은 지우고, 화면에는 처음 실패한 이유를 알려요
    if (created) await cancelSubscription(sub).catch(() => {})
    if (fresh) rememberDevice(null)
    throw e
  }
}

let keyRequest
function serverKey() {
  keyRequest ??= get('/api/push/key').then(data => data.publicKey).finally(() => { keyRequest = null })
  return keyRequest
}

export function refreshPush(user) {
  if (!navigator.serviceWorker || !window.PushManager) return
  withDevice(async () => {
    const old = device()
    if (!old) return cancelSubscription(await currentSubscription())
    if (old.dropping || old.user !== user.id) return
    if (!supported()) return
    if (Notification.permission !== 'granted') {
      return clearRevokedPush(user.id, Notification.permission)
    }
    const key = await serverKey()
    if (key) await subscribe(user, key, false)
  }).catch(() => {}) // 오프라인이면 다음에 열 때 다시 해요.
}

const blocked = '휴대폰 설정의 앱 알림에서 Orbit 을 허용해 주세요. Orbit 앱이 없으면 Chrome 을 허용하고, 크롬의 사이트 설정에서 이 사이트 알림도 허용해 주세요. 허용해도 그대로면 휴대폰을 껐다 켜 주세요.'

function wasAsked(key) {
  try { return !!localStorage.getItem(key) } catch { return true }
}

export default function Push({ card = false }) {
  const { user } = useMobile()
  const asked = askedKey(user.id)
  const [record, setRecord] = useState(device)
  const dropping = record?.user === user.id && !!record.dropping
  const on = record?.user === user.id && !dropping
  const [key, setKey] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [hidden, setHidden] = useState(() => wasAsked(asked))
  const [permission, setPermission] = useState(window.Notification?.permission)
  useEffect(() => {
    if (!supported()) return
    let got = false
    // 연결이 없어 서버 키를 못 받았으면 인터넷이 돌아올 때 다시 받아요.
    const loadKey = () => {
      if (!got) serverKey().then(value => {
        got = true
        setKey(value)
      }).catch(() => {})
    }
    loadKey()
    window.addEventListener('online', loadKey)
    const update = event => {
      if (event?.type === 'storage' && event.key && event.key !== 'orbit.push' && event.key !== asked) return
      setRecord(device())
      const seen = wasAsked(asked)
      if (!event || !seen) setHidden(seen)
      setPermission(Notification.permission)
    }
    window.addEventListener('orbit:push', update)
    window.addEventListener('storage', update)
    update()
    return () => {
      window.removeEventListener('online', loadKey)
      window.removeEventListener('orbit:push', update)
      window.removeEventListener('storage', update)
    }
  }, [asked])

  useEffect(() => {
    if (permission !== 'denied') setError(current => current === blocked ? '' : current)
  }, [permission])

  useEffect(() => {
    if (!card || !key || hidden || on || dropping || permission === 'denied') return
    function markSeen() {
      if (document.hidden) return
      try { localStorage.setItem(asked, '1') } catch { /* 이번에만 안내해요 */ }
    }
    markSeen()
    document.addEventListener('visibilitychange', markSeen)
    return () => document.removeEventListener('visibilitychange', markSeen)
  }, [asked, card, hidden, key, on, dropping, permission])

  function dismiss() {
    try { localStorage.setItem(asked, '1') } catch { /* 이번에만 숨겨요 */ }
    setHidden(true)
  }

  async function toggle() {
    setBusy(true)
    setError('')
    try {
      if (on) {
        await dropPush(user.token, { ask: false })
      } else {
        const answer = Notification.permission === 'denied' ? 'denied' : await Notification.requestPermission()
        if (answer !== 'granted') {
          // 허용도 차단도 안 하고 창을 닫았으면(default) 막힌 게 아니에요. 다시 누르면 또 물어봐요
          setError(answer === 'denied' ? blocked : '알림을 켜려면 휴대폰이 물어볼 때 허용을 눌러 주세요.')
          return
        }
        await withDevice(() => subscribe(user, key, true))
        dismiss()
      }
    } catch (e) {
      setError(e.name === 'NotAllowedError' ? blocked : '알림을 켜지 못했어요. 크롬에서 다시 시도해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  if (!supported() || (!key && !on && !dropping) || (card && (hidden || on || dropping || !key || (permission === 'denied' && !error)))) return null
  const message = dropping ? '알림을 끊는 중이에요. 연결되면 다시 열어 주세요.'
    : error || (Notification.permission === 'denied' && blocked)
  return <section className={card ? 'm-card' : undefined}>
    {card ? <>
      <h2>알림을 켤까요?</h2>
      <div className="m-pair">
        <button disabled={busy} onClick={toggle}>켜기</button>
        <button disabled={busy} className="secondary" onClick={dismiss}>나중에</button>
      </div>
    </> : <button className="m-plain m-row" role="switch"
      aria-checked={on} disabled={busy || dropping} onClick={toggle}>
      <span className="m-grow">이 휴대폰에서 알림 받기</span>
      <span className={on ? 'switch on' : 'switch'} aria-hidden="true"><span className="switch-knob" /></span>
    </button>}
    {message && <p role="status">{message}</p>}
  </section>
}
