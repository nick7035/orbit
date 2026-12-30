import { useEffect, useId, useRef, useState } from 'react'
import Icon from './Icon.jsx'

const FOCUSABLE = 'a[href], button:not(:disabled), input:not(:disabled):not([type="hidden"]), select:not(:disabled), '
  + 'textarea:not(:disabled), [tabindex]:not([tabindex="-1"])'

/**
 * 공통 모달. 바깥을 누르거나 Esc 를 누르면 닫히고, 열릴 때 안쪽 첫 입력칸에 포커스가 가요.
 * 열려 있는 동안 Tab 은 모달 안에서만 돌아요.
 *   <Modal title="정말 내보낼까요?" onClose={close}> ...내용·버튼... </Modal>
 *   <Modal title="투표 만들기" onClose={close} footer={<button>만들기</button>} wide />
 *   width 로 너비를 직접 정할 수도 있어요 (예: width={640})
 *   dirty: 적던 내용이 있을 때 true. 바깥을 누르거나 Esc·X 로 닫으려 하면 한 번 물어봐요 (취소 버튼은 그대로 닫혀요)
 *   before·after: 창 바깥 양옆에 둘 것 (예: 미리보기의 이전·다음 화살표). 눌러도 창이 닫히지 않아요
 */
export default function Modal({ title, onClose, children, footer, wide, width, before, after, dirty = false }) {
  const [leaving, setLeaving] = useState(false) // "그만둘까요?" 를 묻는 중
  const ref = useRef(null)
  const backTo = useRef(null)
  const titleId = useId()
  // 호출하는 쪽이 매번 새 함수를 넘겨도 아래 포커스 효과가 다시 돌지 않게 담아 둬요 (입력 중 포커스가 튀지 않게)
  const closeRef = useRef(onClose)
  const tryClose = () => {
    if (!dirty) {
      onClose()
      return
    }
    if (!leaving) backTo.current = document.activeElement
    setLeaving(true)
  }
  const stay = () => {
    setLeaving(false)
    // 적던 칸으로 돌아가요
    if (ref.current?.contains(backTo.current)) backTo.current.focus()
  }
  useEffect(() => {
    closeRef.current = leaving ? stay : tryClose
  })

  useEffect(() => {
    const prev = document.activeElement
    const first = ref.current?.querySelector(
      'input:not(:disabled), textarea:not(:disabled), select:not(:disabled), button:not([data-close]):not(:disabled)')
    ;(first ?? ref.current?.querySelector('[data-close]'))?.focus()
    const trapTab = (e) => {
      // 모달이 겹쳐 있으면 맨 위 것만
      const modals = document.querySelectorAll('.modal')
      if (modals[modals.length - 1] !== ref.current) return
      const items = [...ref.current.querySelectorAll(FOCUSABLE)].filter((el) => el.getClientRects().length > 0)
      if (!items.length) return
      const edge = e.shiftKey ? items[0] : items[items.length - 1]
      if (document.activeElement === edge || !ref.current.contains(document.activeElement)) {
        e.preventDefault()
        ;(e.shiftKey ? items[items.length - 1] : items[0]).focus()
      }
    }
    const onKey = (e) => {
      if (e.key === 'Escape') {
        // 창이 겹쳐 있으면 맨 위 창만 닫아요 (한 번에 다 닫히지 않게)
        const modals = document.querySelectorAll('.modal')
        if (modals.length && modals[modals.length - 1] !== ref.current) return
        closeRef.current()
      } else if (e.key === 'Tab') trapTab(e)
    }
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('keydown', onKey)
      prev?.focus?.()
    }
  }, [])

  return (
    <div className="modal-backdrop" onMouseDown={(e) => {
      if (e.target !== e.currentTarget || e.detail >= 2) return
      if (dirty) e.preventDefault() // 묻는 단추로 간 포커스를 바깥 클릭이 다시 빼앗지 않게
      tryClose()
    }}>
      {before}
      <div className="modal" role="dialog" aria-modal="true" aria-labelledby={titleId} ref={ref}
        style={width ? { width: `min(${width}px, 100%)` } : wide ? { width: 'min(960px, 100%)' } : undefined}>
        <div className="modal-head">
          <h2 id={titleId}>{title}</h2>
          <button type="button" className="icon-btn" aria-label="닫기" data-close onClick={tryClose}>
            <Icon name="close" />
          </button>
        </div>
        <div className="modal-body">{children}</div>
        {leaving ? (
          <div key="leave" className="modal-foot" role="alertdialog" aria-label="닫기 확인">
            <span className="modal-leave">적던 내용이 사라져요. 닫을까요?</span>
            <button type="button" className="btn btn-secondary" autoFocus onClick={stay}>계속 쓰기</button>
            <button type="button" className="btn btn-danger-solid" onClick={onClose}>닫기</button>
          </div>
        ) : footer && <div className="modal-foot">{footer}</div>}
      </div>
      {after}
    </div>
  )
}
