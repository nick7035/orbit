/** 파일 이름 ↔ 화면의 제목. 문서의 제목은 곧 파일 이름이고 .md 는 안 보여요 */
export const titleOf = (name) => (name ?? '').replace(/\.md$/i, '')
export const isDoc = (name) => /\.md$/i.test(name ?? '')

/** 서버가 세는 길이(UTF-16)로 max 까지. 이모지를 반으로 자르지 않아요 */
export function cutText(text, max) {
  let out = ''
  for (const ch of text) {
    if (out.length + ch.length > max) break
    out += ch
  }
  return out.trim()
}
const TITLE_MAX = 250
/** 제목을 길이에 맞춰요. tail 은 잘리지 않아요 */
export const fitTitle = (title, tail = '') => cutText(title, TITLE_MAX - tail.length) + tail

/** 쓴 제목이 왜 안 되는지. 되면 null */
export function titleProblem(title) {
  if (/[/\\]/.test(title)) return '제목에는 / 와 \\ 를 쓸 수 없어요'
  if (title.trim().length > TITLE_MAX) return `제목은 ${TITLE_MAX}자까지예요`
  return null
}

const SAVE_TEXT = {
  saved: '저장됨', dirty: '저장 중…', saving: '저장 중…', retrying: '저장 못 함 · 다시 해 볼게요',
  conflict: '저장 멈춤', blocked: '저장 못 함', resolving: '처리하는 중…', stopped: '저장 멈춤',
}
export const saveText = (status) => SAVE_TEXT[status]
