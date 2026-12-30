import { useContext } from 'react'
import Field, { FormContext, idOf } from './Field.jsx'
import { COUNT_MAX, EFFORTS, ROLE_MAX, ROLE_NAMES, TOOLS, modelsFor } from './form.js'

const TOOL_LIST = 'cm-edit-roles-tools'

/**
 * "역할 나누기": 어느 AI 가 무슨 일을 했는지 줄마다 적어요. 한 줄 = 역할 · 도구 · 모델 · 생각 깊이 · 한 줄 설명.
 * 도구 · 모델은 추천 목록에서 고르거나 직접 써요. 위쪽 도구 · 모델 칸에 더하는 것은 RecipeForm 이 계산해서 보여 줘요.
 */
export default function RoleField({ onAdd, onRemove }) {
  const { form } = useContext(FormContext)
  const full = form.roles.length >= COUNT_MAX.roles

  return (
    <>
      <div className="cm-edit-tags" role="group" aria-label="역할 이름">
        {ROLE_NAMES.map((name, n) => (
          <button key={name} id={n === 0 ? idOf('roles-add') : undefined} type="button" className="cm-edit-tag" aria-label={`${name} 역할 추가`} disabled={full} onClick={() => onAdd(name)}>
            <span aria-hidden="true">+</span> {name}
          </button>
        ))}
        <button type="button" className="cm-edit-tag is-write" aria-label="역할 직접 쓰기" disabled={full} onClick={() => onAdd('')}>
          <span aria-hidden="true">+</span> 직접 쓰기
        </button>
      </div>
      <datalist id={TOOL_LIST}>
        {TOOLS.map((name) => <option key={name} value={name} />)}
      </datalist>
      {form.roles.length > 0 && (
        <ol className="cm-edit-roles">
          {form.roles.map((r, i) => {
            const at = (part) => `roles[${i}].${part}`
            const modelList = `cm-edit-roles-models-${r.key}`
            return (
              <li key={r.key} aria-label={`역할 ${i + 1}`}>
                {/* 좁은 화면에서 "삭제"만 있는 줄이 어느 역할인지 알 수 있게 */}
                <p className="cm-edit-role-name" aria-hidden="true">역할 {i + 1}</p>
                <div className="cm-edit-role-grid">
                  <Field field={at('role')} label="역할" required max={ROLE_MAX.role} wide={false} placeholder="예: 검수" />
                  <Field field={at('tool')} label="도구" max={ROLE_MAX.tool} wide={false} list={TOOL_LIST} placeholder="예: Codex" />
                  <Field field={at('model')} label="모델" max={ROLE_MAX.model} wide={false} list={modelList} placeholder="예: GPT-6.3 Astra" />
                  <Field field={at('effort')} label="생각 깊이" options={[['', '정하지 않음'], ...EFFORTS]} wide={false} />
                </div>
                <datalist id={modelList}>
                  {modelsFor(r.tool.trim() ? [r.tool.trim()] : []).map((name) => <option key={name} value={name} />)}
                </datalist>
                <Field field={at('note')} label="한 줄 설명" max={ROLE_MAX.note} placeholder="무엇을 맡았나요? (선택)" />
                <button type="button" className="btn btn-ghost btn-sm cm-edit-role-remove" aria-label={`역할 ${i + 1} 삭제`} onClick={() => onRemove(i)}>삭제</button>
              </li>
            )
          })}
        </ol>
      )}
    </>
  )
}
