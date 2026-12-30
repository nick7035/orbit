// 사진 올리기에서 같이 쓰는 규칙 (서버 CommunityImageService 와 같아요)
export const PHOTO_TYPES = ['image/png', 'image/jpeg', 'image/gif', 'image/webp']
export const PHOTO_MAX_BYTES = 5 * 1024 * 1024

/** 올릴 수 없는 파일이면 이유, 괜찮으면 null */
export const photoProblem = (file) => (!PHOTO_TYPES.includes(file.type)
  ? 'PNG, JPG, GIF, WEBP 만 올릴 수 있어요.'
  : file.size > PHOTO_MAX_BYTES ? '5MB 까지 올릴 수 있어요.' : null)

/** 임시 저장에 쓸 작은 사진을 만들어요 */
export async function thumbOf(file) {
  try {
    const bitmap = await createImageBitmap(file)
    try {
      const scale = Math.min(1, 240 / Math.max(bitmap.width, bitmap.height))
      const canvas = document.createElement('canvas')
      canvas.width = Math.max(1, Math.round(bitmap.width * scale))
      canvas.height = Math.max(1, Math.round(bitmap.height * scale))
      const ctx = canvas.getContext('2d')
      ctx.fillStyle = '#fff'
      ctx.fillRect(0, 0, canvas.width, canvas.height)
      ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
      const url = canvas.toDataURL('image/jpeg', 0.7)
      return url.startsWith('data:image/jpeg') ? url : null
    } finally {
      bitmap.close()
    }
  } catch {
    return null
  }
}

// 처음 글에서 사라진 사진만 빼고 새로 고른 사진은 남겨요
export function reconcilePhotos(photos, original, latest = []) {
  const live = new Set(latest.map((p) => p.token))
  const kept = photos.filter((p) => !original.has(p.token) || live.has(p.token))
  const removed = photos.length - kept.length
  if (removed) window.alert(`다른 곳에서 지운 사진 ${removed}장은 뺐어요`)
  return kept
}
