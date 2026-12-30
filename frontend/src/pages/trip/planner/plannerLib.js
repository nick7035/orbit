import { hhmm, nextStartTime } from '../tripCodes.js'

/** 일차별 색 (목록 번호와 지도 표시가 같은 색). 흰 글자가 잘 보이는 진한 색만 써요. 9일차부터는 다시 처음 색 */
export const DAY_COLORS = ['#1d4ed8', '#c2410c', '#15803d', '#a21caf', '#0e7490', '#b91c1c', '#6d28d9', '#854d0e']
const OUTSIDE_COLOR = '#475569' // 여행 기간 밖 날짜

export const dayColor = (index) => (index < 0 ? OUTSIDE_COLOR : DAY_COLORS[index % DAY_COLORS.length])

/** 계획과 지도를 나눌 때 각 칸이 이보다 좁아지지 않아요 (px). planner.css 의 .pl.is-sized 와 같은 값이에요 */
export const PLAN_MIN = 360
export const MAP_MIN = 280
export const SPLIT_W = 9 // 가운데 선

/** 계획 칸을 planPx 로 두려 할 때의 너비(%). 두 칸 모두 최소 너비를 지켜요 */
export function splitPercent(planPx, total) {
  if (!(total > 0)) return 60
  const px = Math.max(PLAN_MIN, Math.min(planPx, total - SPLIT_W - MAP_MIN))
  return Math.round((px / total) * 1000) / 10
}

/** 두 좌표 사이 직선 거리 (m) */
export function distanceM(a, b) {
  const rad = (d) => (d * Math.PI) / 180
  const dLat = rad(b.lat - a.lat)
  const dLng = rad(b.lng - a.lng)
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(rad(a.lat)) * Math.cos(rad(b.lat)) * Math.sin(dLng / 2) ** 2
  return Math.round(2 * 6371000 * Math.asin(Math.sqrt(h)))
}

/** 카카오맵 길찾기 주소 (이름에 쉼표가 있으면 주소가 깨져서 빼요) */
export function routeUrl(a, b) {
  const part = (p) => `${encodeURIComponent(p.name.replace(/[,/]/g, ' '))},${p.lat},${p.lng}`
  return `https://map.kakao.com/link/from/${part(a)}/to/${part(b)}`
}

/** 새 일정의 시작 시간: 그날 마지막 일정 뒤. 첫 일정이면 10:00, 자리가 없으면(자정 넘김) 시간 미정 */
export function freeStart(sameDay) {
  return sameDay.some((s) => s.startTime) ? nextStartTime(sameDay) || null : '10:00'
}

/** 일정 하나를 고칠 때 보내는 값 (바꿀 칸만 patch 로) */
export function stopBody(item, patch = {}) {
  return {
    day: item.day, startTime: hhmm(item.startTime) || null, durationMinutes: item.durationMinutes, title: item.title,
    placeName: item.placeName, placeId: item.placeId, kind: item.kind, kindLabel: item.kindLabel ?? null, memo: item.memo,
    ...patch,
  }
}

// 장소와 종류는 여러 칸이 한 묶음이에요 (서버 SchedulePatch 의 칸 이름)
const FIELD_OF = { place: 'place', placeId: 'place', placeName: 'place', kind: 'kind', kindLabel: 'kind' }

/** 바꾼 칸만 고치는 요청. 그 사이 팀원이 바꾼 다른 칸은 서버가 그대로 둬요 */
export function schedulePatch(item, patch) {
  return { changed: [...new Set(Object.keys(patch).map((k) => FIELD_OF[k] ?? k))], value: stopBody(item, patch) }
}

/** 화면을 먼저 바꿨다가 저장에 실패했을 때: 아직 그 값 그대로인 칸만 되돌려요 */
export function undoPatch(list, item, patch) {
  const keys = Object.keys(patch)
  return list.map((i) => (i.id === item.id && keys.every((k) => i[k] === patch[k])
    ? { ...i, ...Object.fromEntries(keys.map((k) => [k, item[k]])) } : i))
}

/** AI 도우미의 [AI 추천] 창을 열어요 (features/dm/ChatDock 이 들어요) */
export const OPEN_TRIP_AI = 'orbit:open-trip-ai'
export const openTripAi = () => window.dispatchEvent(new CustomEvent(OPEN_TRIP_AI))
