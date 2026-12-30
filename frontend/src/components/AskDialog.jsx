import { useCallback, useEffect, useId, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { createRoot } from 'react-dom/client'
import Modal from './Modal.jsx'
import './ask-dialog.css'

/**
 * 브라우저 기본 prompt()/confirm()/alert() 대신 쓰는 입력·확인 창. 모양은 공통 Modal (일정 고치기 창) 과 같아요.
 *
 * 컴포넌트 안에서:
 *   const dialog = useAsk()
 *   const name = await dialog.ask({ title: '새 채팅방', label: '채팅방 이름', confirmText: '만들기' })  // 취소하면 null
 *   const typed = await dialog.ask({ title: '지울까요?', match: '팀 이름', danger: true })         // match 를 똑같이 적어야 확인할 수 있어요
 *   const ok = await dialog.confirm({ title: '지울까요?', description: '…', danger: true })           // true / false
 *   return <>{dialog.node} …</>
 *
 * 어디서든 (node 를 그리지 않아도 돼요):
 *   if (!(await askConfirm({ title: '일정 지우기', description: '…', danger: true }))) return
 *   await showAlert({ title: '알림', description: '…' })
 *   await showCopy({ title: '주소 복사', description: '…', value: url })
 */
export function useAsk() {
  const [req, setReq] = useState(null)
  const current = useRef(null) // 지금 떠 있는 요청 (새 요청이 오면 앞 요청은 취소로 끝내요)
  const seq = useRef(0)

  const open = useCallback((opts, kind, cancelValue) => new Promise((resolve) => {
    current.current?.resolve(current.current.cancelValue)
    const next = { ...opts, kind, resolve, cancelValue, id: ++seq.current }
    current.current = next
    setReq(next)
  }), [])
  const ask = useCallback((opts) => open(opts, 'input', null), [open])
  const confirm = useCallback((opts) => open(opts, 'confirm', false), [open])

  const done = useCallback((value) => {
    const cur = current.current
    current.current = null
    cur?.resolve(value)
    setReq(null)
  }, [])

  // 창마다 key 를 달아 앞 창의 입력값이 다음 창에 남지 않게 해요
  const node = req ? createPortal(<AskDialog key={req.id} req={req} onDone={done} />, document.body) : null
  const cancel = useCallback(() => done(current.current?.cancelValue), [done])
  return { ask, confirm, node, cancel }
}

/** 화면 바깥에 창 하나를 띄우고, 닫히면 치워요. 뒤로 가기로 화면을 벗어나면 취소로 닫혀요 */
function openDialog(req) {
  return new Promise((resolve) => {
    const host = document.createElement('div')
    document.body.appendChild(host)
    const root = createRoot(host)
    let closed = false
    const done = (value) => {
      if (closed) return
      closed = true
      window.removeEventListener('popstate', leave)
      // 창 안의 클릭 처리가 끝난 뒤에 치워요
      setTimeout(() => {
        root.unmount()
        host.remove()
        resolve(value)
      })
    }
    const leave = () => done(false)
    window.addEventListener('popstate', leave)
    root.render(<AskDialog req={req} onDone={done} />)
  })
}

export const askConfirm = (opts) => openDialog({ ...opts, kind: 'confirm' })
export const showAlert = (opts) => openDialog({ ...opts, kind: 'alert' })
export const showCopy = (opts) => openDialog({ ...opts, kind: 'copy' })

function AskDialog({ req, onDone }) {
  const isInput = req.kind === 'input'
  const isCopy = req.kind === 'copy'
  const [value, setValue] = useState(req.defaultValue ?? '')
  const inputRef = useRef(null)
  const okRef = useRef(null)
  const formId = useId()
  const max = req.maxLength ?? 60
  const trimmed = value.trim()
  const unchanged = req.defaultValue != null && trimmed === req.defaultValue.trim()
  // match: 이 글자를 똑같이 적어야 확인할 수 있어요 (되돌릴 수 없는 삭제)
  const problem = isInput && req.validate?.(trimmed)
  const disabled = isInput && (!!problem || !trimmed || trimmed.length > max || (req.match != null && trimmed !== req.match.trim()))
  const single = req.kind === 'alert' || isCopy // 확인할 것만 있어서 버튼이 하나

  const cancel = useCallback(() => onDone(isInput ? null : false), [onDone, isInput])
  const submit = () => {
    if (disabled) return
    if (!isInput) return onDone(true)
    onDone(unchanged ? null : trimmed)
  }

  // Modal 이 첫 포커스를 잡은 뒤에 원하는 곳으로 옮겨요 (닫힐 때 원래 자리로 돌리는 것도 Modal 이 해요)
  useEffect(() => {
    const el = isInput || isCopy ? inputRef.current : okRef.current
    el?.focus()
    if (isCopy) el?.select()
    if (isInput && req.defaultValue) {
      // 확장자가 있는 파일 이름이면 이름 부분만 골라 둬요
      const dot = req.selectBase ? req.defaultValue.lastIndexOf('.') : -1
      el?.setSelectionRange(0, dot > 0 ? dot : req.defaultValue.length)
    }
    // Esc 는 맨 위의 이 창만 닫아요 (뒤에 열린 일정 창 등은 그대로)
    const onKey = (e) => {
      if (e.key !== 'Escape') return
      e.preventDefault()
      e.stopImmediatePropagation()
      cancel()
    }
    window.addEventListener('keydown', onKey, true)
    return () => window.removeEventListener('keydown', onKey, true)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const okClass = `btn ${req.danger ? 'btn-danger-solid' : 'btn-primary'}`

  return (
    <div className="ask-layer">
      <Modal
        title={req.title}
        onClose={cancel}
        width={440}
        footer={(
          <>
            {!single && <button type="button" className="btn btn-secondary" onClick={cancel}>{req.cancelText ?? '취소'}</button>}
            {isInput
              ? <button ref={okRef} type="submit" form={formId} className={okClass} disabled={disabled}>{req.confirmText ?? '확인'}</button>
              : <button ref={okRef} type="button" className={okClass} onClick={submit}>{req.confirmText ?? '확인'}</button>}
          </>
        )}
      >
        {req.description && <p className="ask-desc">{req.description}</p>}

        {isCopy && <input ref={inputRef} readOnly value={req.value} aria-label={req.title} onFocus={(e) => e.target.select()} />}

        {isInput && (
          <form id={formId} onSubmit={(e) => { e.preventDefault(); e.stopPropagation(); submit() }}>
            <label className="ask-field">
              <span className="ask-label">
                {req.label ?? '이름'}
                <span className={`ask-count num${trimmed.length > max ? ' is-over' : ''}`}>{trimmed.length}/{max}</span>
              </span>
              <input
                ref={inputRef}
                className="ask-input"
                value={value}
                placeholder={req.placeholder}
                maxLength={max + 20}
                autoComplete="off"
                spellCheck={false}
                onChange={(e) => setValue(e.target.value)}
              />
              {problem && <small className="bad" role="alert">{problem}</small>}
              {req.hint && <small className="ask-hint">{req.hint}</small>}
            </label>
          </form>
        )}
      </Modal>
    </div>
  )
}
