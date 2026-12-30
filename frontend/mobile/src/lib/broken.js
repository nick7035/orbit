// 오류 화면의 판단. 화면 파일을 못 받았을 때 새 버전인지 연결 문제인지 가려요.
export function isLoadError(error) {
  return /dynamically imported module|Importing a module script failed|Unable to preload CSS/i.test(error?.message ?? '')
}

// entry 는 지금 화면의 입구 파일 주소. signal 이 취소됐으면(화면을 떠남) null 이에요.
export async function checkScreen({ entry, signal, fetch = globalThis.fetch }) {
  let result
  try {
    const response = await fetch('/m', { cache: 'no-store', signal })
    if (response.status === 403) result = 'blocked'
    else if (!response.ok) result = 'failed'
    else result = entry && !(await response.text()).includes(entry) ? 'new' : 'same'
  } catch {
    result = 'offline'
  }
  return signal?.aborted ? null : result
}

// 저절로 새로 고치는 것은 새 버전일 때만. "다시 시도" 는 /m 이 열리면 새로 고쳐요.
export const shouldReload = (result, manual) => result === 'new' || (manual && result === 'same')

export const brokenMessage = result => result === 'offline' ? '인터넷에 연결되지 않아 화면을 못 열었어요'
  : result === 'blocked' ? '허용된 인터넷 연결에서만 쓸 수 있어요'
  : '화면을 못 열었어요'
