export function uniqueName(raw, files) {
  const name = raw.replace(/^.*[\\/]/s, '').replace(/[\x00-\x1f\x7f]/g, '').trim()
  if (!name || name === '.' || name === '..' || name.length > 255) throw new Error('이름을 255자 안으로 입력해 주세요')
  const used = new Set(files.map(f => f.name))
  const dot = name.lastIndexOf('.')
  const ext = dot > 0 && name.length - dot < 245 ? name.slice(dot) : ''
  const base = name.slice(0, name.length - ext.length)
  let next = name
  for (let n = 2; used.has(next); n++) {
    const tail = ' (' + n + ')' + ext
    next = base.slice(0, 255 - tail.length).replace(/[\uD800-\uDBFF]$/, '') + tail
  }
  return next
}

export function photoSize(w, h) {
  if (!(w > 0 && h > 0)) throw new Error('사진 크기를 읽지 못했어요')
  const ratio = Math.min(1, 2560 / Math.max(w, h))
  return [w, h].map(n => Math.max(1, Math.round(n * ratio)))
}

export function photoName(date, type) {
  const two = n => String(n).padStart(2, '0')
  const day = date.getFullYear() + two(date.getMonth() + 1) + two(date.getDate())
  const time = [date.getHours(), date.getMinutes(), date.getSeconds()].map(two).join('')
  return '사진_' + day + '_' + time + '.' + ({ 'image/png': 'png', 'image/gif': 'gif' }[type] ?? 'jpg')
}

export function joinUrl(raw, origin) {
  if (typeof raw !== 'string' || !/^https?:\/\/[^/]/i.test(raw) || /[\\\s]/.test(raw)) return null
  try {
    const url = new URL(raw)
    return url.origin === origin && !url.username && !url.password && url.pathname.startsWith('/join/') ? url.href : null
  } catch { return null }
}

export function createdTeam(before, after, name, template) {
  const ids = new Set(before.map(t => t.id))
  const added = after.filter(t => !ids.has(t.id) && t.name === name.trim() && t.template === template &&
    t.myRole === 'LEADER' && !t.personal)
  return added.length === 1 ? added[0] : null
}

export function folderPath(folders, id) {
  const byId = new Map(folders.map(f => [f.id, f]))
  const path = []
  while (id != null) {
    const folder = byId.get(id)
    if (!folder) return null
    byId.delete(id)
    path.push(folder)
    id = folder.parentId
  }
  return path.reverse()
}

// 쪽 번호는 1부터 시작해요.
export function pagesToDraw(visible, count) {
  const pages = new Set()
  for (const n of visible) {
    for (let i = Math.max(1, n - 1); i <= Math.min(count, n + 1); i++) pages.add(i)
  }
  return [...pages].sort((a, b) => a - b)
}

export function canvasSize(width, height, density) {
  const scale = Math.min(density, 2, Math.sqrt(16_000_000 / (width * height)))
  const w = Math.max(1, Math.min(16_000_000, Math.floor(width * scale)))
  return [w, Math.max(1, Math.floor(Math.min(16_000_000 / w, height * scale)))]
}

export const filesUrl = (team, folder) => '/api/teams/' + team + '/files' + (folder ? '?folderId=' + folder : '')
