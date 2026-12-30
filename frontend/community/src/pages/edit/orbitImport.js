/**
 * "Orbit 팀에서 가져오기": 고른 것을 올리기 화면의 빈 칸에 넣을 값으로 바꿔요. (채우는 것은 aiFill.js 의 fillEmpty)
 */
import { MAX } from './form.js'

/** 'YYYY-MM-DD' → [년, 월, 일]. new Date() 는 시간대 때문에 하루 밀릴 수 있어서 글자로 읽어요 */
const parts = (date) => date.split('-').map(Number)

/** { from, to, days } → '약 2주 (12/1 ~ 12/14)' */
export function periodText({ from, to, days }) {
  const length = days <= 1 ? '하루' : days < 14 ? `${days}일` : days < 60 ? `약 ${Math.round(days / 7)}주` : `약 ${Math.round(days / 30)}개월`
  const [fromYear, fromMonth, fromDay] = parts(from)
  const [toYear, toMonth, toDay] = parts(to)
  const range = days <= 1
    ? `${fromMonth}/${fromDay}`
    : fromYear === toYear
      ? `${fromMonth}/${fromDay} ~ ${toMonth}/${toDay}`
      : `${fromYear}.${fromMonth}.${fromDay} ~ ${toYear}.${toMonth}.${toDay}`
  const text = `${length} (${range})`
  return text.length > MAX.durationNote ? length : text
}

/** 고른 카드의 제목이나 체크리스트에 이어서 번호를 붙여요. */
export function workflowOf(cards, picked) {
  const chosen = cards.filter((card) => picked.cards.has(card.number))
  const hasSteps = chosen.some((card) => card.steps?.length)
  const useSteps = picked.useSteps ?? picked.cards.size === 1
  let text = ''
  let count = 0
  for (const card of chosen) {
    const lines = useSteps && card.steps?.length ? card.steps : [card.title]
    for (const line of lines) {
      const title = line.replace(/\s*[\r\n]+\s*/g, ' ').trim()
      if (!title) continue
      const next = `${text}${count ? '\n' : ''}${count + 1}. ${title}`
      if (next.length > MAX.workflow) {
        return { text, note: `작업 순서가 길어서 앞 ${count}개만 넣었어요.`, hasSteps, useSteps }
      }
      text = next
      count++
    }
  }
  return { text, note: '', hasSteps, useSteps }
}

// aiFill.js 의 toValues · MdFileButton 과 같게 정리해요. 같은 파일을 두 번 채워도 중복으로 붙지 않게
const clean = (content) => (content ?? '').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').trimEnd()

/**
 * 불러온 결과(data)와 고른 것(picked) → fillEmpty 에 넣을 값.
 * 고르지 않은 글자 칸은 '', 목록은 [] 예요
 */
export function importValues(data, picked) {
  return {
    repoUrl: picked.repo && data.repo ? data.repo.url : '',
    stacks: data.stacks.filter((s) => picked.stacks.has(s)),
    workflow: workflowOf(data.cards, picked).text,
    durationNote: picked.period && data.period ? periodText(data.period) : '',
    prompts: [],
    setups: data.setups
      .filter((s) => !s.tooLarge && picked.setups.has(s.path))
      .map((s) => ({ kind: s.kind, name: s.name.trim(), note: '', content: clean(s.content), url: s.url ?? '', source: '' })),
  }
}
