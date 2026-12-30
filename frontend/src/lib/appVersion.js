/**
 * 데스크톱 앱 버전 비교 (React 없이, node 로 시험할 수 있게).
 * 앱은 브라우저 이름에 "Orbit/0.3.4 … Electron/…" 처럼 자기 버전을 적어 둬요. 그래서 이미 깔린 앱도 고치지 않고 버전을 알 수 있어요.
 */

/** 앱 버전. 앱이 아니면 null */
export function appVersion(ua) {
  if (!/\bElectron\//.test(ua)) return null
  return ua.match(/\bOrbit\/(\d+\.\d+\.\d+)/)?.[1] ?? null
}

/** current 가 latest 보다 옛날 버전인지. 둘 중 하나라도 모르면 false (괜히 설치하라고 하지 않게) */
export function isOldVersion(current, latest) {
  if (!current || !latest) return false
  const a = current.split('.').map(Number)
  const b = latest.split('.').map(Number)
  for (let i = 0; i < 3; i++) if (a[i] !== b[i]) return a[i] < b[i]
  return false
}
