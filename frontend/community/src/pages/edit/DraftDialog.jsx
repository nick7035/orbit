import { useEffect, useRef } from 'react'
import '../detail/detail.css'
import './DraftDialog.css'

/**
 * 하나를 골라 달라고 묻는 창 (임시 저장, 투표 바꾸기 등). 보여 줄 때만 그려요.
 *   buttons: [{ label, onClick, primary? }]  왼쪽부터 놓여요. 누르면 부르는 쪽이 창을 치워요
 *   onEscape: Esc 를 눌렀을 때. 없으면 Esc 로 닫히지 않아요 (꼭 하나를 골라야 하는 창)
 *   error: 고른 일이 실패한 이유. 창 안에 보여요
 */
export default function DraftDialog({ title, message, buttons, onEscape, error }) {
  const dialog = useRef(null)

  useEffect(() => {
    const el = dialog.current
    if (!el.open) el.showModal()
  }, [])

  return (
    <dialog
      ref={dialog}
      className="cm-report cm-draft-ask"
      aria-labelledby="cm-draft-ask-title"
      aria-describedby="cm-draft-ask-text"
      onCancel={(e) => {
        e.preventDefault()
        onEscape?.()
      }}
      // 크롬은 Esc 를 두 번 누르면 묻지 않고 닫아요. 답을 안 했으니 다시 열어요 (안 그러면 답을 기다리며 자동 저장이 멈춰요)
      onClose={() => (onEscape ? onEscape() : dialog.current?.showModal())}
    >
      <h2 id="cm-draft-ask-title">{title}</h2>
      <p id="cm-draft-ask-text">{message}</p>
      {error && <p className="cm-report-error" role="alert">{error}</p>}
      <div className="cm-report-buttons">
        {buttons.map(({ label, onClick, primary }) => (
          <button key={label} type="button" className={`btn ${primary ? 'btn-primary' : 'btn-secondary'}`} autoFocus={primary} onClick={onClick}>
            {label}
          </button>
        ))}
      </div>
    </dialog>
  )
}
