import { Link } from 'react-router-dom'
import { formatFull } from '../../../format.js'
import { StatusBadge } from '../common/parts.jsx'
import { REPORT_TARGET, reasonLabel } from '../report/reportText.js'
import { handleReport } from './adminApi.js'
import { ActButton, AdminList, Two } from './AdminParts.jsx'

/** 끝난 신고는 어떻게 처리했는지까지 보여요 */
const RESULT = { OPEN: ['처리 전', 'bad'], STOP: ['멈춤', 'good'], HIDE: ['숨김', 'good'], WARN: ['경고', 'good'], DISMISS: ['문제 없음', ''] }

/** 신고된 것이 있는 화면. 메시지·대화방은 당사자만 볼 수 있어서 링크가 없어요 */
const linkOf = (r) => ({
  SERVICE: `/market/services/${r.targetId}`,
  REQUEST: `/market/requests/${r.targetId}`,
  PROFILE: `/market/teams/${r.targetId}`,
  REVIEW: r.accusedProfileId && `/market/teams/${r.accusedProfileId}`,
}[r.targetType])

/** 처리 방법. 대상마다 할 수 있는 것이 달라요 */
const choicesFor = (type) => [
  { value: 'WARN', label: '경고 보내기', hint: '내용은 그대로 두고, 아래 이유를 신고당한 쪽에 알림으로 보내요.' },
  ['SERVICE', 'REQUEST'].includes(type) && { value: 'STOP', label: `${REPORT_TARGET[type]} 멈추기`, hint: '마켓에서 내려가요. 관리자가 풀 때까지 다시 올릴 수 없어요.' },
  type === 'REVIEW' && { value: 'HIDE', label: '리뷰 숨기기', hint: '프로필과 별점 평균에서 빠져요.' },
  { value: 'DISMISS', label: '문제 없음', hint: '신고당한 쪽에는 알리지 않고, 아래 이유를 신고한 사람에게만 보내요.' },
].filter(Boolean)

/** 신고 (/market/admin/reports): 같은 것에 대한 신고를 묶어서, 많이 신고된 것부터 */
export default function AdminReportsPage() {
  return (
    <AdminList title="신고" description="같은 것에 대한 신고는 한 줄로 묶여요. 처리하면 신고한 사람 모두에게 결과가 가고, 누가 신고했는지는 신고당한 쪽에 알리지 않아요." name="reports"
      empty="들어온 신고가 없어요."
      filters={[{ value: '', label: '전체' }, { value: 'OPEN', label: '처리 전' }, { value: 'ACTIONED', label: '조치함' }, { value: 'DISMISSED', label: '문제 없음' }]}
      columns={[
        { label: '신고된 것', wide: true, cell: (r) => <Two top={linkOf(r) ? <Link to={linkOf(r)}>{r.targetLabel}</Link> : r.targetLabel} sub={REPORT_TARGET[r.targetType]} /> },
        { label: '신고 내용', wide: true, cell: (r) => <Reports group={r} /> },
        { label: '신고당한 쪽', cell: (r) => <Two top={r.accusedName} sub={r.strikes > 0 ? `조치받은 적 ${r.strikes}번` : '조치받은 적 없음'} /> },
        { label: '상태', cell: (r) => <StatusBadge map={RESULT} value={r.result ?? 'OPEN'} /> },
        { label: '처리', end: true, cell: (r, act) => r.status === 'OPEN' && (r.aboutMe ? <span className="muted small">나에 대한 신고라<br />다른 관리자가 처리해요</span> : (
          <ActButton onClick={() => act({ title: '신고를 어떻게 처리할까요?', button: '처리하기', placeholder: '확인한 내용을 적어 주세요',
            text: `'${r.targetLabel}'에 들어온 신고 ${r.count}건이 한 번에 끝나요.`, choices: choicesFor(r.targetType),
            send: (reason, choice) => handleReport(r.id, choice, reason) })}>처리하기</ActButton>
        )) },
      ]} />
  )
}

function Reports({ group }) {
  const tally = Object.entries(group.reports.reduce((n, x) => ({ ...n, [x.reason]: (n[x.reason] ?? 0) + 1 }), {}))
  return (
    <div className="ad-two">
      <strong>{tally.map(([reason, n]) => `${reasonLabel(reason)}${group.count > 1 ? ` ${n}` : ''}`).join(', ')}</strong>
      <span className="muted small">신고 {group.count}건 · {formatFull(group.lastAt)}</span>
      <details className="ad-report">
        <summary>신고 글과 당시 내용 보기</summary>
        {group.reports.map((x) => (
          <section key={x.id}>
            <p className="ad-text"><b>{reasonLabel(x.reason)}</b> <span className="muted small">{x.reporterName} · {formatFull(x.createdAt)}</span></p>
            {x.detail && <p className="ad-text">{x.detail}</p>}
            <div className="ad-answer">
              {x.evidence.length === 0 && <p className="muted small">남은 내용이 없어요.</p>}
              {x.evidence.map((e, i) => (
                <p key={i} className="ad-text">
                  {e.who && <><b>{e.who}</b> <span className="muted small">{formatFull(e.at)}</span><br /></>}
                  {e.text}
                  {e.fileUrl && <>{e.text && <br />}<a href={e.fileUrl} target="_blank" rel="noreferrer">{e.fileKind === 'VIDEO' ? '영상' : '사진'} 열기 ({e.fileName})</a></>}
                </p>
              ))}
            </div>
          </section>
        ))}
        {group.count > group.reports.length && <p className="muted small">최근 {group.reports.length}건만 보여요.</p>}
      </details>
    </div>
  )
}
