/**
 * 의뢰의 자세한 질문 (12/29): 견적을 내는 데 꼭 필요한 것만. 질문으로 쓰기(RequestChat)와 양식(BriefFields)이 같이 써요.
 * 답은 의뢰에 [{ key, label, value }] 로 저장돼서 전문가에게 표(한눈에 보기)로 보여요. 설명 글에는 섞지 않아요.
 *   label  표에 보일 이름    ask  질문    options  버튼 (글자 그대로가 답이거나 [버튼, 답])
 *   own    직접 적기 칸의 안내 (없으면 버튼만)    many  여러 개 고르기
 * 의뢰인이 모르는 것이 많아서 어느 질문이든 "잘 모르겠어요" 로 넘어갈 수 있어요.
 */
export const UNKNOWN = '아직 몰라요'
const DONT_KNOW = ['잘 모르겠어요', UNKNOWN]
export const FIX = '있는 것 고치기'
const DEV = ['DEV_APP', 'DEV_WEB']

const KIND = { key: 'kind', label: '하는 일', ask: '새로 만드는 일이에요, 아니면 있는 걸 고치는 일이에요?', options: [['새로 만들어요', '새로 만들기'], ['있는 걸 고쳐요', FIX], DONT_KNOW] }
const READY = { key: 'ready', label: '준비 상태', ask: '지금 어디까지 준비됐어요?', options: ['생각만 있어요', '간단히 정리했어요', '문서가 있어요'] }
/** 기술은 버튼을 고르거나 SkillPicker 를 열어요. 고치는 일이면 지금 쓰는 기술을 물어요 (견적에 중요해요) */
const TECH = { key: 'tech', label: '꼭 쓸 기술', ask: '꼭 써야 하는 기술이 있나요?', options: ['전문가에게 맡길래요'], skills: true }
const TECH_FIX = { ...TECH, label: '지금 쓰는 기술', ask: '지금 어떤 기술로 만들어져 있나요?', options: [DONT_KNOW] }

const DETAILS = {
  DEV: [
    { key: 'screens', label: '화면 수', ask: '화면은 몇 개쯤 필요하세요?', options: ['1~3개', '4~10개', '10개 넘게', DONT_KNOW] },
    { key: 'design', label: '디자인', ask: '디자인은 준비돼 있나요?', options: ['완성된 디자인이 있어요', '참고할 곳만 있어요', '디자인도 맡길래요', DONT_KNOW] },
  ],
  DESIGN: [
    { key: 'place', label: '쓸 곳', ask: '어디에 쓰실 건가요?', options: ['온라인', '인쇄물', '간판·매장', '여러 곳'], own: '다른 곳이면 적어 주세요' },
    { key: 'mood', label: '원하는 느낌', ask: '어떤 느낌이면 좋겠어요?', options: ['따뜻하게', '깔끔하게', '고급스럽게', '귀엽게', '전문가에게 맡길래요'], own: '원하는 느낌을 적어 주세요' },
    { key: 'files', label: '받을 파일', ask: '어떤 파일로 받고 싶으세요? 여러 개 골라도 돼요.', options: ['AI', 'PSD', 'Figma', 'PNG·PDF'], many: true },
  ],
  DOC: [
    { key: 'pages', label: '분량', ask: '몇 장쯤 되나요?', options: ['10장까지', '11~20장', '20장 넘게', DONT_KNOW] },
    { key: 'script', label: '원고', ask: '들어갈 내용은 준비돼 있나요?', options: ['내용은 다 썼어요', '자료만 있어요', '내용도 맡길래요'] },
    { key: 'files', label: '받을 파일', ask: '어떤 파일로 받고 싶으세요? 여러 개 골라도 돼요.', options: ['PPT', '한글', 'Word', 'PDF'], many: true },
  ],
  VIDEO: [
    { key: 'length', label: '영상 길이', ask: '영상 길이는 어느 정도예요?', options: ['1분까지', '1~5분', '5분 넘게', DONT_KNOW] },
    { key: 'source', label: '촬영본', ask: '찍어 둔 영상이 있나요?', options: ['다 찍어 뒀어요', '일부만 있어요', '촬영도 맡길래요'] },
    { key: 'upload', label: '올릴 곳', ask: '어디에 올리실 건가요?', options: ['유튜브', '인스타그램·쇼츠', '행사·매장'], own: '다른 곳이면 적어 주세요' },
    { key: 'files', label: '받을 파일', ask: '어디까지 받고 싶으세요?', options: ['완성 영상만', '편집 원본까지', DONT_KNOW] },
  ],
  MARKETING: [
    { key: 'channel', label: '채널', ask: '어디에 알리고 싶으세요?', options: ['인스타그램', '네이버 블로그', '유튜브', '전문가와 정할래요'], own: '다른 곳이면 적어 주세요' },
    { key: 'term', label: '기간', ask: '얼마 동안 하고 싶으세요?', options: ['한 번만', '한 달', '꾸준히', DONT_KNOW] },
  ],
}

/** 이 분야에서 물어볼 것 (차례대로). brief 는 지금까지 답한 것: 고치는 일이면 기술 질문이 바뀌어요 */
export function briefQuestions(category, brief = []) {
  const dev = DEV.includes(category)
  const fixing = brief.find((b) => b.key === 'kind')?.value === FIX
  return [
    ...(category === 'MARKETING' ? [] : [KIND]),
    ...(DETAILS[dev ? 'DEV' : category] ?? []),
    ...(dev ? [fixing ? TECH_FIX : TECH] : []),
    READY,
  ]
}

/** 버튼 글자와 저장되는 답 */
export const optionOf = (o) => (Array.isArray(o) ? { text: o[0], value: o[1] } : { text: o, value: o })
export const answerOf = (brief, key) => brief.find((b) => b.key === key)?.value
export const manyOf = (value) => (value && value !== UNKNOWN ? value.split(', ') : [])

/** 답 하나 넣기 (빈 답이면 빼기). 새로 만들기 ↔ 고치기를 바꾸면 기술 질문이 달라져서 그 답은 비워요 */
export function putAnswer(brief, q, value) {
  const turned = q.key === 'kind' && (answerOf(brief, 'kind') === FIX) !== (value === FIX)
  const rest = brief.filter((b) => b.key !== q.key && !(turned && b.key === 'tech'))
  return value ? [...rest, { key: q.key, label: q.label, value }] : rest
}

/** 올리기 전에: 이 분야의 질문만, 물어본 순서대로, 지금 이름으로. 기술을 안 묻는 분야면 기술도 비워요 */
export function tidyBrief(category, brief, skills) {
  const qs = briefQuestions(category, brief)
  return {
    brief: qs.flatMap((q) => {
      const value = q.skills && skills.length ? skills.join(', ').slice(0, 300) : answerOf(brief, q.key)
      return value ? [{ key: q.key, label: q.label, value }] : []
    }),
    skills: qs.some((q) => q.skills) ? skills : [],
  }
}
