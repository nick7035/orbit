import { createContext, useContext } from 'react'
import { valueAt } from './form.js'
import MdFileButton from './MdFileButton.jsx'
import { tidyUrl } from '../../../../src/lib/webUrl.js'

/** { form, change(field, value), notesOf(field), backToSummary(ai) } — RecipeForm 이 넣어 줘요 */
export const FormContext = createContext(null)

/** 칸의 id. 잘못된 곳을 눌렀을 때 이 id 로 찾아가요 */
export const idOf = (field) => `cm-edit-${field}`

const noteId = (field, i) => `${idOf(field)}-notes${i ? `-${i}` : ''}`
export const noteIds = (field, notes) => notes.map((_, i) => noteId(field, i)).join(' ')

/** 칸 아래의 안내. 막는 것(bad)과 알려만 주는 것(warn) */
export function Notes({ field }) {
  const { notesOf, backToSummary } = useContext(FormContext)
  const notes = notesOf(field)
  if (notes.length === 0) return null
  const highlight = notes.every((n) => n.level === 'WARN') && notes.some((n) => !n.confirmed)
  return (
    <ul className="cm-edit-notes" data-highlight={highlight || undefined}>
      {notes.map((n, i) => (
        <li key={i} className={n.level === 'WARN' ? 'is-warn' : 'is-bad'}>
          <span id={noteId(field, i)}>
            {n.ai && <strong className="cm-edit-ai-label">AI</strong>}
            {n.line ? `${n.line}번째 줄: ` : ''}{n.ai && `“${n.quote}” `}{n.message}
          </span>
          {n.level === 'WARN' && (
            <button type="button" onClick={() => backToSummary(n.ai)}>확인할 곳 목록으로</button>
          )}
        </li>
      ))}
    </ul>
  )
}

/** 이름표 + 입력 칸 + 안내. rows 를 주면 여러 줄, options 를 주면 고르는 칸, file 이면 md 파일 불러오기 */
export default function Field({ field, label, required, hint, max, rows, options, mono, wide = true, hideLabel, file, ...rest }) {
  const { form, change, notesOf } = useContext(FormContext)
  const id = idOf(field)
  const value = valueAt(form, field)
  const notes = notesOf(field)
  const described = [hint && `${id}-hint`, noteIds(field, notes)].filter(Boolean).join(' ') || undefined
  const props = {
    id,
    value,
    onChange: (e) => change(field, e.target.value),
    ...(rest.type === 'url' && tidyUrl(value, (v) => change(field, v))),
    'aria-required': required || undefined,
    'aria-invalid': notes.some((n) => n.level !== 'WARN') || undefined,
    'aria-describedby': described,
    ...rest,
  }

  return (
    <div className={wide ? 'cm-edit-field' : 'cm-edit-field is-half'}>
      <div className="cm-edit-label">
        <label htmlFor={id} className={hideLabel ? 'sr-only' : undefined}>{label}{required && <span className="cm-edit-required"> 필수</span>}</label>
        {file && <MdFileButton field={field} max={max} label={label} />}
        {/* 거의 다 찼을 때만 글자 수를 보여요 */}
        {max && value.length > max * 0.8 && (
          <span className={value.length > max ? 'cm-edit-count is-over' : 'cm-edit-count'}>
            {value.length.toLocaleString()} / {max.toLocaleString()}
          </span>
        )}
      </div>
      {hint && <p className="cm-edit-hint" id={`${id}-hint`}>{hint}</p>}
      {options ? (
        <select {...props}>{options.map(([key, name]) => <option key={key} value={key}>{name}</option>)}</select>
      ) : rows ? (
        <textarea {...props} rows={rows} className={mono ? 'mono' : undefined} spellCheck={mono ? false : undefined} />
      ) : (
        <input {...props} autoComplete="off" />
      )}
      <Notes field={field} />
    </div>
  )
}

/** 눌러서 하나 고르는 칸. 고른 것을 다시 누르면 비워요 (선택 칸이라서) */
export function Choice({ field, label, options, required }) {
  const { form, change } = useContext(FormContext)
  const id = idOf(field)
  const value = form[field]
  return (
    <div className="cm-edit-field cm-edit-choice" role="group" aria-labelledby={`${id}-label`}>
      <div className="cm-edit-label"><span id={`${id}-label`}>{label}{required && <span className="cm-edit-required"> 필수</span>}</span></div>
      <div className="seg">
        {options.map(([key, name], i) => (
          <button
            key={key}
            id={i === 0 ? id : undefined}
            type="button"
            className={value === key ? 'seg-btn is-on' : 'seg-btn'}
            aria-pressed={value === key}
            onClick={() => change(field, value === key ? '' : key)}
          >
            {name}
          </button>
        ))}
      </div>
      <Notes field={field} />
    </div>
  )
}
