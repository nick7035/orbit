import Icon from '../../components/Icon.jsx'

/** 보드 칸 미리보기: 할 일 → 진행 중 → 완료 */
export default function ColumnFlow({ columns }) {
  return (
    <span className="tp-flow">
      {columns.map((c, i) => (
        <span key={c.id ?? c.position} className="tp-flow-item">
          {i > 0 && <Icon name="arrowRight" size={12} className="tp-flow-arrow" />}
          <span className={`tp-chip${c.isDone ? ' is-done' : ''}`}>{c.name}</span>
        </span>
      ))}
    </span>
  )
}
