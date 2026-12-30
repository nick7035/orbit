import { useContext } from 'react'
import Field, { FormContext, idOf, noteIds, Notes } from './Field.jsx'
import MdFileButton from './MdFileButton.jsx'
import { SETUP_KINDS, SETUP_MAX } from './form.js'

export const kindName = (kind) => SETUP_KINDS.find(([key]) => key === kind)?.[1] ?? kind

/** 접혀 있어도 이 설정에 무엇이 있는지 알 수 있게 */
function SetupMark({ notes, checked }) {
  if (notes.some((n) => n.level === 'BLOCK')) return <span className="cm-edit-setup-mark is-bad">비밀 키 발견</span>
  if (notes.some((n) => n.level !== 'WARN')) return <span className="cm-edit-setup-mark is-bad">고칠 곳 있음</span>
  if (notes.length > 0) return <span className="cm-edit-setup-mark is-warn">확인해 볼 곳 있음</span>
  if (checked) return <span className="cm-edit-setup-mark is-good">비밀 키 발견 안 됨</span>
  return null
}

/**
 * 설정 내용 칸. 글자는 뒤에 깐 pre 가 그리고, 그 위의 투명한 textarea 로 써요.
 * 그래서 비밀 키가 있는 줄만 칠할 수 있어요. 높이는 pre 를 따라가고, 바깥 칸이 넘치면 스크롤돼요
 */
function CodeField({ field, notes }) {
  const { form, change } = useContext(FormContext)
  const id = idOf(field)
  const index = Number(/\d+/.exec(field)[0])
  const value = form.setups[index].content
  // 이름이 비어 있으면 파일 이름(확장자 빼고)으로 채워요
  const named = (fileName) => {
    if (!form.setups[index].name.trim()) change(`setups[${index}].name`, fileName.replace(/\.[^.]+$/, '').slice(0, SETUP_MAX.name))
  }
  const marks = new Map()
  for (const n of notes) {
    if (n.line && marks.get(n.line) !== 'is-bad') marks.set(n.line, n.level === 'WARN' ? 'is-warn' : 'is-bad')
  }
  const lines = value.split('\n')

  return (
    <div className="cm-edit-field">
      <div className="cm-edit-label">
        <label htmlFor={id}>내용</label>
        <MdFileButton field={field} max={SETUP_MAX.content} label="설정 내용" onLoaded={named} />
        {value.length > SETUP_MAX.content * 0.8 && (
          <span className={value.length > SETUP_MAX.content ? 'cm-edit-count is-over' : 'cm-edit-count'}>
            {value.length.toLocaleString()} / {SETUP_MAX.content.toLocaleString()}
          </span>
        )}
      </div>
      <p className="cm-edit-hint" id={`${id}-hint`}>붙여 넣거나 불러온 내용은 올리기 전에 비밀 키를 검사해요.</p>
      <div className="cm-edit-code">
        <div className="cm-edit-code-inner">
          <pre aria-hidden="true">
            {lines.map((text, i) => (
              <span key={i} className={marks.get(i + 1)}>{text || ' '}</span>
            ))}
          </pre>
          <textarea
            id={id}
            value={value}
            onChange={(e) => change(field, e.target.value)}
            spellCheck={false}
            placeholder="설정이나 파일 내용을 붙여 넣어 주세요"
            aria-invalid={notes.some((n) => n.level !== 'WARN') || undefined}
            aria-describedby={[`${id}-hint`, noteIds(field, notes)].filter(Boolean).join(' ')}
          />
        </div>
      </div>
      <Notes field={field} />
    </div>
  )
}

/** 설정 하나. 접으면 한 줄로 보여요 */
export default function SetupField({ setup, index, open, onToggle, notes, checked, onRemove, onAddSame }) {
  const at = (part) => `setups[${index}].${part}`
  const lineCount = setup.content ? setup.content.split('\n').length : 0

  return (
    <li>
      <details open={open} onToggle={(e) => onToggle(e.currentTarget.open)}>
        <summary id={idOf(`setups[${index}]`)}>
          <span className="cm-edit-setup-text">
            <span className="cm-edit-setup-kicker">설정 {index + 1} · {kindName(setup.kind) || '종류를 골라 주세요'}</span>
            <span className={setup.name.trim() ? 'cm-edit-setup-name' : 'cm-edit-setup-name cm-muted'}>
              {setup.name.trim() || '이름 없음'}
              {lineCount > 0 && <span className="cm-muted"> · {lineCount}줄</span>}
            </span>
          </span>
          <SetupMark notes={notes} checked={checked && lineCount > 0} />
        </summary>
        <div className="cm-edit-setup-body">
          <Field field={at('name')} label="이름" required max={SETUP_MAX.name} wide={false} placeholder="예: playwright" />
          <Field field={at('kind')} label="종류" options={setup.kind === '' ? [['', '종류를 골라 주세요'], ...SETUP_KINDS] : SETUP_KINDS} wide={false} />
          <Field field={at('note')} label="설명" max={SETUP_MAX.note} rows={1} placeholder="무엇에 썼나요?" />
          <CodeField field={at('content')} notes={notes.filter((n) => n.field === at('content'))} />
          <Field field={at('url')} label="링크" type="url" max={SETUP_MAX.url} placeholder="https://" wide={false} />
          <Field field={at('source')} label="출처" max={SETUP_MAX.source} placeholder="직접 작성, 저장소 이름 등" wide={false} />
          {setup.kind && onAddSame && (
            <button type="button" className="btn btn-ghost btn-sm cm-edit-add" onClick={onAddSame}>
              + {kindName(setup.kind)} 하나 더 추가
            </button>
          )}
        </div>
      </details>
      <button type="button" className="btn btn-ghost btn-sm cm-edit-setup-remove" aria-label={`설정 ${index + 1} 삭제`} onClick={onRemove}>삭제</button>
    </li>
  )
}
