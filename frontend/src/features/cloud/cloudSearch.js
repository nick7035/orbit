/**
 * 팀 클라우드 검색: 글자가 들어 있으면 찾고, 초성만 쳐도 찾아요.
 *   "김강민" ← "ㄱㄱㅁ" · "김ㄱㅁ" · "강민" · "ㄱㅁ" 모두 찾아져요
 * 타이핑 중인 마지막 글자(받침이 아직 없는 "기")는 "김" 도 같이 찾아요.
 */
const CHO = ['ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ']

const isSyllable = (c) => c >= '가' && c <= '힣'
const parts = (c) => {
  const code = c.charCodeAt(0) - 0xac00
  return { cho: Math.floor(code / 588), jung: Math.floor((code % 588) / 28), jong: code % 28 }
}

function sameChar(q, t, isLast) {
  if (q === t) return true
  if (CHO.includes(q) && isSyllable(t)) return CHO[parts(t).cho] === q
  if (isLast && isSyllable(q) && isSyllable(t)) {
    const a = parts(q)
    const b = parts(t)
    return a.jong === 0 && a.cho === b.cho && a.jung === b.jung
  }
  return false
}

export function matchText(text, query) {
  const t = (text ?? '').toLowerCase().normalize('NFC')
  const q = (query ?? '').toLowerCase().normalize('NFC').replace(/\s+/g, '')
  if (!q) return true
  const hay = t.replace(/\s+/g, '')
  for (let i = 0; i + q.length <= hay.length; i++) {
    let ok = true
    for (let j = 0; j < q.length; j++) {
      if (!sameChar(q[j], hay[i + j], j === q.length - 1)) { ok = false; break }
    }
    if (ok) return true
  }
  return false
}

/** 파일 이름 또는 등록자 */
export const matchesFile = (file, query) => matchText(file.name, query) || matchText(file.uploadedBy?.name, query)
