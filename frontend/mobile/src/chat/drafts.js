// 팀 대화에서 쓰던 글. 1:1 의 dmStore 처럼 메모리에만 둬요(로그아웃은 화면을 새로 열어요).
const EMPTY = { text: '', picked: [], reply: null, error: '', sending: false }
const drafts = new Map()
const watchers = new Set()

export const draftKey = (userId, roomId) => userId + ':' + roomId
export const readDraft = key => drafts.get(key) ?? EMPTY

export function writeDraft(key, patch) {
  // 글을 고치면 앞의 실패 안내는 지워요.
  drafts.set(key, { ...readDraft(key), ...('text' in patch && { error: '' }), ...patch })
  watchers.forEach(fn => fn())
}

export function watchDrafts(fn) {
  watchers.add(fn)
  return () => watchers.delete(fn)
}

// 누르면 바로 비우고, 실패하면 되돌려요. 방을 나간 뒤에 실패해도 그 방의 글과 안내로 남아요.
// 보내는 중에는 더 보내지 않아요. 둘 다 실패하면 순서가 뒤집혀요.
export async function sendDraft(key, post) {
  const sent = readDraft(key)
  if (sent.sending) return
  writeDraft(key, { ...EMPTY, sending: true })
  try {
    const message = await post({
      content: sent.text.trim(),
      mentionUserIds: [...new Set(sent.picked.map(p => p.id))],
      replyToId: sent.reply?.id,
    })
    writeDraft(key, { sending: false })
    return message
  } catch (e) {
    const now = readDraft(key)
    const offset = sent.text.length + 1
    writeDraft(key, {
      ...(now.text ? {
        text: sent.text + '\n' + now.text,
        picked: [...sent.picked, ...now.picked.map(p => ({ ...p, start: p.start + offset }))],
      } : { text: sent.text, picked: sent.picked }),
      reply: now.reply ?? sent.reply,
      error: e.code === 'NETWORK_ERROR' ? '보냈는지 알 수 없어요. 연결되면 대화에 글이 있는지 보고 다시 보내 주세요' : e.message,
      sending: false,
    })
    throw e
  }
}
