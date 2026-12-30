import ActionCard from './ActionCard.jsx'
import RemoveCard from './RemoveCard.jsx'

/** 제안 종류에 맞는 확인 카드: 만들기(일정·회의 예약) 또는 지우기·취소 */
export default function AssistantCard(props) {
  const kind = props.action.kind
  return kind === 'DELETE_EVENT' || kind === 'CANCEL_MEETING' ? <RemoveCard {...props} /> : <ActionCard {...props} />
}
