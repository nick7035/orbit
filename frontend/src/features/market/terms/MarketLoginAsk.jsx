import { useSyncExternalStore } from 'react'
import Modal from '../../../components/Modal.jsx'
import './terms.css'

/**
 * 마켓에서 로그인 버튼을 누르면 먼저 "오르빗 계정이 있으십니까?" 를 물어요.
 *   askMarketLogin('/market/sell')  → 창을 띄워요. 로그인·가입을 마치면 그 주소로 돌아와요
 * 창은 MarketApp 이 한 번만 그려요 (<MarketLoginAsk />).
 */
let target = null
const listeners = new Set()
const set = (to) => {
  target = to
  listeners.forEach((fn) => fn())
}
const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

export function askMarketLogin(redirect) {
  set(redirect)
}

export default function MarketLoginAsk() {
  const redirect = useSyncExternalStore(subscribe, () => target)
  if (!redirect) return null
  // 로그인 화면은 Orbit 쪽에 있어서 주소를 통째로 옮겨요
  const go = (path) => () => {
    set(null)
    window.location.assign(`${path}?redirect=${encodeURIComponent(redirect)}`)
  }
  return (
    <Modal title="혹시 오르빗 계정이 있으십니까?" onClose={() => set(null)} width={440}>
      <p className="muted">오르빗 계정 하나로 협업 공간과 마켓을 함께 쓸 수 있어요.</p>
      <div className="mterm-ask">
        <button type="button" className="btn btn-primary" onClick={go('/login')}>예, 있습니다.</button>
        <button type="button" className="btn btn-surface" onClick={go('/signup')}>아니요, 없습니다.</button>
      </div>
    </Modal>
  )
}
