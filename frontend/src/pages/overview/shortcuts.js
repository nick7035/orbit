import { visibleMenus } from '../../teamMenus.js'

/** 바로가기 위젯에 버튼으로 넣을 수 있는 화면. 팀에서 켠 메뉴 + 팀 밖의 자주 가는 화면 */
const EXTRAS = [
  { key: 'settings', label: '팀 설정', icon: 'settings', to: (teamId) => `/teams/${teamId}/settings` },
  { key: 'my-teams', label: '내 팀 관리', icon: 'users', to: () => '/teams' },
  // 마켓은 따로 떨어진 웹 페이지라 새 창으로 열려요 (widgets.jsx 의 openShortcut)
  { key: 'market', label: '마켓으로 가기', icon: 'tag', to: () => '/market' },
  { key: 'me', label: '내 정보', icon: 'user', to: () => '/me' },
  { key: 'notifications', label: '알림 설정', icon: 'bell', to: () => '/notifications/settings' },
]

export function shortcutCatalog(team, teamId) {
  return [
    ...visibleMenus(team).map((m) => ({ key: m.key, label: m.label, icon: m.icon, to: `/teams/${teamId}/${m.key}`, team: true })),
    ...EXTRAS.map((m) => ({ ...m, to: m.to(teamId), team: false })),
  ]
}

/** 고른 순서대로. 고른 적이 없으면(keys 없음) 팀 메뉴 전부. 팀에서 꺼 둔 메뉴는 건너뛰어요 */
export function chosenShortcuts(catalog, keys) {
  if (!keys) return catalog.filter((m) => m.team)
  return keys.map((key) => catalog.find((m) => m.key === key)).filter(Boolean)
}
