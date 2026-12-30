/**
 * 앞말의 받침에 맞는 조사. "을(를)" 처럼 둘 다 적지 않게 해요.
 *   `${josa('파일', '을', '를')}` → '파일을'
 * 끝의 따옴표·괄호는 건너뛰고, 숫자와 영어는 읽는 소리로 골라요 (3 → 삼을, PDF → 에프를).
 */
const DIGIT_FINAL = { 0: 21, 1: 8, 3: 16, 6: 1, 7: 8, 8: 8 } // 영 일 삼 육 칠 팔
const LETTER_FINAL = { l: 8, m: 16, n: 4, r: 8 } // 엘 엠 엔 알
const RIEUL = 8

/** 마지막 글자의 받침 번호 (0 이면 받침이 없어요) */
function finalOf(word) {
  const ch = String(word ?? '').replace(/[^\p{L}\p{N}]+$/u, '').slice(-1).toLowerCase()
  if (ch >= '가' && ch <= '힣') return (ch.charCodeAt(0) - 0xac00) % 28
  return DIGIT_FINAL[ch] ?? LETTER_FINAL[ch] ?? 0
}

/** 앞말 뒤에 붙일 조사만. '으로' 는 ㄹ 받침 뒤에서도 '로' 예요 (서울로) */
export function particle(word, withFinal, withoutFinal) {
  const final = finalOf(word)
  if (withFinal === '으로' && final === RIEUL) return withoutFinal
  return final ? withFinal : withoutFinal
}

/** 앞말 + 조사 */
export const josa = (word, withFinal, withoutFinal) => `${word}${particle(word, withFinal, withoutFinal)}`
