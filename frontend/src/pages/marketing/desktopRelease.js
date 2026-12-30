/**
 * 지금 서버에서 받을 수 있는 데스크톱 설치 파일 목록.
 *  - 개발 서버(npm run dev / vite preview): /downloads/latest.json (frontend/desktopDownloads.js 가 만들어요)
 *  - 도커(nginx): /downloads/ 폴더 목록(JSON)을 읽어서 같은 모양으로 바꿔요 (frontend/nginx.conf)
 * @returns {Promise<{ version: string|null, files: { kind, name, size, builtAt, url }[] }>}
 */
const FILE_RE = /^Orbit-(\d+\.\d+\.\d+)-(setup|portable)\.exe$/
const EMPTY = { version: null, files: [] }

function compareVersion(a, b) {
  const pa = a.split('.').map(Number)
  const pb = b.split('.').map(Number)
  for (let i = 0; i < 3; i++) if (pa[i] !== pb[i]) return pa[i] - pb[i]
  return 0
}

async function getJson(url) {
  try {
    const res = await fetch(url, { cache: 'no-store' })
    if (!res.ok || !(res.headers.get('content-type') || '').includes('json')) return null
    return await res.json()
  } catch {
    return null
  }
}

/** nginx autoindex_format json → { version, files } */
function fromListing(list) {
  const found = list
    .filter((e) => e && e.type === 'file')
    .map((e) => ({ e, m: String(e.name).match(FILE_RE) }))
    .filter((x) => x.m)
  if (!found.length) return EMPTY
  const version = found.map((x) => x.m[1]).sort(compareVersion).at(-1)
  const files = found
    .filter((x) => x.m[1] === version)
    .map(({ e, m }) => ({
      kind: m[2],
      name: e.name,
      size: e.size,
      builtAt: e.mtime ? new Date(e.mtime).toISOString() : null,
      url: `/downloads/${encodeURIComponent(e.name)}`,
    }))
    .sort((a, b) => (a.kind === 'setup' ? 0 : 1) - (b.kind === 'setup' ? 0 : 1))
  return { version, files }
}

export async function fetchDesktopRelease() {
  const latest = await getJson('/downloads/latest.json')
  if (latest && Array.isArray(latest.files)) return latest
  const listing = await getJson('/downloads/')
  if (Array.isArray(listing)) return fromListing(listing)
  return EMPTY
}
