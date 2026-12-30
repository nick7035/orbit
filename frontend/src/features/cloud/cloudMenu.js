/** 우클릭 메뉴: 어떤 항목을 어떤 순서로 보여 줄지 (사람마다 브라우저에 저장) */
export const MENU_ITEMS = [
  { key: 'open', label: '미리보기', icon: 'eye' },
  { key: 'info', label: '파일 정보', icon: 'file' },
  { key: 'ai', label: 'AI 요약', icon: 'sparkles' },
  { key: 'download', label: '내려받기', icon: 'download' },
  { key: 'link', label: '링크 복사', icon: 'link' },
  { key: 'favorite', label: '즐겨찾기', icon: 'star' },
  { key: 'share', label: '채팅방에 공유…', icon: 'chat' },
  { key: 'shareMeeting', label: '회의 채팅방에 공유', icon: 'video' },
  { key: 'rename', label: '이름 바꾸기', icon: 'edit' },
  { key: 'move', label: '다른 폴더로 옮기기…', icon: 'folder' },
  { key: 'select', label: '선택', icon: 'checkCircle' },
  { key: 'trash', label: '삭제 (휴지통으로)', icon: 'trash', danger: true },
]
const KEY = 'orbit.cloud.menu'
const defaults = () => MENU_ITEMS.map((i) => ({ key: i.key, on: true }))

export function loadMenuConfig() {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) || 'null')
    if (!Array.isArray(saved)) return defaults()
    const known = new Set(MENU_ITEMS.map((i) => i.key))
    const out = saved.filter((s) => s && known.has(s.key)).map((s) => ({ key: s.key, on: s.on !== false }))
    // 새로 생긴 항목은 기본 자리에 끼워 넣어요
    defaults().forEach((d, i) => { if (!out.some((o) => o.key === d.key)) out.splice(i, 0, d) })
    return out
  } catch {
    return defaults()
  }
}

export function saveMenuConfig(cfg) {
  try { localStorage.setItem(KEY, JSON.stringify(cfg)) } catch { /* 저장이 막혀도 이번 화면에서는 바뀌어요 */ }
}
export const resetMenuConfig = () => defaults()
