import { formatFull } from '../../../format.js'
import InquiryPhotos from '../inquiry/InquiryPhotos.jsx'
import { inquiryLabel, inquiryState } from '../inquiry/inquiryText.js'
import '../inquiry/inquiry.css'
import { answerInquiry } from './adminApi.js'
import { ActButton, AdminList, Two } from './AdminParts.jsx'

/**
 * 문의 사항 (/market/admin/inquiries): 돈이 멈춘 것, 답변 전인 것, 끝난 것 순서예요.
 * 외주에서 보낸 문의 중 자동 확정을 멈춘 것은 답변해도 그대로 멈춰 있고, 해결하기를 눌러야 풀려요.
 */
export default function AdminInquiriesPage() {
  return (
    <AdminList title="문의 사항" description="마켓과 전문가 화면에서 들어온 문의예요. 돈이 멈춘 문의, 오래 기다린 문의부터 보여요." name="inquiries"
      search="제목·내용·이름·외주로 찾기" empty="들어온 문의가 없어요."
      filters={[{ value: '', label: '전체' }, { value: 'HELD', label: '돈이 멈춤' }, { value: 'OPEN', label: '처리할 문의' }, { value: 'ANSWERED', label: '끝난 문의' }]}
      columns={[
        { label: '종류', cell: (r) => <Two top={inquiryLabel(r.category)} sub={r.role === 'WORKER' ? '전문가 화면' : '마켓 화면'} /> },
        { label: '문의', wide: true, cell: (r) => (
          <div className="ad-two">
            <strong>{r.title}</strong>
            {r.contract && <span className="muted small">{fromContract(r)}</span>}
            <p className="ad-text ad-clip">{r.body}</p>
            {r.images.length > 0 && <span className="muted small">사진 {r.images.length}장</span>}
            {r.answer && <p className="ad-text ad-answer"><b>{r.answeredBy ?? '관리자'}</b> <span className="muted small">{formatFull(r.answeredAt)}</span><br />{r.answer}</p>}
          </div>
        ) },
        { label: '보낸 사람', cell: (r) => <Two top={r.userName} sub={r.email} /> },
        { label: '보낸 때', cell: (r) => <span className="muted num">{formatFull(r.createdAt)}</span> },
        { label: '상태', cell: (r) => { const [label, tone] = inquiryState(r); return <span className={`pill ${tone}`}>{label}</span> } },
        { label: '처리', end: true, cell: (r, act) => {
          const { held, solved, disputeId, title } = r.contract ?? {}
          return (
            <span className="ad-acts">
              {held && (
                <ActButton onClick={() => act({ url: `disputes/${disputeId}/resolve`, title: '해결할까요?', button: '해결하고 풀기', field: '확인한 내용과 결정', detail: <Question r={r} />,
                  placeholder: '의뢰인과 전문가 모두에게 그대로 보여요',
                  text: `'${title}' 외주의 자동 확정이 다시 시작돼요. 확인 기한이 지났어도 하루는 남겨 둬요. 환불이나 지급은 자동으로 되지 않아요.` })}>해결하기</ActButton>
              )}
              {r.answer || solved ? (
                <button type="button" className="btn btn-sm btn-secondary" onClick={() => act({ title: r.title, detail: <Question r={r} />, readOnly: true })}>보기</button>
              ) : (
                <ActButton onClick={() => act({ title: r.title, detail: <Question r={r} />, button: '답변 보내기', field: '답변', max: 2000, rows: 7,
                  text: held ? '답변만 보내요. 돈은 해결하기를 누를 때까지 멈춰 있어요.' : undefined,
                  placeholder: '문의한 사람에게만 보여요. 보낸 뒤에는 고칠 수 없어요', send: (text) => answerInquiry(r.id, text) })}>답변하기</ActButton>
              )}
            </span>
          )
        } },
      ]} />
  )
}

const fromContract = ({ contract }) => [contract.title, contract.step].filter(Boolean).join(' · ')

function Question({ r }) {
  return (
    <div className="ad-question">
      <span className="muted small">{inquiryLabel(r.category)} · {r.userName} · {formatFull(r.createdAt)}</span>
      {r.contract && <strong>{fromContract(r)}</strong>}
      <p className="ad-text">{r.body}</p>
      {r.images.length > 0 && <div className="iq-photos"><InquiryPhotos urls={r.images} /></div>}
      {r.answer && <p className="ad-text ad-answer"><b>답변</b><br />{r.answer}</p>}
    </div>
  )
}
