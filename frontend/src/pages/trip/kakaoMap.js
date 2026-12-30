// 카카오맵 JavaScript 키는 화면에서 쓰는 키예요 (frontend/.env.local 의 VITE_KAKAO_JS_KEY). 도메인 등록이 필요해요
export const JS_KEY = import.meta.env.VITE_KAKAO_JS_KEY

let sdkPromise = null

/** 카카오맵 SDK 를 한 번만 불러와요 */
export function loadKakaoMaps() {
  if (window.kakao?.maps?.LatLng) return Promise.resolve(window.kakao)
  if (!sdkPromise) {
    sdkPromise = new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('카카오맵을 불러오는 데 너무 오래 걸려요')), 10000)
      const s = document.createElement('script')
      s.src = `https://dapi.kakao.com/v2/maps/sdk.js?appkey=${encodeURIComponent(JS_KEY)}&autoload=false`
      s.async = true
      s.dataset.orbitKakao = '1'
      s.onload = () => {
        if (!window.kakao?.maps?.load) {
          clearTimeout(timer)
          reject(new Error('카카오맵 SDK 가 응답하지 않아요'))
          return
        }
        window.kakao.maps.load(() => {
          clearTimeout(timer)
          resolve(window.kakao)
        })
      }
      s.onerror = () => {
        clearTimeout(timer)
        reject(new Error('카카오맵 SDK 를 받지 못했어요'))
      }
      document.head.appendChild(s)
    }).catch((e) => {
      sdkPromise = null
      document.querySelector('script[data-orbit-kakao]')?.remove() // 다시 시도할 때 태그가 또 붙지 않게
      throw e
    })
  }
  return sdkPromise
}
