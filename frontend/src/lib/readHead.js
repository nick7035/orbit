/** 글 파일의 앞부분만 받아요. 큰 기록 파일을 통째로 받느라 화면이 멈추지 않게요 */
export async function readHead(url, signal, limit = 300_000) {
  // 하나 더 받아 봐서, 뒤가 남았는지 알아요
  const response = await fetch(url, { signal, headers: { Range: `bytes=0-${limit}` } })
  if (response.status === 416) return { text: '', cut: false } // 빈 파일
  // 오류 응답 본문을 파일 내용처럼 보여 주지 않아요
  if (!response.ok) throw new Error(`미리보기를 불러오지 못했어요 (${response.status})`)
  if (!response.body) return { text: '', cut: false }
  const reader = response.body.getReader()
  const bytes = new Uint8Array(limit)
  let length = 0
  let cut = false
  try {
    while (!cut) {
      const { value, done } = await reader.read()
      if (done) break
      const chunk = value.subarray(0, limit - length)
      bytes.set(chunk, length)
      length += chunk.length
      cut = chunk.length < value.length
    }
    // 자른 곳에 걸린 글자는 버려요 (stream: 다 안 온 글자를 깨진 글자로 바꾸지 않아요)
    return { text: new TextDecoder().decode(bytes.subarray(0, length), { stream: cut }), cut }
  } finally {
    await reader.cancel().catch(() => {})
  }
}
