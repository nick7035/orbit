import { useState } from 'react'
import { createPortal } from 'react-dom'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import './meeting-share.css'

const SKIP_KEY = 'orbit.meeting.shareCoachSkip'

/** 데스크톱 앱은 자체 화면 선택 창이 있어서 웹 안내를 건너뛰어요 */
export function isDesktopApp() {
  return document.documentElement.dataset.desktop === 'true'
}

/** 웹: 브라우저 선택 창을 띄우기 전에 안내를 보여 줄지 ("다음부터 바로 열기"를 고르면 건너뛰어요) */
export function shouldShowShareCoach() {
  if (isDesktopApp()) return false
  try {
    return localStorage.getItem(SKIP_KEY) !== '1'
  } catch {
    return true
  }
}

/** 웹: 브라우저의 공유 선택 창이 뜨기 전에 무엇을 고르면 되는지 알려 줘요. "선택 창 열기"를 누르면 바로 브라우저 창이 떠요 */
export function ShareCoach({ onClose, onStart }) {
  const [skip, setSkip] = useState(false)
  const start = () => {
    if (skip) {
      try { localStorage.setItem(SKIP_KEY, '1') } catch { /* 저장이 막힌 브라우저 */ }
    }
    onStart() // 누른 그 순간에 불러야 브라우저가 선택 창을 열어 줘요
  }
  return createPortal(
    <Modal title="공유할 화면을 골라 주세요" onClose={onClose} width={460}
      footer={<>
        <label className="mt-coach-skip">
          <input type="checkbox" checked={skip} onChange={(e) => setSkip(e.target.checked)} />
          다음부터 바로 열기
        </label>
        <button type="button" className="btn" onClick={onClose}>취소</button>
        <button type="button" className="btn btn-primary" onClick={start}><Icon name="screen" size={16} /> 선택 창 열기</button>
      </>}>
      <p className="mt-coach-desc">브라우저가 선택 창을 띄워요. 고른 화면만 회의 참여자에게 보여요.</p>
      <ul className="mt-coach-kinds">
        <li><b>탭</b><span>브라우저 탭 하나만</span></li>
        <li><b>창</b><span>앱 창 하나만</span></li>
        <li><b>전체 화면</b><span>모니터 전체</span></li>
      </ul>
      <p className="mt-coach-tip">알림·메신저가 보이지 않게 하려면 전체 화면보다 <b>창</b>이나 <b>탭</b>을 골라 주세요.</p>
    </Modal>,
    document.body,
  )
}

/** 내가 공유 중일 때 무대 위에 떠 있는 표시 + 공유 중지 */
export function SharingBar({ onStop }) {
  return (
    <div className="mt-sharing-bar" role="status">
      <span className="mt-sharing-dot" aria-hidden="true" />
      내 화면을 공유하고 있어요
      <button type="button" className="mt-sharing-stop" onClick={onStop}>공유 중지</button>
    </div>
  )
}
