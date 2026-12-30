import { useState } from 'react'
import Modal from '../../components/Modal.jsx'

/** 같은 이름이 있을 때 "보고서 (1).pdf" 처럼 비어 있는 이름을 찾아요 */
export function uniqueName(name, taken) {
  const dot = name.lastIndexOf('.')
  const base = dot > 0 ? name.slice(0, dot) : name
  const ext = dot > 0 ? name.slice(dot) : ''
  for (let i = 1; i < 1000; i++) {
    const next = `${base} (${i})${ext}`
    if (!taken.has(next)) return next
  }
  return `${base} (${Date.now()})${ext}`
}

/**
 * 같은 이름의 파일이 있을 때 묻는 창.
 *   올리기(기본): 새 버전으로 올리기 · 이름 바꿔서 올리기 · 건너뛰기
 *   옮기기(ask.move = true): 이름 바꿔서 옮기기 · 건너뛰기 (다른 파일을 덮어쓰지는 않아요)
 *   복원(ask.restore = true): 이름 바꿔서 복원 · 복원하지 않기 (옮기기와 같은 모양)
 */
export default function DupDialog({ ask, onDone }) {
  const moving = !!ask.move || !!ask.restore
  const verb = ask.restore ? '복원' : '옮기'
  const verbDo = ask.restore ? '복원' : '옮기기'
  const [mode, setMode] = useState(moving ? 'rename' : 'version')
  const [name, setName] = useState(ask.suggest)
  const [all, setAll] = useState(false)
  const nextVer = (ask.existing?.versionNo ?? 1) + 1
  const trimmed = name.trim()
  const nameError = mode !== 'rename' ? '' : !trimmed ? '이름을 입력해 주세요.' : ask.taken.has(trimmed) ? '이미 있는 이름이에요.' : ''
  const submit = () => {
    if (nameError) return
    onDone({ action: mode, name: trimmed, all })
  }
  const nameInput = (
    <input className="dup-name" value={name} maxLength={120} onFocus={() => setMode('rename')} onChange={(e) => setName(e.target.value)}
      onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) { e.preventDefault(); submit() } }} aria-label="새 파일 이름" aria-invalid={!!nameError} />
  )
  return (
    <Modal title={moving ? `${ask.restore ? '복원할' : '옮길'} 곳에 같은 이름의 파일이 있어요` : '같은 이름의 파일이 있어요'} onClose={() => onDone({ action: 'cancel' })} width={460}
      footer={<>
        <button type="button" className="btn btn-ghost" onClick={() => onDone({ action: 'skip', all })}>
          {ask.restore ? '이 파일은 복원하지 않기' : moving ? '이 파일은 그대로 두기' : '건너뛰기'}
        </button>
        <button type="button" className="btn btn-primary" disabled={!!nameError} onClick={submit}>
          {mode === 'version' ? `v${nextVer}로 올리기` : moving ? `이름 바꿔서 ${verbDo}` : '이름 바꿔서 올리기'}
        </button>
      </>}>
      {moving ? (
        <>
          <p className="confirm-text"><b>{ask.file.name}</b> 파일이 이미 <b>{ask.where}</b>에 있어요.<br />아래 이름으로 바꿔서 {ask.restore ? '복원할게요' : `${verb}길게요`}.</p>
          <div className="dup-rename">
            {nameInput}
            {nameError && <small className="bad">{nameError}</small>}
          </div>
        </>
      ) : (
        <>
          <p className="confirm-text"><b>{ask.file.name}</b> 파일이 이미 이 폴더에 있어요.<br />어떻게 올릴까요?</p>
          <div className="dup-choices" role="radiogroup" aria-label="올리는 방법">
            <label className={`dup-choice${mode === 'version' ? ' is-on' : ''}`}>
              <input type="radio" name="dup-mode" checked={mode === 'version'} onChange={() => setMode('version')} />
              <span><b>덮어쓰기 (새 버전 v{nextVer})</b><small>이전 내용은 버전 기록에 남아서 언제든 다시 볼 수 있어요.</small></span>
            </label>
            <label className={`dup-choice${mode === 'rename' ? ' is-on' : ''}`}>
              <input type="radio" name="dup-mode" checked={mode === 'rename'} onChange={() => setMode('rename')} />
              <span>
                <b>이름을 바꿔서 따로 올리기</b>
                {nameInput}
                {nameError && <small className="bad">{nameError}</small>}
              </span>
            </label>
          </div>
        </>
      )}
      {ask.many && (
        <label className="hd-check dup-all">
          <input type="checkbox" checked={all} onChange={(e) => setAll(e.target.checked)} />
          {moving ? ' 이름이 겹치는 다른 파일도 같게 하기 (이름은 알아서 붙여요)' : ' 이름이 겹치는 다른 파일에도 같게 하기'}
        </label>
      )}
    </Modal>
  )
}
