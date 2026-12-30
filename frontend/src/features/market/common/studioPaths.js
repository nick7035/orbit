/** 주소 ?key= 값이 value 인지 */
const has = (search, key, value) => new URLSearchParams(search).get(key) === value

/** 의뢰인: 이 대화방 (없으면 목록) */
export const clientMessages = (threadId) => `/messages${threadId ? `?thread=${threadId}` : ''}`
/** 작업자 화면에서 여는 메시지 주소 (threadId 를 주면 그 대화방) */
export const workerMessages = (threadId) => `/messages?as=worker${threadId ? `&thread=${threadId}` : ''}`

/**
 * 이 주소가 전문가(일을 받는 쪽) 화면인지. 앱 왼쪽 메뉴와 마켓 화면 틀이 같이 써요.
 * 외주 진행 화면(/contracts/:id)은 내 역할에 따라 화면이 정해서 여기서는 false 예요.
 * 둘러보기(서비스·전문가·일거리 찾기, 찜 목록)는 두 쪽이 같이 써서 여기서 정하지 않아요 (isCommonPath).
 * 메시지(/messages)는 두 메뉴에 다 있어요. 작업자 메뉴에서 열면 ?as=worker 가 붙어서 작업자 화면에 머물러요.
 */
export function isStudioPath(pathname, search = '') {
  return pathname === '/studio' || pathname.startsWith('/studio/') || pathname === '/market/sell'
    || pathname === '/market/profile' || pathname === '/market/portfolio' || pathname === '/market/products'
    || (pathname === '/contracts' && has(search, 'tab', 'WORKER'))
    || (pathname === '/messages' && has(search, 'as', 'worker'))
}

/**
 * 의뢰인·전문가가 같이 쓰는 화면인지 (둘러보기 메뉴와 거기서 여는 상세, 알림 설정·신고 내역·약관).
 * 여기서는 쪽을 바꾸지 않고 방금까지 보던 쪽(marketPurpose.js 의 useWorkerSide)에 머물러요.
 */
export function isCommonPath(pathname) {
  return ['/market', '/market/experts', '/market/favorites', '/market/requests', '/market/notifications', '/market/reports', '/market/terms'].includes(pathname)
    || /^\/market\/(services|teams|cases|requests)\/\d+$/.test(pathname)
    || /^\/contracts\/\d+$/.test(pathname) // 외주: 내 역할을 불러온 뒤에 화면이 쪽을 정해요. 그때까지는 보던 쪽
}
