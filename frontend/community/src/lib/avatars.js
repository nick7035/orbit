export const avatars = [
  ['alien-mint', '민트'],
  ['alien-lavender', '연보라'],
  ['alien-coral', '산호'],
  ['alien-sky', '하늘'],
  ['alien-pink', '분홍'],
  ['alien-sun', '노랑'],
  ['alien-gray', '회색'],
  ['alien-teal', '청록'],
  ['astro-white', '흰 헬멧'],
  ['astro-orange', '주황 헬멧'],
  ['astro-mint', '민트 헬멧'],
  ['astro-pink', '분홍 헬멧'],
  ['astro-yellow', '노란 헬멧'],
  ['astro-navy', '남색 헬멧'],
  ['astro-red', '빨간 헬멧'],
  ['astro-visor', '닫힌 헬멧'],
]

export function avatarUrl(id) {
  return avatars.some(([key]) => key === id) ? `/avatars/space/${id}.webp` : null
}

export const profilePath = (nickname) => `/user/@${encodeURIComponent(nickname)}`
