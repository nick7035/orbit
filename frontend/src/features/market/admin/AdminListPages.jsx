import { Link } from 'react-router-dom'
import { formatFull } from '../../../format.js'
import { CATEGORIES, labelOf, REQUEST_STATUS_VIEW, requestStatusKey } from '../common/codes.js'
import { budgetText, formatDate, StatusBadge, won } from '../common/parts.jsx'
import { reasonLabel } from '../report/reportText.js'
import { ActButton, AdminList, Two } from './AdminParts.jsx'

const SERVICE_STATUS = {
  PUBLISHED: ['판매 중', 'good'],
  PAUSED: ['잠시 멈춤', 'warn'],
  STOPPED: ['관리자가 멈춤', 'bad'],
}
const CONTRACT_STATUS = {
  PENDING_PAYMENT: ['결제 대기', ''],
  WAITING: ['수락 대기', 'warn'],
  IN_PROGRESS: ['진행 중', 'accent'],
  COMPLETED: ['완료', 'good'],
  CANCELLED: ['취소', ''],
  DISPUTED: ['확인 중', 'bad'],
}
const REQUEST_VIEW = { ...REQUEST_STATUS_VIEW, STOPPED: ['관리자가 멈춤', 'bad'] }
/** 서비스·의뢰·리뷰는 한 메뉴에서 칸으로 바꿔 가며 봐요 (모두 올라온 글을 보고 내리는 일이라서) */
const POST_TABS = [
  { to: '/market/admin/services', label: '서비스' },
  { to: '/market/admin/requests', label: '의뢰' },
  { to: '/market/admin/reviews', label: '리뷰' },
]
const POSTS = '서비스·의뢰·리뷰'
const ALL = { value: '', label: '전체' }
const date = (key = 'createdAt', label = '등록일') => ({ label, cell: (r) => <span className="muted num">{formatDate(r[key])}</span> })

/** 신고된 횟수와 사유 (많은 사유부터 두 개까지). 서버가 많이 신고된 것부터 보내요 */
const REPORTS = { label: '신고', cell: ({ reports, reportReasons: why = [] }) => (reports > 0 ? (
  <div className="ad-two">
    <strong className="ad-hot num">{reports}번</strong>
    <span className="muted small" title={why.map(reasonLabel).join(', ')}>{why.slice(0, 2).map((x) => <span key={x} className="ad-line">{reasonLabel(x)}</span>)}{why.length > 2 && `외 ${why.length - 2}개`}</span>
  </div>
) : <span className="muted">없음</span>) }

/** 회원: Orbit 회원 가운데 마켓을 쓴 사람만 */
export function AdminMembersPage() {
  return (
    <AdminList title="회원" description="마켓 약관에 동의했거나 프로필·의뢰·외주가 있는 회원이에요." name="members"
      search="이름·이메일로 찾기" filterKey="role" empty="아직 마켓 회원이 없어요."
      filters={[ALL, { value: 'CLIENT', label: '의뢰인' }, { value: 'WORKER', label: '전문가' }]}
      columns={[
        { label: '회원', wide: true, cell: (r) => <Two top={r.profileId && r.profilePublic ? <Link to={`/market/teams/${r.profileId}`}>{r.name}</Link> : r.name} sub={r.email} /> },
        { label: '전문가 프로필', cell: (r) => [r.profileId && `개인${r.profilePublic ? '' : ' (비공개)'}`, r.teams > 0 && `팀 ${r.teams}`].filter(Boolean).join(' · ') || <span className="muted">없음</span> },
        { label: '활동', cell: (r) => [r.requests > 0 && `올린 의뢰 ${r.requests}`, r.clientContracts > 0 && `맡긴 외주 ${r.clientContracts}`, r.workerContracts > 0 && `맡은 외주 ${r.workerContracts}`].filter(Boolean).join(' · ') || <span className="muted">없음</span> },
        { label: '결제한 금액', end: true, cell: (r) => <span className="num">{won(r.paid)}</span> },
        date('joinedAt', 'Orbit 가입일'),
      ]} />
  )
}

export function AdminServicesPage() {
  return (
    <AdminList title={POSTS} tabs={POST_TABS} description="전문가가 올린 서비스예요. 많이 신고된 것부터 보여요. 문제가 있으면 판매를 멈출 수 있어요." name="services"
      search="서비스·전문가 이름으로 찾기" empty="아직 올라온 서비스가 없어요."
      filters={[ALL, ...Object.entries(SERVICE_STATUS).map(([value, [label]]) => ({ value, label }))]}
      columns={[
        { label: '서비스', wide: true, cell: (r) => <Two top={r.status === 'PUBLISHED' ? <Link to={`/market/services/${r.id}`}>{r.title}</Link> : r.title} sub={labelOf(CATEGORIES, r.category)} /> },
        REPORTS,
        { label: '전문가', cell: (r) => <Two top={r.profileName} sub={r.ownerType === 'TEAM' ? '팀' : '개인'} /> },
        { label: '상태', cell: (r) => <StatusBadge map={SERVICE_STATUS} value={r.stopped ? 'STOPPED' : r.status} /> },
        { label: '시작 가격', end: true, cell: (r) => <span className="num">{won(r.minPrice)}</span> },
        { label: '주문', end: true, cell: (r) => <span className="num">{r.orders}</span> },
        date(),
        { label: '처리', end: true, cell: (r, act) => (r.stopped ? (
          <span className="ad-acts">
            <ActButton onClick={() => act({ url: `services/${r.id}/release`, title: '서비스를 풀까요?', button: '풀기',
              text: `'${r.title}' 서비스를 전문가가 다시 판매할 수 있게 돼요. 바로 판매되지는 않고 전문가가 직접 시작해요.` })}>풀기</ActButton>
            <ActButton danger onClick={() => act({ url: `services/${r.id}/delete`, title: '서비스를 삭제할까요?', button: '서비스 삭제', danger: true,
              text: `'${r.title}' 서비스가 마켓과 전문가의 내 서비스에서 사라져요. 되돌릴 수 없어요. 이미 시작한 외주는 그대로예요. 적은 이유는 사진과 함께 전문가에게 안내 창으로 떠요.` })}>삭제</ActButton>
          </span>
        ) : r.status !== 'DRAFT' && (
          <ActButton danger onClick={() => act({ url: `services/${r.id}/stop`, title: '서비스 판매를 멈출까요?', button: '판매 멈추기', danger: true,
            text: `'${r.title}' 서비스가 마켓에서 내려가요. 이미 시작한 외주는 그대로예요. 적은 이유는 사진과 함께 전문가에게 안내 창으로 떠요.` })}>멈추기</ActButton>
        )) },
      ]} />
  )
}

export function AdminRequestsPage() {
  return (
    <AdminList title={POSTS} tabs={POST_TABS} description="의뢰인이 올린 의뢰예요. 많이 신고된 것부터 보여요. 문제가 있으면 견적 받기를 멈출 수 있어요." name="requests"
      search="의뢰·의뢰인 이름으로 찾기" empty="아직 올라온 의뢰가 없어요."
      filters={[ALL, { value: 'OPEN', label: '견적 받는 중' }, { value: 'CLOSED', label: '견적 마감' }, { value: 'AWARDED', label: '전문가 선택 완료' }, { value: 'STOPPED', label: '관리자가 멈춤' }]}
      columns={[
        { label: '의뢰', wide: true, cell: (r) => <Two top={r.status === 'OPEN' && r.scope !== 'INVITED_ONLY' ? <Link to={`/market/requests/${r.id}`}>{r.title}</Link> : r.title} sub={labelOf(CATEGORIES, r.category)} /> },
        REPORTS,
        { label: '의뢰인', cell: (r) => r.clientName },
        { label: '상태', cell: (r) => <StatusBadge map={REQUEST_VIEW} value={r.stopped ? 'STOPPED' : requestStatusKey(r.status, r.contractStatus)} /> },
        { label: '예산', end: true, cell: (r) => <span className="num">{budgetText(r.budgetType, r.budgetMin, r.budgetMax)}</span> },
        { label: '받은 견적', end: true, cell: (r) => <span className="num">{r.quotes}</span> },
        date(),
        { label: '처리', end: true, cell: (r, act) => (r.stopped ? (
          <span className="ad-acts">
            <ActButton onClick={() => act({ url: `requests/${r.id}/release`, title: '의뢰를 풀까요?', button: '풀기',
              text: `'${r.title}' 의뢰를 의뢰인이 다시 열 수 있게 돼요.` })}>풀기</ActButton>
            <ActButton danger onClick={() => act({ url: `requests/${r.id}/delete`, title: '의뢰를 삭제할까요?', button: '의뢰 삭제', danger: true,
              text: `'${r.title}' 의뢰와 받은 견적이 사라져요. 되돌릴 수 없어요. 적은 이유는 사진과 함께 의뢰인에게 안내 창으로 떠요.` })}>삭제</ActButton>
          </span>
        ) : r.status !== 'AWARDED' && (
          <ActButton danger onClick={() => act({ url: `requests/${r.id}/stop`, title: '의뢰를 멈출까요?', button: '의뢰 멈추기', danger: true,
            text: `'${r.title}' 의뢰가 일거리 찾기에서 내려가고, 풀기 전에는 전문가를 고를 수 없어요. 적은 이유는 사진과 함께 의뢰인에게 안내 창으로 떠요.` })}>멈추기</ActButton>
        )) },
      ]} />
  )
}

const CONTRACT_COLUMNS = [
  { label: '외주', wide: true, cell: (r) => <Two top={r.title} sub={r.source === 'PACKAGE' ? '서비스 구매' : r.source === 'REQUEST' ? '의뢰' : '견적'} /> },
  { label: '의뢰인', cell: (r) => r.clientName },
  { label: '전문가', cell: (r) => r.workerName },
  { label: '상태', cell: (r) => (
    <span className="ad-pills">
      <StatusBadge map={CONTRACT_STATUS} value={r.waitingAccept ? 'WAITING' : r.status} />
      {r.disputed && <Link className="pill bad" to="/market/admin/inquiries?status=HELD">돈 멈춤</Link>}
      {r.late && <span className="pill warn">마감 지남</span>}
    </span>
  ) },
  { label: '확정한 단계', end: true, cell: (r) => <span className="num">{r.approved} / {r.steps}</span> },
  { label: '금액', end: true, cell: (r) => <span className="num">{won(r.amount)}</span> },
  date('createdAt', '시작일'),
]

export function AdminContractsPage() {
  return (
    <AdminList title="외주" description="마켓에서 시작된 모든 외주의 진행 상황이에요. 대화와 작업물 내용은 당사자만 볼 수 있어요." name="contracts"
      search="외주·의뢰인·전문가 이름으로 찾기" empty="아직 외주가 없어요."
      filters={[ALL, { value: 'PENDING_PAYMENT', label: '결제 대기' }, { value: 'WAITING', label: '수락 대기' }, { value: 'IN_PROGRESS', label: '진행 중' },
        { value: 'LATE', label: '마감 지남' }, { value: 'COMPLETED', label: '완료' }, { value: 'CANCELLED', label: '취소' }]}
      columns={CONTRACT_COLUMNS} />
  )
}

export function AdminReviewsPage() {
  return (
    <AdminList title={POSTS} tabs={POST_TABS} description="많이 신고된 리뷰부터 보여요. 욕설이나 허위 내용이 있는 리뷰를 숨길 수 있어요. 숨기면 별점 평균에서도 빠져요. 숨긴 리뷰는 다시 보이게 하거나 지울 수 있어요." name="reviews"
      search="리뷰 내용·이름으로 찾기" filterKey="filter" empty="아직 리뷰가 없어요."
      filters={[ALL, { value: 'LOW', label: '별점 2점 이하' }, { value: 'HIDDEN', label: '숨긴 리뷰' }]}
      columns={[
        { label: '별점', cell: (r) => <strong className="num ad-star" aria-label={`별점 ${r.rating}점`}>★ {r.rating}</strong> },
        { label: '리뷰', wide: true, cell: (r) => (
          <div className="ad-two">
            <p className="ad-text">{r.content || <span className="muted">내용 없이 별점만 남겼어요</span>}</p>
            {r.reply && <span className="muted small">전문가 답글: {r.reply}</span>}
            <span className="muted small">{r.contractTitle}</span>
          </div>
        ) },
        REPORTS,
        { label: '쓴 사람 → 전문가', cell: (r) => <Two top={r.clientName} sub={r.workerName} /> },
        { label: '상태', cell: (r) => (r.hidden ? <span className="pill bad">숨김</span> : <span className="pill good">보임</span>) },
        date('createdAt', '쓴 날'),
        { label: '처리', end: true, cell: (r, act) => (r.hidden ? (
          <span className="ad-acts">
            <ActButton onClick={() => act({ url: `reviews/${r.id}/show`, title: '리뷰를 다시 보일까요?', button: '다시 보이기',
              text: '프로필에 다시 보이고 별점 평균에도 들어가요. 적은 이유는 쓴 사람에게 알림으로 가요.' })}>다시 보이기</ActButton>
            <ActButton danger onClick={() => act({ url: `reviews/${r.id}/delete`, title: '리뷰를 삭제할까요?', button: '리뷰 삭제', danger: true,
              text: '목록에서 사라지고 다시 보이게 할 수 없어요. 같은 외주에 리뷰를 다시 쓸 수도 없어요. 적은 이유는 쓴 사람에게 안내 창으로 떠요.' })}>삭제</ActButton>
          </span>
        ) : (
          <ActButton danger onClick={() => act({ url: `reviews/${r.id}/hide`, title: '리뷰를 숨길까요?', button: '리뷰 숨기기', danger: true,
            text: '프로필과 별점 평균에서 빠져요. 적은 이유는 쓴 사람에게 안내 창으로 떠요.' })}>숨기기</ActButton>
        )) },
      ]} />
  )
}

const ACTION = {
  STOP: ['멈춤', 'bad'], RELEASE: ['풀기', 'good'], HIDE: ['숨김', 'bad'], SHOW: ['다시 보이기', 'good'], RESOLVE: ['문의 해결', 'accent'],
  WARN: ['경고', 'warn'], DISMISS: ['문제 없음', ''], DELETE: ['삭제', 'bad'],
}
const TARGET = { SERVICE: '서비스', REQUEST: '의뢰', REVIEW: '리뷰', DISPUTE: '외주', PROFILE: '프로필', MESSAGE: '메시지', THREAD: '대화방' }

export function AdminActionsPage() {
  return (
    <AdminList title="처리 기록" description="관리자가 멈추고, 풀고, 숨기고, 지우고, 처리한 일이 모두 남아요. 고치거나 지울 수 없어요." name="actions"
      empty="아직 처리한 일이 없어요."
      columns={[
        { label: '언제', cell: (r) => <span className="num">{formatFull(r.createdAt)}</span> },
        { label: '관리자', cell: (r) => r.adminName ?? <span className="muted">탈퇴한 관리자</span> },
        { label: '한 일', cell: (r) => <StatusBadge map={ACTION} value={r.action} /> },
        { label: '대상', cell: (r) => <Two top={r.targetLabel} sub={TARGET[r.targetType]} /> },
        { label: '이유', wide: true, cell: (r) => <p className="ad-text">{r.reason}</p> },
      ]} />
  )
}
