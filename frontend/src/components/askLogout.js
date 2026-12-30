import { getLoginUser, logout } from '../auth.js'
import { flushDocs, hasUnsavedDocs } from '../features/docs/docSaver.js'
import { hasDrafts, unsentCode } from '../lib/docDrafts.js'
import { askConfirm } from './AskDialog.jsx'

/** 저장을 마저 해 보고도 서버에 못 올린 글이 남아 있는지. 이 PC 에 둘 자리가 없으면 남은 글(hasDrafts)도 없어서, 쓰고 있는 문서도 같이 봐요 */
async function hasUnsavedText(id) {
  await flushDocs()
  return hasDrafts(id) || hasUnsavedDocs() || [...unsentCode].some((unsent) => unsent())
}

/**
 * 직접 로그아웃해도 되는지. 로그아웃하면 이 PC 에 둔 저장 못 한 문서 글이 지워져서, 남아 있으면 먼저 물어요.
 * (마켓 · 커뮤니티 · 모바일 화면도 같은 저장소를 써서 같이 물어야 해요)
 */
export async function mayLogout() {
  const id = getLoginUser()?.id
  if (id == null) return true
  return !(await hasUnsavedText(id)) || askConfirm({
    title: '저장하지 못한 글이 있어요',
    description: '문서나 코드에 쓴 글이 아직 서버에 저장되지 않았어요. 로그아웃하면 그 글이 지워져요.',
    confirmText: '지우고 로그아웃', danger: true,
  })
}

/**
 * Orbit(PC · 휴대폰)의 로그아웃 버튼: 언제나 한 번 물어봐요. notes 는 로그아웃하면 같이 일어나는 일 (없으면 false).
 * 저장하지 못한 글도 같은 창에서 알려서 두 번 묻지 않아요
 */
export async function confirmLogout(notes = []) {
  const id = getLoginUser()?.id
  if (id == null) return true
  const lost = [
    (await hasUnsavedText(id)) && '문서나 코드에 쓴 글이 아직 서버에 저장되지 않았어요. 로그아웃하면 그 글이 지워져요.',
    ...notes,
  ].filter(Boolean)
  return askConfirm({
    title: '로그아웃할까요?',
    description: lost.join(' ') || '다시 쓰려면 로그인해야 해요.',
    confirmText: '로그아웃', danger: lost.length > 0,
  })
}

export default async function askLogout() {
  if (await mayLogout()) logout()
}
