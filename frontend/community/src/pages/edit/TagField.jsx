import { useContext, useRef, useState } from 'react'
import { FormContext, idOf, Notes } from './Field.jsx'

const same = (a, b) => a.toLowerCase() === b.toLowerCase()
const roleHint = '역할 나누기에서 더해졌어요. 빼려면 역할 줄을 고쳐 주세요'

function RoleTag({ name }) {
  return (
    <button
      type="button"
      className="cm-edit-tag"
      aria-pressed="true"
      aria-disabled="true"
      title={roleHint}
      aria-label={`${name} 역할. ${roleHint}`}
      onMouseDown={(e) => e.preventDefault()}
    >
      {name} <span className="cm-edit-tag-from">역할</span>
    </button>
  )
}

/**
 * 자주 쓰는 이름은 눌러서 고르고, 없는 이름은 직접 써요 (Enter 나 쉼표로 넣기).
 * known: 직접 쓴 이름이 대소문자만 다르면 이 목록의 표기로 맞춰요 (거르기가 대소문자를 구분해요). 없으면 suggestions
 */
export default function TagField({ field, label, required, hint, suggestions, known = suggestions, linked = [], placeholder = '이름을 쓰고 Enter' }) {
  const { form, change, notesOf } = useContext(FormContext)
  const [typed, setTyped] = useState('')
  const [writing, setWriting] = useState(false) // "직접 쓰기"를 눌러 칸을 편 때
  const input = useRef(null)
  const tags = form[field]
  const id = idOf(field)
  const outsideSuggestions = (tag) => !suggestions.some((s) => same(s, tag))

  const add = (value) => {
    const next = [...tags]
    for (const name of value.split(',').map((x) => x.trim()).filter(Boolean)) {
      // 대소문자만 다르면 같은 이름이에요. 목록에 있는 이름이면 그 표기로 맞춰요
      if (!next.some((tag) => same(tag, name))) next.push(known.find((s) => same(s, name)) ?? name)
    }
    if (next.length !== tags.length) change(field, next)
    setTyped('')
  }
  const remove = (tag) => change(field, tags.filter((x) => x !== tag))

  return (
    <div className="cm-edit-field" role="group" aria-labelledby={`${id}-label`}>
      <div className="cm-edit-label">
        <span id={`${id}-label`}>{label}{required && <span className="cm-edit-required"> 필수</span>}</span>
      </div>
      {hint && <p className="cm-edit-hint">{hint}</p>}
      <div className="cm-edit-tags">
        {suggestions.map((name) => {
          if (linked.some((tag) => same(tag, name))) return <RoleTag key={name} name={name} />
          const on = tags.some((tag) => same(tag, name))
          return (
            <button
              key={name}
              type="button"
              className="cm-edit-tag"
              aria-pressed={on}
              // 쓰다 만 글자("Cl")가 칸을 벗어나며 들어가지 않게, 누르는 동안 칸에 머물러요
              onMouseDown={(e) => e.preventDefault()}
              onClick={() => (on ? change(field, tags.filter((tag) => !same(tag, name))) : add(name))}
            >
              {name}
            </button>
          )
        })}
        {tags.filter(outsideSuggestions).map((tag) => (
          <button
            key={tag}
            type="button"
            className="cm-edit-tag"
            aria-pressed="true"
            aria-label={`${tag} 삭제`}
            onClick={() => {
              remove(tag)
              document.getElementById(id)?.focus()
            }}
          >
            {tag} <span aria-hidden="true">×</span>
          </button>
        ))}
        {linked.filter(outsideSuggestions).map((name) => <RoleTag key={name} name={name} />)}
        {!writing && (
          <button
            id={id}
            type="button"
            className="cm-edit-tag is-write"
            onClick={() => {
              setWriting(true)
              // 칸이 생긴 뒤에 옮겨 가요
              setTimeout(() => input.current?.focus())
            }}
          >
            <span aria-hidden="true">+</span> 직접 쓰기
          </button>
        )}
      </div>
      {linked.length > 0 && <p className="cm-edit-hint">'역할' 표시는 아래 역할 나누기에서 더해진 거예요. 빼려면 역할 줄을 고쳐 주세요.</p>}
      {writing && <input
        ref={input}
        id={id}
        value={typed}
        placeholder={placeholder}
        autoComplete="off"
        aria-label={`${label} 직접 쓰기`}
        aria-invalid={notesOf(field).some((n) => n.level !== 'WARN') || undefined}
        aria-describedby={notesOf(field).length > 0 ? `${id}-notes` : undefined}
        onChange={(e) => (e.target.value.includes(',') && !e.nativeEvent.isComposing ? add(e.target.value) : setTyped(e.target.value))}
        onKeyDown={(e) => {
          // 한글을 조합하는 중의 Enter 는 글자를 끝내는 것이라 넣지 않아요
          if (e.key !== 'Enter' || e.nativeEvent.isComposing) return
          e.preventDefault()
          add(typed)
        }}
        onBlur={() => {
          add(typed)
          if (!typed.trim()) setWriting(false)
        }}
      />}
      <Notes field={field} />
    </div>
  )
}
