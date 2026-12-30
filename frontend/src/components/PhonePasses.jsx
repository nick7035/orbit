import { useCallback, useEffect, useRef, useState } from 'react'
import { formatFull } from '../format.js'
import { dayLabel, loadPhones, removePhone } from '../phonePass.js'
import './phone-passes.css'

/** 등록 상태와 목록. data 가 없고 failed 면 불러오지 못한 거예요 (0대가 아니에요) */
export function usePhonePasses() {
  const [state, setState] = useState({})
  const seq = useRef(0)
  const reload = useCallback(() => {
    const n = ++seq.current
    loadPhones().then(data => { if (n === seq.current) setState({ data }) })
      .catch(() => { if (n === seq.current) setState({ failed: true }) })
  }, [])
  useEffect(() => {
    reload()
    window.addEventListener('orbit:phone-pass', reload)
    return () => {
      seq.current++
      window.removeEventListener('orbit:phone-pass', reload)
    }
  }, [reload])
  return { ...state, reload }
}

/** 휴대폰 끊기. 지금 쓰는 휴대폰을 밖에서 끊으면 먼저 묻고, 끊은 뒤 막힌 화면이 보이게 다시 불러와요 */
export async function cutPhone(phone, confirm) {
  // 화면을 연 뒤 와이파이와 데이터를 오갔을 수 있어서, 누른 순간의 gate 를 다시 읽어요
  const here = phone.current && (await loadPhones()).gate === 'pass'
  if (here && !await confirm({
    title: '이 휴대폰을 끊을까요?',
    description: '끄면 지금 바로 닫혀요. 다시 켜려면 허용된 와이파이가 필요해요.',
    confirmText: '끄기',
  })) return
  await removePhone(phone)
  if (here) window.location.reload()
}

export function PhoneList({ phones, confirm }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function cut(phone) {
    setBusy(true)
    setError('')
    try {
      await cutPhone(phone, confirm)
    } catch (e) {
      setError(e.message)
    } finally {
      setBusy(false)
    }
  }
  return <>
    <ul className="phone-passes">
      {phones.map(phone => <li key={phone.id}>
        <div>
          <strong>{phone.name}{phone.current && ' (이 휴대폰)'}</strong>
          <small>{dayLabel(phone.createdAt)} 등록 · 마지막으로 연 때 {formatFull(phone.lastSeenAt)}</small>
        </div>
        <button type="button" className="secondary" disabled={busy} aria-label={phone.name + ' 끊기'}
          onClick={() => cut(phone)}>끊기</button>
      </li>)}
    </ul>
    {error && <p className="bad" role="alert">{error}</p>}
  </>
}
