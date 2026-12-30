import { useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import Icon from '../../components/Icon.jsx'
import { useUnsaved } from '../../unsaved.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'

/**
 * 체크리스트 (하위 할 일). 담당자와 팀장·관리자가 만들고 체크하고 지워요. 다른 팀원은 보기만 해요.
 * 바뀌면 onChanged 로 보드의 "2/5" 표시를 다시 불러와요
 */
export default function TaskChecklist({ teamId, taskId, canEdit, onChanged }) {
  const [items, setItems] = useState(null)
  const [title, setTitle] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState('') // 처음 받기 실패
  const [again, setAgain] = useState(0)
  useUnsaved(!!title.trim())
  const base = `/api/teams/${teamId}/tasks/${taskId}/checklist`

  useEffect(() => {
    let cancelled = false
    setFailed('')
    api(base).then((list) => { if (!cancelled) setItems(list) }).catch((e) => { if (!cancelled) setFailed(e.message) })
    return () => { cancelled = true }
  }, [base, again])

  // Enter 를 빠르게 여러 번 눌러도 한 번만 (busy 상태는 다음 그리기 전까지 안 바뀌어요)
  const lock = useRef(false)
  const run = async (request) => {
    if (lock.current) return false
    lock.current = true
    setBusy(true)
    setError('')
    try {
      setItems(await request())
      onChanged?.()
      return true
    } catch (e) {
      setError(e.message)
      return false
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  const add = async (e) => {
    e.preventDefault()
    if (!title.trim()) return
    if (await run(() => api(base, { method: 'POST', body: JSON.stringify({ title: title.trim() }) }))) setTitle('')
  }
  const toggle = (item) =>
    run(() => api(`${base}/${item.id}`, { method: 'PATCH', body: JSON.stringify({ done: !item.done }) }))
  const remove = (item) => run(() => api(`${base}/${item.id}`, { method: 'DELETE' }))

  if (!items && failed) {
    return (
      <section className="tdp-section">
        <p className="hint bad" role="alert">
          체크리스트를 불러오지 못했어요. {failed}{' '}
          <button type="button" className="link-button" onClick={() => setAgain((n) => n + 1)}>다시 시도</button>
        </p>
      </section>
    )
  }
  if (!items) return null
  const done = items.filter((i) => i.done).length
  if (!items.length && !canEdit) return null

  return (
    <section className="tdp-section">
      <div className="tdp-section-head">
        <h3>체크리스트</h3>
        {items.length > 0 && <span className="muted small num">{done} / {items.length}</span>}
      </div>
      {items.length > 0 && (
        <div className="tb-prog tdp-check-prog"><span className="is-accent" style={{ width: `${(done / items.length) * 100}%` }} /></div>
      )}
      <ul className="tdp-checklist">
        {items.map((item) => (
          <li key={item.id} className={item.done ? 'is-done' : ''}
            ref={menuScope(() => (canEdit ? {
              title: item.title,
              items: [
                { key: 'ck-done', label: item.done ? '체크 풀기' : '체크하기', icon: 'checkCircle', disabled: busy, onSelect: () => toggle(item) },
                { key: 'ck-del', label: '항목 삭제', icon: 'trash', danger: true, disabled: busy, onSelect: () => remove(item) },
              ],
            } : null))}>
            <label>
              <input type="checkbox" checked={item.done} disabled={!canEdit || busy} onChange={() => toggle(item)} />
              <span>{item.title}</span>
            </label>
            {item.done && item.doneByName && <span className="muted small">{item.doneByName}</span>}
            {canEdit && (
              <button type="button" className="icon-btn" aria-label={`${item.title} 삭제`} disabled={busy} onClick={() => remove(item)}>
                <Icon name="close" size={12} />
              </button>
            )}
          </li>
        ))}
      </ul>
      {canEdit && (
        <form className="tdp-check-add" onSubmit={add}>
          <label className="sr-only" htmlFor="checklist-new">체크리스트 항목 추가</label>
          <input
            id="checklist-new"
            value={title}
            maxLength={200}
            onChange={(e) => setTitle(e.target.value)}
            placeholder="항목 추가 후 Enter"
          />
        </form>
      )}
      {error && <p className="hint bad">{error}</p>}
    </section>
  )
}
