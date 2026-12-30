/** 팀 가입 QR 을 잠시 기억해 두는 곳. 새로고침이나 화면 꺼짐 뒤에도 같은 QR 을 다시 보여 줘요 */
const PREFIX = 'orbit.teamJoinQr.'
const keyOf = (userId, teamId) => `${PREFIX}${userId}.${teamId}`

let epoch = 0 // 지울 때마다(로그아웃 · 계정 전환) 올라가요. 그 전에 보낸 요청의 응답을 버리려고요

export function teamJoinQrEpoch() {
  return epoch
}

/** 이 회원 · 팀의 아직 안 끝난 QR. 없으면 null */
export function readTeamJoinQr(userId, teamId) {
  try {
    const saved = JSON.parse(sessionStorage.getItem(keyOf(userId, teamId)))
    if (saved?.expiresAt > Date.now()) return saved
  } catch {
    // 저장이 막혔거나 값이 깨졌으면 새로 만들어요
  }
  return null
}

export function saveTeamJoinQr(userId, teamId, value) {
  try {
    sessionStorage.setItem(keyOf(userId, teamId), JSON.stringify(value))
  } catch {
    // 저장이 막힌 브라우저에서는 화면에만 보여요
  }
}

export function removeTeamJoinQr(userId, teamId) {
  try {
    sessionStorage.removeItem(keyOf(userId, teamId))
  } catch {
    // 저장이 막힌 브라우저
  }
}

/** 모두 지워요 (로그아웃 · 계정 전환) */
export function clearTeamJoinQr() {
  epoch += 1
  try {
    Object.keys(sessionStorage)
      .filter((key) => key.startsWith(PREFIX))
      .forEach((key) => sessionStorage.removeItem(key))
  } catch {
    // 저장이 막힌 브라우저
  }
}
