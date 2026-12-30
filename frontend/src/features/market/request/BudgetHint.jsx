import { useEffect, useState } from 'react'
import { get } from '../../../api.js'
import Icon from '../../../components/Icon.jsx'
import { CATEGORIES } from '../common/codes.js'

/**
 * 예산·기간 참고값 (일 맡기기 → 예산, 12/17). 고른 분야의 외주 금액(3건부터)이나 판매 중인 서비스 가격으로 보여 줘요.
 *   - 낮은 편(하위 25%) · 보통(가운데) · 높은 편(상위 25%)을 글자로만. 막대로 그리면 끌어서 정하는 칸처럼 보여서 뺐어요 (12/24)
 *   - 너무 낮으면 "지원이 적을 수 있어요", 너무 높으면 "참고값보다 높아요"
 *   - "예산 칸에 넣기"(금액 고정이면 보통 금액 하나, 아니면 낮은 편 ~ 높은 편) · "작업 기간 ○일로 정하기" 버튼
 * 서버: GET /api/market/requests/budget-hint?category= (basis: CONTRACT 외주 / SERVICE 서비스 / null 없음. 다른 분야 금액은 섞지 않아요)
 */
const won = (n) => `${Math.round(n).toLocaleString('ko-KR')}원`
// 버튼에 적힌 금액과 실제로 들어가는 금액이 같게 천 원 자리까지 보여 줘요 (2.5만 원)
const man = (n) => (n >= 10000 ? `${(Math.round(n / 1000) / 10).toLocaleString('ko-KR')}만 원` : won(n))

export default function BudgetHint({ category, budgetType, budgetMin, budgetMax, onUse, onUseFixed, onUseDays }) {
  const [hint, setHint] = useState(null)
  useEffect(() => {
    let alive = true
    setHint(null)
    get(`/api/market/requests/budget-hint?category=${encodeURIComponent(category ?? '')}`)
      .then((h) => alive && setHint(h))
      .catch(() => alive && setHint(false))
    return () => {
      alive = false
    }
  }, [category])

  if (hint === null) return <p className="muted small rq-hint-loading">이 분야 예산 참고값을 불러오는 중…</p>
  if (!hint || (!hint.amountMid && !hint.budgetMid)) {
    return <p className="muted small rq-hint-loading"><Icon name="info" size={13} /> 아직 이 분야에 참고할 사례가 없어요. "견적 받기" 로 시작해도 좋아요.</p>
  }

  const cat = CATEGORIES.find((c) => c.value === category)?.label ?? '기타'
  const lo = hint.amountLow ?? hint.budgetMid
  const hi = hint.amountHigh ?? hint.budgetMid
  const mine = budgetType === 'QUOTE' || budgetMin === '' ? null
    : budgetType === 'RANGE' && budgetMax !== '' ? (Number(budgetMin) + Number(budgetMax)) / 2 : Number(budgetMin)
  const verdict = mine == null || !hint.amountMid ? null
    : mine < lo * 0.7 ? { tone: 'warn', text: '보통보다 많이 낮아요. 견적이 적게 오거나 범위를 줄여 달라는 문의가 올 수 있어요' }
      : mine > hi * 1.5 ? { tone: 'accent', text: '보통보다 높아요. 기능이 많거나 급한 일이면 괜찮아요' }
        : mine < lo ? { tone: 'accent', text: '낮은 편보다 조금 더 낮아요' }
          : mine > hi ? { tone: 'accent', text: '높은 편보다 조금 더 높아요' }
            : { tone: 'good', text: '보통 범위 안이에요' }

  return (
    <aside className="rq-hint" aria-label="예산 참고값">
      <div className="rq-hint-head">
        <span className="rq-hint-tag">참고만 하세요</span>
        <b>{hint.basis === 'SERVICE' ? `${cat} 서비스는 보통 얼마일까요?` : `다른 ${cat} 의뢰는 얼마였을까요?`}</b>
      </div>

      {hint.amountMid != null && (
        <dl className="rq-hint-prices">
          <div><dt>낮은 편</dt><dd className="num">{man(lo)}</dd></div>
          <div className="is-mid"><dt>보통</dt><dd className="num">{man(hint.amountMid)}</dd></div>
          <div><dt>높은 편</dt><dd className="num">{man(hi)}</dd></div>
        </dl>
      )}
      {verdict && <p className={`rq-hint-verdict is-${verdict.tone}`}>내 예산은 {verdict.text}</p>}

      <ul className="rq-hint-facts">
        {hint.daysMid != null && <li>작업 기간은 보통 <b className="num">{hint.daysMid}일</b></li>}
        {hint.budgetMid != null && <li>다른 의뢰인이 적은 예산은 보통 <b className="num">{man(hint.budgetMid)}</b></li>}
        {hint.workDaysMid != null && <li>바라는 작업 기간은 보통 <b className="num">{hint.workDaysMid}일</b></li>}
      </ul>

      {(hint.amountMid != null || hint.daysMid != null) && (
        <div className="row rq-hint-actions">
          {hint.amountMid != null && (budgetType === 'FIXED'
            ? <button type="button" className="btn btn-surface btn-sm" onClick={() => onUseFixed(hint.amountMid)}>금액 칸에 {man(hint.amountMid)} 넣기</button>
            : <button type="button" className="btn btn-surface btn-sm" onClick={() => onUse(lo, hi)}>예산 칸에 {man(lo)} ~ {man(hi)} 넣기</button>
          )}
          {hint.daysMid != null && (
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => onUseDays(hint.daysMid)}>작업 기간 {hint.daysMid}일로 정하기</button>
          )}
        </div>
      )}
      <p className="rq-hint-src">
        {hint.basis === 'CONTRACT' && `마켓에서 진행한 ${cat} 외주 ${hint.samples}건의 금액이에요`}
        {hint.basis === 'SERVICE' && `지금 판매 중인 ${cat} 서비스 ${hint.samples}개의 가격이에요. 외주가 더 쌓이면 실제 외주 금액으로 바뀌어요`}
        {!hint.basis && `올라온 ${cat} 의뢰 ${hint.requests}건으로 계산했어요`}
      </p>
    </aside>
  )
}
