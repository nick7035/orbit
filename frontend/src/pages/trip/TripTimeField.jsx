import TimeField from '../calendar/TimeField.jsx'
import Icon from '../../components/Icon.jsx'
import '../calendar/calendar.css'

/**
 * 여행 일정 시간 고르기: 캘린더와 같은 휠 선택기 (오전/오후 · 시 · 분을 고른 뒤 [확인]을 눌러야 바뀌어요).
 * 일정은 시간이 없어도 되니까, 비어 있으면 "시간 없음" 으로 보이고 × 로 다시 비울 수 있어요.
 *   value / onChange: "HH:MM" 또는 ''
 *   optional=false: 꼭 골라야 하는 칸 (비우기 버튼 없음, 비어 있으면 "시간 고르기")
 */
export default function TripTimeField({ value, onChange, label, optional = true, placeholder }) {
  return (
    <span className="trip-time">
      <TimeField value={value} onChange={onChange} label={label} placeholder={placeholder ?? (optional ? '시간 없음' : '시간 고르기')} />
      {optional && value && (
        <button type="button" className="icon-btn trip-time-clear" aria-label={`${label} 비우기`} title="시간 비우기"
          onClick={() => onChange('')}>
          <Icon name="close" size={14} />
        </button>
      )}
    </span>
  )
}
