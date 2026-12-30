/**
 * 올리기 화면과 상세 화면이 같이 쓰는 이름표. 한쪽만 바꾸면 같은 칸을 다른 말로 부르게 돼요.
 */

/** 칸 이름 */
export const FIELD = {
  title: '제목',
  category: '카테고리',
  siteUrl: '사이트 링크',
  repoUrl: '저장소 링크',
  images: '사진',
  tools: '사용한 도구',
  models: '사용 모델',
  stacks: '기술 스택',
  effort: '생각 깊이 (effort)',
  plan: '요금제',
  costNote: '비용',
  durationNote: '걸린 시간',
  promptCount: 'AI 에게 시킨 전체 횟수',
  experience: '코딩 경험',
  workflow: '만든 순서',
  deployNote: '배포한 곳',
  envNames: '환경 변수 이름',
  stuckNote: '막혔던 곳',
  stuckBad: '안 됐던 프롬프트',
  stuckFixed: '고친 프롬프트',
  prompts: '프롬프트',
  setups: 'AI에게 준 설정',
  roles: '역할 나누기',
}

/** 역할 이름을 버튼으로 고를 때의 이름들. 올리기 화면이 써요 */
export const ROLE_NAMES = ['설계', '검수', '구현', '테스트', '조사', '확인']

/** [값, 이름표] — 고르는 칸의 순서이기도 해요 */
export const CATEGORIES = [['GAME', '게임'], ['WEBSITE', '웹사이트'], ['APP', '앱 · 도구'], ['ETC', '기타']]
export const EFFORTS = [['LOW', '낮음'], ['MEDIUM', '보통'], ['HIGH', '높음'], ['MAX', '최대']]
export const PLANS = [['SUBSCRIPTION', '구독'], ['API', 'API 사용량'], ['FREE', '무료']]
export const EXPERIENCES = [['FIRST', '처음이에요'], ['SOME', '몇 번 해 봤어요'], ['DEVELOPER', '개발자예요']]
export const SETUP_KINDS = [
  ['MCP', 'MCP'], ['SKILL', '스킬'], ['RULE_FILE', '규칙 파일'], ['SUBAGENT', '서브에이전트'],
  ['PLUGIN', '플러그인'], ['DESIGN_DOC', '설계 문서'], ['REFERENCE', '참고 자료'],
]

/** 신고 이유. 상세의 신고 창과 운영자 화면이 같이 써요 (글자는 docs/커뮤니티-신고-설계.md 1장) */
export const REPORT_REASONS = [['SPAM', '스팸 · 광고'], ['SECRET', '비밀 키 · 개인정보 노출'], ['ABUSE', '부적절한 내용'], ['OTHER', '기타']]

/** 콘테스트 상태. 콘테스트 화면 · 운영자 화면이 같이 써요 */
export const CONTEST_STATUSES = [['OPEN', '진행 중'], ['UPCOMING', '예정'], ['JUDGING', '심사 중'], ['ANNOUNCED', '발표됨']]

/** 값 → 이름표 */
export const nameOf = (pairs, value) => pairs.find(([v]) => v === value)?.[1]
