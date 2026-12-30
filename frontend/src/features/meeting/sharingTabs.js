/**
 * 화면 공유 중인지를 같은 브라우저의 탭끼리 나눠요.
 *
 * 화면 전체를 공유하면 다른 탭의 Orbit 도 남에게 보여요. 회의를 연 탭만 알고 있으면 다른 탭은 새 메시지의
 * 이름과 내용을 그대로 띄워서, 공유를 시작한 탭이 다른 탭에 알려요.
 *
 * 끝난 것은 잠금(Web Locks)으로 알아요: 공유하는 탭이 잠금을 쥐고 있고, 다른 탭은 그 잠금이 풀리기를 기다려요.
 * 탭이 갑자기 닫혀도 브라우저가 잠금을 풀어 줘서 "공유 중" 으로 남지 않아요.
 */
const NAME = 'orbit-screen-sharing'

export function createSharingTabs({ channel, locks, onChange }) {
  let mine = false
  let other = false
  let waiting = false
  let release = null

  const tell = () => channel.postMessage('on')
  // 다른 탭이 공유 중이에요. 그 탭의 잠금이 풀리면 끝난 거예요
  const watch = () => {
    if (waiting) return
    waiting = true
    other = true
    onChange()
    locks.request(NAME, () => {}).catch(() => {}).then(() => {
      waiting = false
      other = false
      onChange()
      channel.postMessage('ask') // 그사이 또 다른 탭이 시작했으면 답이 와요
    })
  }
  channel.onmessage = ({ data }) => {
    if (data === 'ask' && mine && release) tell()
    else if (data === 'on') watch()
  }
  channel.postMessage('ask') // 공유하는 중에 새로 연 탭

  return {
    get: () => other,
    set(next) {
      if (next === mine) return
      mine = next
      if (!mine) {
        release?.()
        release = null
        return
      }
      locks.request(NAME, { mode: 'shared' }, () => (mine
        ? new Promise((done) => { release = done; tell() }) // 잠금을 쥔 뒤에 알려야, 다른 탭이 바로 "끝났다" 고 보지 않아요
        : undefined)).catch(() => {})
    },
  }
}

/** 창이 없거나(시험) 오래된 브라우저면 이 탭의 공유만 봐요 */
export function sharingTabs(onChange) {
  const locks = globalThis.navigator?.locks
  if (typeof window === 'undefined' || typeof BroadcastChannel === 'undefined' || !locks) return { get: () => false, set() {} }
  return createSharingTabs({ channel: new BroadcastChannel(NAME), locks, onChange })
}
