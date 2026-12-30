import { get, post } from '../../../api.js'

/** 마켓 관리자 API. 서버: backend/.../market/admin/MarketAdminController.java (설정의 관리자 이메일만 쓸 수 있어요) */
const base = '/api/market/admin'

export const fetchAdminMe = () => get(`${base}/me`)
export const fetchAdminSummary = () => get(`${base}/summary`)

/** 목록 한 쪽: { items, total, page, size }. 빈 조건은 빼고 보내요 */
export const fetchAdminList = (name, params = {}) => {
  const q = new URLSearchParams(Object.entries(params).filter(([, v]) => v !== '' && v != null))
  return get(`${base}/${name}${q.size ? `?${q}` : ''}`)
}

/** 처리하기. act: 'services/3/stop' 처럼. 이유는 꼭 적어요 */
export const doAdminAction = (act, reason) => post(`${base}/${act}`, { reason })

/** 문의에 답변하기 */
export const answerInquiry = (id, answer) => post(`${base}/inquiries/${id}/answer`, { answer })

/** 신고 처리하기. result: WARN 경고 · STOP 멈추기 · HIDE 숨기기 · DISMISS 문제 없음 */
export const handleReport = (id, result, note) => post(`${base}/reports/${id}/handle`, { result, note })
