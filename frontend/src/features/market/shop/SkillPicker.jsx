import { useState } from 'react'
import { MAX_SKILLS, MAX_SKILL_LENGTH, addSkills, hasSkill, skillOptions, toggleSkill } from './skills.js'

/**
 * 기술 스택 고르기: 고른 분야에서 많이 쓰는 것을 버튼으로 고르고, 목록에 없는 것만 직접 적어요.
 * 전문가 프로필 고치기(AppealPanel)와 처음 만들기(MarketStartPage)에서 같이 써요.
 * 의뢰의 기술 질문(BriefFields · RequestChat)에서도 제목 없이(label="") 써요.
 * @param value 고른 기술 이름 목록 · onChange(목록)
 */
export default function SkillPicker({ categories, value, onChange, label = '기술 스택' }) {
  const [own, setOwn] = useState('')
  const options = skillOptions(categories, value)
  const full = value.length >= MAX_SKILLS
  const add = () => {
    if (!own.trim()) return
    onChange(addSkills(value, own))
    setOwn('')
  }
  return (
    <div className="field mk-skill-pick" role="group" aria-label="기술 스택">
      {label && <span>{label} <em className="muted small">{full ? `${MAX_SKILLS}개까지 고를 수 있어요` : '쓸 줄 아는 걸 모두 골라 주세요'}</em></span>}
      {options.length > 0 ? (
        <div className="mk-chips">
          {options.map((s) => {
            const on = hasSkill(value, s)
            return <button key={s} type="button" className={`mk-cat${on ? ' on' : ''}`} aria-pressed={on} disabled={full && !on} onClick={() => onChange(toggleSkill(value, s))}>{s}</button>
          })}
        </div>
      ) : <p className="muted small">위에서 분야를 고르면 많이 쓰는 기술이 나와요.</p>}
      <div className="mk-skill-own">
        <input value={own} maxLength={200} disabled={full} placeholder="목록에 없으면 직접 적어 주세요" aria-label="목록에 없는 기술 직접 적기" title={`하나에 ${MAX_SKILL_LENGTH}자까지`}
          onChange={(e) => setOwn(e.target.value)} onBlur={add}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) { e.preventDefault(); add() } }} />
        <button type="button" className="btn btn-surface" disabled={!own.trim()} onClick={add}>추가</button>
      </div>
    </div>
  )
}
