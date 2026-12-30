import { Link, useParams } from 'react-router-dom'
import { formatTime } from '../../format.js'
import Icon from '../../components/Icon.jsx'
import './report-chat.css'

/**
 * 팀 채팅에 올라온 주간 리포트 메시지 (type SYSTEM, refType REPORT, refId = 리포트 id).
 * 서버의 ChatService.postReportNotice 가 매주 월요일에 올려요. 누르면 그 주 리포트로 가요.
 */
export default function ReportChatCard({ message: m }) {
  const { teamId } = useParams()
  // 서버가 보낸 글 앞의 그림 글자(U+1F4CA)는 빼요. "11월 3주차 주간 리포트 · 목표 5/7 달성 · 완료 8" → 제목과 숫자로 나눠 보여 줘요
  const [title, ...facts] = (m.content ?? '주간 리포트').replace(/^\u{1F4CA}\s*/u, '').split(' · ')
  return (
    <div className="report-chat" id={`msg-${m.id}`}>
      <span className="report-chat-icon" aria-hidden="true"><Icon name="chart" size={17} /></span>
      <div className="report-chat-body">
        <b>{title}</b>
        {facts.length > 0 && <span className="report-chat-facts">{facts.join(' · ')}</span>}
      </div>
      <Link className="button secondary small" to={`/teams/${teamId}/reports?week=${m.refId}`}>리포트 보기</Link>
      <time className="muted">{formatTime(m.createdAt)}</time>
    </div>
  )
}
