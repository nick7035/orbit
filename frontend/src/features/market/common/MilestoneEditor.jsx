/**
 * 단계(마일스톤) 입력. 값: [{ title, ratioPct, days }] — 비율을 모두 더하면 100.
 *   <MilestoneEditor value={steps} onChange={setSteps} />
 */
export const DEFAULT_STEPS = [{ title: '작업', ratioPct: 100, days: '' }]

/**
 * 분야별 추천 단계 (지원서·견적서·서비스 패키지의 처음 값). 한 번에 다 받는 것보다 중간에 확인하고 나눠 지급하는 게
 * 의뢰인·작업자 모두 안전해서, 처음부터 2~3단계로 채워 둬요. 작업자가 얼마든지 고칠 수 있어요.
 */
const SUGGESTED = {
  DEV_APP: [['기획', 20], ['디자인', 30], ['개발', 50]],
  DEV_WEB: [['기획', 20], ['디자인', 30], ['개발', 50]],
  DESIGN: [['시안', 40], ['최종 파일', 60]],
  DOC: [['구성안', 30], ['완성본', 70]],
  VIDEO: [['콘티', 20], ['편집', 80]],
  MARKETING: [['세팅·소재', 40], ['운영·리포트', 60]],
}
const GENERAL = [['중간 작업물', 40], ['최종 작업물', 60]]

export const suggestSteps = (category) =>
  (SUGGESTED[category] ?? GENERAL).map(([title, ratioPct]) => ({ title, ratioPct, days: '' }))

export const stepsSum = (steps) => steps.reduce((s, m) => s + (Number(m.ratioPct) || 0), 0)

/** 단계 입력의 문제 (없으면 ''). 비율은 1~100 정수, 기간은 비우거나 0 이상 정수, 합은 100 */
export const stepsProblem = (steps) => {
  const int = (v) => Number.isInteger(Number(v))
  if (steps.some((m) => !int(m.ratioPct) || Number(m.ratioPct) < 1 || Number(m.ratioPct) > 100)) {
    return '단계마다 비율을 1~100 사이의 정수로 적어 주세요'
  }
  if (steps.some((m) => m.days !== '' && m.days != null && (!int(m.days) || Number(m.days) < 0 || Number(m.days) > 3650))) {
    return '단계 기간은 0 ~ 3650일 사이의 정수로 적어 주세요'
  }
  if (stepsSum(steps) !== 100) return '단계 비율을 모두 더하면 100 이 되어야 해요'
  return ''
}

/** 서버로 보낼 모양 (days 가 비면 null) */
export const toStepPayload = (steps) =>
  steps.map((m) => ({
    title: m.title.trim(),
    ratioPct: Number(m.ratioPct) || 0,
    days: m.days === '' || m.days == null ? null : Number(m.days),
  }))

export default function MilestoneEditor({ value, onChange }) {
  const sum = stepsSum(value)
  const problem = stepsProblem(value)
  const set = (i, key, v) => onChange(value.map((m, j) => (j === i ? { ...m, [key]: v } : m)))
  const add = () => onChange([...value, { title: '', ratioPct: Math.max(0, 100 - sum), days: '' }])
  const remove = (i) => onChange(value.filter((_, j) => j !== i))

  return (
    <div className="mk-steps">
      <div className="mk-step muted small">
        <span>단계 이름</span>
        <span>비율(%)</span>
        <span>기간(일)</span>
        <span />
      </div>
      {value.map((m, i) => (
        <div className="mk-step" key={i}>
          <input value={m.title} placeholder={`${i + 1}단계 이름`} onChange={(e) => set(i, 'title', e.target.value)} />
          <input type="number" min="1" max="100" value={m.ratioPct} onChange={(e) => set(i, 'ratioPct', e.target.value)} />
          <input type="number" min="0" value={m.days} placeholder="선택" onChange={(e) => set(i, 'days', e.target.value)} />
          <button type="button" className="btn-ghost btn-sm" aria-label="단계 빼기" disabled={value.length <= 1}
            onClick={() => remove(i)}>×</button>
        </div>
      ))}
      <div className="row between">
        <button type="button" className="btn btn-secondary btn-sm" onClick={add} disabled={value.length >= 20}>+ 단계 추가</button>
        {/* 합이 100 이어도 0% 단계처럼 문제가 있으면 ✓ 를 보이지 않아요 */}
        <span className={`mk-step-sum ${problem ? 'bad' : 'good'}`}>합계 {sum}% {problem ? `(${problem})` : '✓'}</span>
      </div>
    </div>
  )
}
