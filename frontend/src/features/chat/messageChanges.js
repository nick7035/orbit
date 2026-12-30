/** 고치거나 지운 메시지(message)를 인용한 답장이면, 붙어 있는 원글도 같이 바꿔요 */
export function withQuote(m, message) {
  if (!m.reply || m.reply.id !== message.id) return m
  return {
    ...m,
    reply: message.deleted
      ? { ...m.reply, content: null, file: null, vote: null, deleted: true }
      : { ...m.reply, content: message.content ?? m.reply.content },
  }
}

/** 처음(또는 다시) 받은 목록에, 받는 동안 실시간으로 먼저 온 더 새 메시지를 이어 붙여요 */
export function withNewer(page, current) {
  const last = page.at(-1)?.id ?? 0
  const newer = current.filter((m) => m.id > last)
  return newer.length ? [...page, ...newer] : page
}
