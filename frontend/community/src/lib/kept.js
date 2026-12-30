const prefix = (userId) => `cm.kept.${userId}.`
export const keptKey = (userId, recipeId, kind) => `${prefix(userId)}${recipeId}.${kind}`

// 저장이 막혀도 글은 계속 쓸 수 있어요
export function readKept(key) {
  try {
    return JSON.parse(sessionStorage.getItem(key))
  } catch {
    return null
  }
}

export function keep(key, value) {
  try {
    sessionStorage.setItem(key, JSON.stringify(value))
  } catch {}
}

export function removeKept(key) {
  try {
    sessionStorage.removeItem(key)
  } catch {}
}

export function clearKept(userId) {
  try {
    for (const key of Object.keys(sessionStorage)) {
      if (key.startsWith(prefix(userId))) removeKept(key)
    }
  } catch {}
}
