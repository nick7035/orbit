/**
 * 팀 사이드바 메뉴 (기본 순서). 키는 주소(/teams/{id}/{key})와 같아요.
 * "팀 현황"·"팀 설정" 은 항상 보여서 여기에 없어요. 서버의 TeamMenus.java 와 맞춰 주세요.
 */
export const MENUS = [
  { key: 'board', label: '할 일 보드', icon: 'board' },
  { key: 'chat', label: '팀 대화', icon: 'chat' },
  { key: 'cloud', label: '팀 클라우드', icon: 'cloud' },
  { key: 'calendar', label: '캘린더', icon: 'calendar' },
  { key: 'code', label: '실시간 코딩', icon: 'code' },
  { key: 'meeting', label: '회의실', icon: 'video' },
  { key: 'reports', label: '주간 리포트', icon: 'note' },
  { key: 'contribution', label: '기여도', icon: 'chart' },
]

/**
 * 여행 팀(template = TRAVEL) 전용 메뉴. 서버의 TeamMenus.TRAVEL 과 같은 순서예요.
 * 팀 대화·캘린더는 기존 화면을 그대로 써요. 팀 클라우드 대신 여행 사진첩을 써요
 * (팀 대화 첨부 파일은 메뉴에 없어도 /teams/{id}/cloud 주소로 그대로 열려요).
 */
export const TRAVEL_MENUS = [
  { key: 'itinerary', label: '여행 계획', icon: 'timeline' },
  { key: 'places', label: '장소 찾기', icon: 'search' },
  { key: 'map', label: '지도', icon: 'pin' },
  { key: 'expenses', label: '여행 경비', icon: 'chart' },
  { key: 'packing', label: '준비물', icon: 'checklist' },
  { key: 'favorites', label: '즐겨찾기', icon: 'star' },
  { key: 'photos', label: '사진첩', icon: 'image' },
  ...MENUS.filter((m) => ['chat', 'calendar'].includes(m.key)),
]

/**
 * 개인 공간(혼자 쓰는 팀) 메뉴. 서버의 TeamMenus.PERSONAL 과 같은 순서예요.
 * 혼자라 팀 대화 · 회의실 · 주간 리포트 · 기여도는 없어요 (켜는 곳도 없어요)
 */
export const PERSONAL_KEYS = ['board', 'docs', 'cloud', 'calendar', 'code']
/** 문서는 개인 공간에만 있어요. MENUS 에 넣으면 모든 팀에 켜져서 따로 둬요 */
const DOCS = { key: 'docs', label: '문서', icon: 'note' }
export const PERSONAL_MENUS = PERSONAL_KEYS.map((key) => {
  const def = key === 'docs' ? DOCS : MENUS.find((m) => m.key === key)
  // 혼자 쓰는 공간이라 "팀" 을 뗀 이름 (팀 클라우드 → 클라우드)
  return key === 'cloud' ? { ...def, label: '클라우드' } : def
})

/** 개인 공간이면 "팀" 대신 쓰는 이름: spaceText(team, '팀 설정', '개인 공간 설정') */
export const spaceText = (team, teamText, personalText) => (team?.personal ? personalText : teamText)

/** 여행 메뉴 키 (주소 확인용) */
export const TRAVEL_KEYS = TRAVEL_MENUS.filter((m) => !MENUS.includes(m)).map((m) => m.key)

/**
 * 끄거나 숨길 수 없는 고정 메뉴 (순서는 바꿀 수 있어요). 팀 대화에 올린 파일은 팀 클라우드에서 열려서 함께 고정해요.
 * 서버의 TeamMenus.FIXED 와 맞춰 주세요.
 */
export const FIXED_KEYS = ['board', 'chat', 'cloud']

export function isFixedMenu(key) {
  return FIXED_KEYS.includes(key)
}

/** 템플릿에 맞는 메뉴 목록 (개인 공간 · 여행 팀이 아니면 기존 MENUS) */
export function menuDefsFor(template, personal = false) {
  if (personal) return PERSONAL_MENUS
  return template === 'TRAVEL' ? TRAVEL_MENUS : MENUS
}

/** 개인 공간에는 없는 메뉴인지 (팀 대화 · 회의실 · 주간 리포트 · 기여도). team 은 내 팀 목록의 한 줄 */
export function isPersonalOut(team, key) {
  return !!team?.personal && MENUS.some((m) => m.key === key) && !PERSONAL_KEYS.includes(key)
}

/** 키로 메뉴 찾기 (여행 · 개인 공간 메뉴 포함) */
export function findMenu(key) {
  return [...MENUS, ...TRAVEL_MENUS, DOCS].find((m) => m.key === key)
}

/** 팀에서 정한 순서·켜기 상태. 정보가 없으면 전부 켜진 기본 순서예요 */
export function teamMenus(team) {
  if (!team?.menus) return menuDefsFor(team?.template, team?.personal).map((def) => ({ ...def, on: true }))
  return team.menus.flatMap(({ key, on }) => {
    const def = (team?.personal && PERSONAL_MENUS.find((m) => m.key === key)) || findMenu(key)
    // 개인 공간에 없는 메뉴는 서버가 빼서 주지만, 예전 서버가 줘도 보이지 않게 한 번 더 걸러요
    return def && !isPersonalOut(team, key) ? [{ ...def, on: on || isFixedMenu(key) }] : []
  })
}

/** 내 화면에 보일 메뉴: 팀에서 켰고, 내가 숨기지 않은 것 */
export function visibleMenus(team) {
  return teamMenus(team).filter((m) => m.on && (isFixedMenu(m.key) || !team?.hiddenMenus?.includes(m.key)))
}

/** 여행 팀에서 "여행 계획" 화면 안에 들어 있거나 거기서 여는 메뉴. 사이드바에는 따로 안 보여요 */
export const IN_PLAN_KEYS = ['places', 'map', 'expenses', 'packing', 'favorites', 'calendar']

/** 여행 계획 하나로 모아 보는 팀인지 (여행 계획을 끄거나 숨겼으면 예전처럼 메뉴를 다 보여서 길이 막히지 않게 해요) */
export function usesTripPlan(team) {
  return team?.template === 'TRAVEL' && visibleMenus(team).some((m) => m.key === 'itinerary')
}

/** 사이드바에 보일 메뉴 */
export function sidebarMenus(team) {
  const menus = visibleMenus(team)
  return usesTripPlan(team) ? menus.filter((m) => !IN_PLAN_KEYS.includes(m.key)) : menus
}

/** 사이드바에서 불을 켤 메뉴: 여행 경비·지도처럼 여행 계획에서 연 화면이면 여행 계획 */
export function sidebarKey(team, section) {
  return usesTripPlan(team) && IN_PLAN_KEYS.includes(section) ? 'itinerary' : section
}

/** 팀에서 꺼 둔 메뉴인지 (개인 공간에 없는 메뉴도 꺼진 것으로 봐요: 주소로 바로 들어와도 안내를 보여요) */
export function isMenuOff(team, key) {
  return isPersonalOut(team, key) || teamMenus(team).some((m) => m.key === key && !m.on)
}
