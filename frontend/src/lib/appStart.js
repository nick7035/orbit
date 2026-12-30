// 데스크톱 앱의 "AI로 시작": 고를 수 있는 도구와 결과 문구. 커뮤니티와 클라우드가 같이 써요

/** id 는 앱(desktop/src/tools.js)과 같은 이름 */
export const START_TOOLS = [
  { id: 'claude', name: 'Claude Code' },
  { id: 'codex', name: 'Codex' },
  { id: 'agy', name: 'Antigravity (agy)' },
]

/** 이 앱에서 켤 수 있는 도구. 0.3.1 은 목록을 알려 주지 않고 무엇을 넘겨도 Claude 를 켜요 */
export function startTools(launch) {
  if (!launch?.start) return []
  const known = Array.isArray(launch.tools) ? launch.tools : ['claude']
  return START_TOOLS.filter((tool) => known.includes(tool.id))
}

/** 앱이 알려 준 실패 이유. CANCELLED 는 아무 말 없이 원래대로 */
const REASONS = {
  CANCELLED: '',
  DENIED: '취소했어요',
  BUSY: '앱 확인창을 먼저 닫아 주세요',
  TOO_MANY: '터미널 창은 4개까지 열 수 있어요',
  NOT_FOUND: '지금은 볼 수 없는 설계도예요',
  NETWORK: '설계도를 받지 못했어요. 잠시 뒤에 다시 해 주세요',
  BAD_BUNDLE: '설계도 파일을 확인하지 못해서 멈췄어요',
  WRITE_FAILED: '폴더를 만들지 못했어요. 다른 위치를 골라 주세요',
}
const UNKNOWN = '시작하지 못했어요. 잠시 뒤에 다시 해 주세요'
const started = (name) => `터미널 창에서 이어서 진행해 주세요. ${name} 가 이 폴더를 믿는지 물으면 내용을 확인하고 골라 주세요. `
  + "첫 문장이 안 보이면 '시작하기.md 를 읽고 시작해 줘'라고 입력해 주세요"

/** 앱의 답({ ok, reason } 또는 null) → 화면에 적을 글. 취소면 빈 글 */
export function startMessage(reply, name = 'Claude Code') {
  return reply?.ok ? started(name) : REASONS[reply?.reason] ?? UNKNOWN
}
