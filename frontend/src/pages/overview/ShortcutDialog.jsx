import { useState } from 'react'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'

/**
 * 바로가기 위젯에 넣을 화면 고르기: 넣기 · 빼기 · 순서 바꾸기.
 * selected: 지금 보이는 항목 키 (순서대로), saved: 저장돼 있던 값 (팀에서 꺼 둔 메뉴를 잃지 않으려고)
 * onSave(keys) — keys 가 undefined 면 기본값(팀 메뉴 전부)
 */
export default function ShortcutDialog({ catalog, selected, saved, onSave, onClose }) {
  const [keys, setKeys] = useState(selected)
  const chosen = keys.map((key) => catalog.find((m) => m.key === key)).filter(Boolean)
  const rest = catalog.filter((m) => !keys.includes(m.key))

  const move = (i, to) => {
    const next = [...keys]
    ;[next[i], next[to]] = [next[to], next[i]]
    setKeys(next)
  }
  const save = () => {
    // 바꾼 게 없으면 저장하지 않아요 (꺼 둔 팀 버튼이 켜지거나, 기본값이 지금 목록으로 굳지 않게)
    if (keys.length === selected.length && keys.every((key, i) => key === selected[i])) {
      onClose()
      return
    }
    const hidden = (saved ?? []).filter((key) => !catalog.some((m) => m.key === key))
    onSave([...keys, ...hidden])
  }

  return (
    <Modal title="바로가기 항목 편집" onClose={onClose} width={460}
      footer={<>
        <button type="button" className="btn btn-ghost hd-sc-reset" onClick={() => onSave(undefined)}>기본값으로</button>
        <button type="button" className="btn btn-secondary" onClick={onClose}>취소</button>
        <button type="button" className="btn btn-primary" onClick={save}>저장</button>
      </>}>
      <h3 className="hd-sc-title">위젯에 보이는 항목 <span className="muted num">{chosen.length}</span></h3>
      {chosen.length === 0 ? <p className="muted small">아래에서 넣을 항목을 골라 주세요.</p> : (
        <ul className="hd-sc-list">
          {chosen.map((m, i) => (
            <li key={m.key}>
              <Icon name={m.icon} size={15} />
              <span>{m.label}</span>
              <button type="button" className="icon-btn" aria-label={`${m.label} 위로`} disabled={i === 0} onClick={() => move(i, i - 1)}><Icon name="arrowUp" size={14} /></button>
              <button type="button" className="icon-btn" aria-label={`${m.label} 아래로`} disabled={i === chosen.length - 1} onClick={() => move(i, i + 1)}><Icon name="arrowDown" size={14} /></button>
              <button type="button" className="icon-btn" aria-label={`${m.label} 빼기`} onClick={() => setKeys(keys.filter((k) => k !== m.key))}><Icon name="close" size={14} /></button>
            </li>
          ))}
        </ul>
      )}
      <h3 className="hd-sc-title">넣을 수 있는 항목</h3>
      {rest.length === 0 ? <p className="muted small">모두 넣었어요.</p> : (
        <div className="hd-sc-add">
          {rest.map((m) => (
            <button key={m.key} type="button" className="btn btn-secondary btn-sm" aria-label={`${m.label} 넣기`} onClick={() => setKeys([...keys, m.key])}>
              <Icon name="plus" size={13} /> <Icon name={m.icon} size={14} /> {m.label}
            </button>
          ))}
        </div>
      )}
      <p className="muted small hd-sc-hint">바깥 주소(학교 포털 등)는 위젯의 + 버튼으로 넣어요.</p>
    </Modal>
  )
}
