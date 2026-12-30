/**
 * 의뢰인을 돕는 계산들 (12/17 의뢰인 기능 추천). 서버에 따로 묻지 않고 받은 값으로 계산해요.
 *   timeLeft       자동 승인까지 남은 시간 글
 *   trustOf        지원한 곳의 신뢰 지표 (납기 준수율 · 별점 · 완료 외주)
 */

/** 자동 승인까지 남은 시간: { text: '2일 5시간', urgent: 하루 안 } (지났으면 null) */
export function timeLeft(at, now = Date.now()) {
  if (!at) return null
  const ms = new Date(at).getTime() - now
  if (ms <= 0) return null
  const h = Math.floor(ms / 3600e3)
  const text = h >= 24 ? `${Math.floor(h / 24)}일 ${h % 24}시간` : h >= 1 ? `${h}시간 ${Math.floor((ms % 3600e3) / 60e3)}분` : `${Math.max(1, Math.floor(ms / 60e3))}분`
  return { text, urgent: ms < 24 * 3600e3 }
}

/**
 * 지원한 곳의 신뢰 지표. stats = { verifiedProjects, completedContracts, approvedMilestones, onTimeMilestones, reviewCount, avgRating }
 * 결과 { onTimePct(없으면 null), rating, tags: [{ text, tone }] }
 */
export function trustOf(stats) {
  const s = stats ?? {}
  const onTimePct = s.approvedMilestones > 0 ? Math.round((s.onTimeMilestones / s.approvedMilestones) * 100) : null
  const rating = s.avgRating != null ? Number(s.avgRating) : null
  const tags = []
  if (onTimePct != null && onTimePct >= 90 && s.approvedMilestones >= 3) tags.push({ text: '납기를 잘 지켜요', tone: 'good' })
  if (rating != null && rating >= 4.5 && s.reviewCount >= 2) tags.push({ text: '리뷰가 좋아요', tone: 'good' })
  if (s.verifiedProjects >= 3) tags.push({ text: 'Orbit 작업 많음', tone: 'accent' })
  if (!s.completedContracts) tags.push({ text: '마켓 외주는 처음', tone: '' })
  if (onTimePct != null && onTimePct < 70 && s.approvedMilestones >= 3) tags.push({ text: '납기가 늦은 적 있어요', tone: 'warn' })
  return { onTimePct, rating, tags }
}

/** 지원 비교에서 가장 싼 곳·빠른 곳·수정 많이 해 주는 곳 표시: id → ['가장 저렴', …] */
export function bestOf(apps) {
  const out = {}
  if (!apps || apps.length < 2) return out
  const mark = (pick, label) => {
    const best = pick(apps)
    const hits = apps.filter((a) => pick([a]) === best)
    if (hits.length === apps.length) return // 모두 같으면 표시하지 않아요
    hits.forEach((a) => { (out[a.id] ??= []).push(label) })
  }
  mark((xs) => Math.min(...xs.map((a) => a.price)), '가장 저렴')
  mark((xs) => Math.min(...xs.map((a) => a.days)), '가장 빠름')
  mark((xs) => Math.max(...xs.map((a) => a.revisions)), '수정 가장 많이')
  return out
}
