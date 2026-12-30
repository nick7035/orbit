// "naver.com", "www.naver.com/a", "한글.한국:8080" 처럼 점이 들어간 사이트 주소 모양
const SITE = /^[^\s/?#:@\\]+\.\p{L}{2,}(?::\d+)?(?:[/?#]|$)/u

/** https:// 가 두 번 이상 붙었으면 맨 뒤 것만 남겨요: "https://https://a.kr" → "https://a.kr" */
export const oneScheme = (text) => text.replace(/^(?:https?:\/\/)+(?=https?:\/\/)/i, '')

/**
 * 사람이 적은 링크를 다듬어요. "naver.com" → "https://naver.com", 이미 http(s):// 가 있으면 그대로예요.
 * 사이트 주소로 안 보이는 것(javascript:… , 그냥 글자, /teams/1)은 손대지 않아요. 넣어도 되는지는 화면과 서버가 따로 검사해요.
 */
export function withHttps(raw) {
  const text = oneScheme(String(raw ?? '').trim())
  const bare = text.replace(/^\/\//, '') // "//naver.com" 처럼 앞부분만 빠진 주소
  return SITE.test(bare) ? `https://${bare}` : text
}

/** 링크 칸에서 나올 때 다듬은 주소로 바꿔 줘요: <input {...tidyUrl(값, 바꾸기)} /> */
export const tidyUrl = (value, change) => ({
  onBlur: () => {
    const next = withHttps(value)
    if (next !== value) change(next)
  },
})
