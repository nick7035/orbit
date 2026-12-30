import { useCallback, useState } from 'react'
import { getLoginUser } from '../../auth.js'

/**
 * 여행 대시보드 위젯 배치 (사람마다, 이 브라우저에 저장해요).
 *   layout = [{ id, w }]  보이는 위젯만, 보이는 순서대로. w 는 12칸 중 몇 칸인지.
 * 목록에 없는 위젯은 숨긴 위젯이에요.
 */

export const TRIP_WIDGETS = {
  hero: { label: '여행 표지', icon: 'image', w: 12 },
  ready: { label: '여행 준비', icon: 'checkCircle', w: 12 },
  statPlan: { label: '일정 수', icon: 'timeline', w: 3 },
  statPlace: { label: '저장한 장소', icon: 'star', w: 3 },
  statMoney: { label: '쓴 돈', icon: 'chart', w: 3 },
  statPack: { label: '준비물', icon: 'checklist', w: 3 },
  upcoming: { label: '다가오는 일정', icon: 'calendar', w: 4 },
  weather: { label: '날씨', icon: 'sun', w: 4 },
  photos: { label: '사진첩', icon: 'image', w: 4 },
  budget: { label: '예산', icon: 'chart', w: 6 },
  members: { label: '함께 가는 사람', icon: 'users', w: 6 },
}

/** 고를 수 있는 너비 (12칸 중) */
export const WIDTHS = [
  { w: 3, label: '1/4' },
  { w: 4, label: '1/3' },
  { w: 6, label: '1/2' },
  { w: 8, label: '2/3' },
  { w: 12, label: '전체' },
]

export const DEFAULT_LAYOUT = Object.entries(TRIP_WIDGETS).map(([id, d]) => ({ id, w: d.w }))

export function normalizeLayout(raw) {
  if (!Array.isArray(raw)) return null
  const seen = new Set()
  const out = []
  for (const item of raw) {
    const id = item?.id
    if (!TRIP_WIDGETS[id] || seen.has(id)) continue
    seen.add(id)
    const w = WIDTHS.some((o) => o.w === item.w) ? item.w : TRIP_WIDGETS[id].w
    out.push({ id, w })
  }
  return out
}

const keyOf = (userId, teamId) => `orbit.tripDash.v1.${userId ?? 'guest'}.${teamId}`

function read(key) {
  try {
    return normalizeLayout(JSON.parse(localStorage.getItem(key) || 'null'))
  } catch {
    return null // 저장값이 깨졌거나 저장이 막힌 브라우저
  }
}

/** [layout, save(next), reset()] */
export function useTripDashLayout(teamId) {
  const key = keyOf(getLoginUser()?.id, teamId)
  const [state, setState] = useState(() => ({ key, layout: read(key) ?? DEFAULT_LAYOUT }))
  // 다른 팀으로 바뀌면 그 팀의 배치를 다시 읽어요
  const current = state.key === key ? state : { key, layout: read(key) ?? DEFAULT_LAYOUT }
  if (current !== state) setState(current)

  const save = useCallback((next) => {
    const clean = normalizeLayout(next) ?? DEFAULT_LAYOUT
    try {
      localStorage.setItem(key, JSON.stringify(clean))
    } catch {
      // 저장이 막힌 브라우저: 이번 화면에서만 바뀌어요
    }
    setState({ key, layout: clean })
  }, [key])

  const reset = useCallback(() => {
    try {
      localStorage.removeItem(key)
    } catch {
      // 무시
    }
    setState({ key, layout: DEFAULT_LAYOUT })
  }, [key])

  return [current.layout, save, reset]
}
