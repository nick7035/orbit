import { oneScheme } from '../../lib/webUrl.js'

/**
 * 문서 안의 주소. 남이 쓴 글(발사한 설계도)도 열리니, 눌러도 되는 주소만 열어요.
 * http · https · mailto 와 앱 안의 주소(/teams/…)만 열고, javascript: · data: 등은 글자로만 보여요.
 */
const OPEN = new Set(['http:', 'https:', 'mailto:'])
// 브라우저는 주소 속의 탭 · 줄바꿈 · 앞의 빈칸을 무시해요 ("java\nscript:")
const strip = (href) => String(href ?? '').replace(/[\u0000-\u001f\u007f]/g, '').trim()
const schemeOf = (href) => href.match(/^([a-z][a-z0-9+.-]*:)/i)?.[1].toLowerCase()

/** 눌러서 열 수 있는 주소면 그 주소, 아니면 null (다른 파일을 가리키는 상대 주소도 아직 못 열어요) */
export function openableHref(href) {
  const url = strip(href)
  const scheme = schemeOf(url)
  if (scheme) return OPEN.has(scheme) ? url : null
  return /^\/(?![/\\])/.test(url) ? url : null
}

/** 문서에 링크로 둬도 되는 주소인지 (상대 주소는 열 수 없어도 링크로 둬요) */
export function keepableHref(href) {
  const url = strip(href)
  const scheme = schemeOf(url)
  return url !== '' && (scheme ? OPEN.has(scheme) : !/^[/\\]{2}/.test(url))
}

/** 클라우드 미리보기의 임시 주소(서명 주소)인지. 10분쯤 뒤에 끊기고 로그인 없이 열려서 글에 남기지 않아요 */
export const isPassingHref = (href) => /\/api\/files\/content\?/.test(strip(href))

/** 사람이 적은 주소를 다듬어요: "orbit.kr" → "https://orbit.kr". 넣으면 안 되는 주소면 null */
export function typedHref(text) {
  const url = oneScheme(strip(text))
  if (!keepableHref(url) || isPassingHref(url)) return null
  if (/^[^\s/@]+@[^\s/@]+\.[a-z]{2,}$/i.test(url)) return `mailto:${url}`
  if (!schemeOf(url) && /^[^\s/]+\.[a-z]{2,}(?:[/?#:]|$)/i.test(url) && !/\.md$/i.test(url)) return `https://${url}`
  return url
}

/** 바로 받아 와도 되는 그림 주소인지. 바깥 그림은 사람이 "그림 보기" 를 눌러야 받아요 */
export const isWebImage = (src) => /^https?:$/.test(schemeOf(strip(src)) ?? '')

/** 주소에 붙은 방식(https: 등). 없으면 undefined (상대 경로) */
export const hrefScheme = (src) => schemeOf(strip(src))
