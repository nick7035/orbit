/** 기술 스택 고르기(SkillPicker.jsx)에 보여 줄 말: 분야마다 많이 쓰는 기술·도구. 검색에 걸리게 다들 쓰는 이름 하나로 적어요 */
const COMMON = {
  DEV_APP: ['React Native', 'Flutter', 'Kotlin', 'Swift', 'Java', 'Firebase', 'Spring', 'Node.js', 'MySQL', 'AWS'],
  DEV_WEB: ['React', 'Next.js', 'Vue', 'JavaScript', 'TypeScript', 'HTML·CSS', 'Spring', 'Node.js', 'Python', 'MySQL', 'PostgreSQL', 'AWS', '워드프레스'],
  DESIGN: ['Figma', 'Photoshop', 'Illustrator', 'Adobe XD', 'InDesign', 'Canva', 'Blender', 'Procreate'],
  DOC: ['PowerPoint', '한글', 'Word', 'Excel', 'Google Slides', 'Keynote', 'Canva', 'Notion'],
  VIDEO: ['Premiere Pro', 'After Effects', 'Final Cut Pro', 'DaVinci Resolve', 'CapCut', 'Photoshop', 'Blender'],
  MARKETING: ['인스타그램', '네이버 블로그', '유튜브', '메타 광고', '네이버 광고', '구글 광고', 'Google Analytics', 'Canva'],
}
export const MAX_SKILLS = 20 // 서버(ProfileService)와 같은 개수
export const MAX_SKILL_LENGTH = 50

const same = (a, b) => a.toLowerCase() === b.toLowerCase()
const ALL = [...new Set(Object.values(COMMON).flat())]

/** 고른 분야에서 많이 쓰는 것. 여러 분야면 이어 붙이고 겹치는 건 한 번만 */
export const commonSkills = (categories) => [...new Set(categories.flatMap((c) => COMMON[c] ?? []))]

/** 버튼으로 보일 전체: 많이 쓰는 것 + 목록에 없는데 내가 고른 것 */
export function skillOptions(categories, picked) {
  const common = commonSkills(categories)
  return [...common, ...picked.filter((p) => !common.some((c) => same(c, p)))]
}

export const hasSkill = (picked, skill) => picked.some((p) => same(p, skill))
export const toggleSkill = (picked, skill) => (hasSkill(picked, skill) ? picked.filter((p) => !same(p, skill))
  : picked.length < MAX_SKILLS ? [...picked, skill] : picked)

/** 직접 적은 말 넣기. 쉼표로 여러 개, 이미 고른 건 빼고, 목록에 있는 말이면 목록의 이름으로 (react → React) */
export function addSkills(picked, text) {
  return text.split(',').map((t) => t.trim().slice(0, MAX_SKILL_LENGTH)).filter(Boolean)
    .map((t) => ALL.find((s) => same(s, t)) ?? t)
    .reduce((list, t) => (hasSkill(list, t) ? list : toggleSkill(list, t)), picked)
}
