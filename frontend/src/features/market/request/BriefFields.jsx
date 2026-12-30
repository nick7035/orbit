import { useState } from 'react'
import SkillPicker from '../shop/SkillPicker.jsx'
import { answerOf, briefQuestions, manyOf, optionOf, putAnswer } from './brief.js'

/** 양식(RequestFormPage)의 "조금 더 알려 주세요": 질문으로 쓰기와 같은 질문을 한 번에 보여 줘요. 모두 선택이고, 고른 것을 다시 누르면 빠져요 */
export default function BriefFields({ category, brief, skills, onBrief, onSkills }) {
  return (
    <div className="rb-fields">
      {briefQuestions(category, brief).map((q) => {
        const value = answerOf(brief, q.key)
        const picked = q.many ? manyOf(value) : [value]
        const options = q.options.map(optionOf)
        const choose = (v) => {
          if (q.skills) onSkills([])
          if (!q.many) return onBrief(putAnswer(brief, q, value === v ? '' : v))
          const next = picked.includes(v) ? picked.filter((x) => x !== v) : [...picked, v]
          onBrief(putAnswer(brief, q, options.map((o) => o.value).filter((x) => next.includes(x)).join(', ')))
        }
        const own = value && !q.many && !options.some((o) => o.value === value) ? value : ''
        return (
          <div className="field" key={q.key} role="group" aria-label={q.label}>
            <span>{q.label}</span>
            <div className="mk-chips">
              {options.map((o) => {
                const on = picked.includes(o.value) && !(q.skills && skills.length)
                return <button key={o.value} type="button" className={`mk-cat${on ? ' on' : ''}`} aria-pressed={on} onClick={() => choose(o.value)}>{o.text}</button>
              })}
            </div>
            {q.own && <OwnField key={own} value={own} hint={q.own} onDone={(v) => onBrief(putAnswer(brief, q, v || (own ? '' : value)))} />}
            {q.skills && <SkillPicker categories={[category]} value={skills} label="" onChange={(v) => { onSkills(v); onBrief(putAnswer(brief, q, '')) }} />}
          </div>
        )
      })}
    </div>
  )
}

function OwnField({ value, hint, onDone }) {
  const [text, setText] = useState(value)
  const done = () => { if (text.trim() !== value) onDone(text.trim()) }
  return (
    <input className="rb-own" value={text} maxLength={100} placeholder={hint} aria-label={hint} onChange={(e) => setText(e.target.value)} onBlur={done}
      onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) { e.preventDefault(); done() } }} />
  )
}
