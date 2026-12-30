/**
 * onStatus 에 넘겨요. 등록하자마자 받는 지금 상태가 '연결됨' 이면 새로 받을 게 없고,
 * 그 뒤에 연결되면(처음이든 다시든) 그사이 온 것을 놓쳤을 수 있어 refresh 를 불러요.
 *   onStatus(afterReconnect(load))
 */
export function afterReconnect(refresh) {
  let connected = null
  return (status) => {
    const next = status === 'connected'
    const again = connected === false && next
    connected = next
    if (again) refresh()
  }
}
