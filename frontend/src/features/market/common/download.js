import { authHeaders } from '../../../api.js'

/** 로그인이 필요한 파일 내려받기 (Authorization 헤더를 붙여서 받은 뒤 저장) */
export async function downloadWithAuth(path, filename) {
  const res = await fetch(path, { headers: authHeaders() })
  if (!res.ok) {
    let message = `내려받지 못했어요 (${res.status})`
    try {
      message = (await res.json())?.error?.message || message
    } catch {
      // 본문이 JSON 이 아니면 기본 문구
    }
    throw new Error(message)
  }
  const blob = await res.blob()
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
