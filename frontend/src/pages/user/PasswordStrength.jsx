import './password-strength.css'

/** 너무 흔해서 금방 뚫리는 비밀번호 (소문자로 비교해요) */
const COMMON = [
  'password', 'qwerty', 'asdf', 'zxcv', 'iloveyou', 'admin', 'letmein', 'welcome', 'orbit', 'abc123', '1q2w3e4r',
]

/** 1234 · abcd · 4321 처럼 하나씩 올라가거나 내려가는 4글자 이상이 있으면 true */
function hasSequence(pw) {
  let up = 1
  let down = 1
  for (let i = 1; i < pw.length; i++) {
    const d = pw.charCodeAt(i) - pw.charCodeAt(i - 1)
    up = d === 1 ? up + 1 : 1
    down = d === -1 ? down + 1 : 1
    if (up >= 4 || down >= 4) return true
  }
  return false
}

/**
 * 비밀번호 안전도: 0 너무 짧음 · 1 약함 · 2 보통 · 3 강함 · 4 아주 강함.
 * 길이와 글자 종류(소문자·대문자·숫자·기호)로 매기고, 흔한 단어·같은 글자 반복·1234 같은 순서는 약함으로 내려요.
 * tips: 더 안전하게 만드는 방법 (부족한 것만)
 */
export function passwordStrength(pw = '') {
  if (pw.length < 8) return { score: 0, tips: ['8자 이상 입력해 주세요'] }
  const kinds = [/[a-z]/, /[A-Z]/, /[0-9]/, /[^A-Za-z0-9]/].filter((re) => re.test(pw)).length
  let score = 1
  if (pw.length >= 12) score += 1
  if (kinds >= 2) score += 1
  if (kinds >= 3) score += 1
  const lower = pw.toLowerCase()
  const weakPattern = COMMON.some((w) => lower.includes(w)) || /^(.)\1+$/.test(pw) || /(.)\1{3,}/.test(pw) || hasSequence(lower)
  if (weakPattern) score = 1

  const tips = []
  if (weakPattern) tips.push('흔한 단어나 1234 · aaaa 같은 순서는 빼 주세요')
  if (pw.length < 12) tips.push('12자 이상이면 더 안전해요')
  if (kinds < 3) tips.push('영문 · 숫자 · 기호를 섞어 주세요')
  return { score: Math.min(score, 4), tips }
}

const LEVELS = [
  { label: '너무 짧아요', tone: 'bad' },
  { label: '약함', tone: 'bad' },
  { label: '보통', tone: 'warn' },
  { label: '강함', tone: 'good' },
  { label: '아주 강함', tone: 'good' },
]

/** 새 비밀번호 아래에 붙는 안전도 막대 (4칸) */
export default function PasswordStrength({ password }) {
  if (!password) return null
  const { score, tips } = passwordStrength(password)
  const level = LEVELS[score]
  return (
    <div className={`pw-strength is-${level.tone}`} aria-live="polite">
      <div className="pw-strength-bar" aria-hidden="true">
        {[1, 2, 3, 4].map((n) => <span key={n} className={n <= score ? 'is-on' : ''} />)}
      </div>
      <p className="pw-strength-text">
        안전도: <strong>{level.label}</strong>
        {tips.length > 0 && <span className="pw-strength-tip"> · {tips[0]}</span>}
      </p>
    </div>
  )
}
