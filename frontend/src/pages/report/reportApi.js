import { api } from '../../api.js'

/**
 * 주간 리포트 API (backend com.orbit.report). 설계: docs/주간리포트.md
 *   GET /api/teams/{teamId}/reports            목록 (최신 주부터, 요약만)
 *   GET /api/teams/{teamId}/reports/{id}       리포트 하나
 *   GET /api/teams/{teamId}/reports/preview    이번 주 미리 보기 (저장 안 됨)
 *
 * 화면이 쓰기 편하게 두 가지만 바꿔요.
 * - 미리 보기의 id 는 'preview' (서버는 null 이에요)
 * - 목표 상태는 소문자 done / missed / pending (서버는 DONE / MISSED / PENDING)
 */

export function fetchReports(teamId) {
  return api(`/api/teams/${teamId}/reports`)
}

export async function fetchReport(teamId, id) {
  // 주소창의 ?week= 값이 그대로 오니 숫자 id 만 받아요 (?week=../dashboard 같은 값이 다른 API 로 가지 않게)
  if (id !== 'preview' && !/^\d+$/.test(String(id))) throw new Error('그 주의 리포트를 찾을 수 없어요.')
  const r = await api(`/api/teams/${teamId}/reports/${id === 'preview' ? 'preview' : encodeURIComponent(id)}`)
  return {
    ...r,
    id: r.preview ? 'preview' : r.id,
    content: {
      ...r.content,
      goal: {
        ...r.content?.goal,
        items: (r.content?.goal?.items ?? []).map((g) => ({ ...g, status: g.status?.toLowerCase() })),
      },
    },
  }
}
