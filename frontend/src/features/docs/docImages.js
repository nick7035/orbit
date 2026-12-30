import { get, post, upload } from '../../api.js'
import { hrefScheme } from './docLinks.js'

/**
 * 문서 속 그림. 파일은 문서와 같은 폴더의 "첨부" 폴더에 두고, 글에는 상대 경로만 적어요 (설계 5장).
 * 그래서 ZIP 으로 받거나 AI 도구가 읽어도 그대로 맞아요. 서명 주소는 10분이면 끝나고 볼 권한이 담겨 있어서 글에 적지 않아요
 */
export const ATTACH = '첨부'
const LAUNCH_ROOT = 'Launchpad 설계도' // 서버의 CloudBundles.LAUNCHPAD_ROOT
const MAX_BYTES = 10 * 1024 * 1024
const EXT = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/gif': 'gif', 'image/webp': 'webp', 'image/avif': 'avif' }
export const IMAGE_TYPES = Object.keys(EXT).join(',')

/** 문서에 넣을 수 있는 그림인지. 안 되면 까닭, 되면 null */
export function imageProblem(file) {
  if (!EXT[file.type]) return `‘${file.name}’ 파일은 넣을 수 없어요. PNG · JPG · GIF · WebP · AVIF 그림만 돼요.`
  if (file.size > MAX_BYTES) return `‘${file.name}’ 그림이 너무 커요. 10MB 까지 넣을 수 있어요.`
  return file.size ? null : `‘${file.name}’ 파일이 비어 있어요.`
}

const random = () => Array.from(crypto.getRandomValues(new Uint8Array(6)), (n) => (n % 36).toString(36)).join('')

/** 올릴 이름. 무작위 글자를 붙여서 다른 그림의 새 버전이 되지 않아요. ZIP 이 이름을 바꾸지 않게 못 쓰는 글자도 미리 바꿔요 (ZipNames) */
export function imageName(file, tail = random()) {
  const base = file.name.replace(/\.[^.]*$/, '')
    // eslint-disable-next-line no-control-regex
    .replace(/[/\\:*?"<>|\u0000-\u001f\u007f-\u009f]/g, '_').normalize('NFC').trim()
  // 붙여넣은 화면 캡처는 이름이 늘 image.png 예요
  const name = !base || /^image$/i.test(base) ? '그림' : [...base].slice(0, 60).join('').trim()
  return `${name}-${tail}.${EXT[file.type]}`
}

/** 파일 이름 → 글에 적을 조각. 한글은 읽기 좋게 그대로 두고, Markdown 이나 주소에서 뜻이 있는 글자만 바꿔요 */
const encode = (name) => name.replace(/[\s%#?&()[\]<>"'\\*_`~!]/gu, (c) => [...new TextEncoder().encode(c)].map((b) => `%${b.toString(16).toUpperCase().padStart(2, '0')}`).join(''))

/** 상대 경로를 폴더 이름들과 파일 이름으로. 이 공간의 상대 경로가 아니면 null */
export function splitPath(src) {
  if (!src || hrefScheme(src) || /^[/\\]/.test(src)) return null
  let path = src.replace(/[?#].*$/s, '')
  try {
    path = decodeURIComponent(path)
  } catch { /* "100%.png" 처럼 그냥 % 를 쓴 이름이에요 */ }
  const parts = path.split(/[/\\]/).filter((p) => p && p !== '.')
  const name = parts.pop()
  return name && name !== '..' ? { dirs: parts, name } : null
}

/** 문서 폴더에서 dirs 를 따라간 폴더 번호. 맨 위는 null, 없거나 맨 위를 넘으면 undefined */
export function walk(folders, from, dirs) {
  const byId = new Map(folders.map((f) => [f.id, f]))
  let at = from
  for (const dir of dirs) {
    if (dir === '..') {
      if (at == null) return undefined
      at = byId.get(at)?.parentId ?? null
    } else {
      const next = folders.find((f) => (f.parentId ?? null) === at && f.name === dir)
      if (!next) return undefined
      at = next.id
    }
  }
  return at
}

/** 문서 폴더(from)에서 다른 폴더(to)의 파일까지 상대 경로 */
export function relativePath(folders, from, to, name) {
  const byId = new Map(folders.map((f) => [f.id, f]))
  const chain = (id) => {
    const out = []
    for (let f = byId.get(id); f && !out.includes(f); f = byId.get(f.parentId)) out.unshift(f)
    return out
  }
  const [a, b] = [chain(from), chain(to)]
  let same = 0
  while (same < a.length && same < b.length && a[same].id === b[same].id) same += 1
  return [...a.slice(same).map(() => '..'), ...b.slice(same).map((f) => encode(f.name)), encode(name)].join('/')
}

const RECHECK = 3_000 // 못 찾았을 때 목록을 이보다 자주 다시 받지 않아요
const LINK_FOR = 8 * 60_000 // 서명 주소는 10분이면 끝나요

/** 문서 한 개의 그림 창구. folderId 는 문서가 옮겨지면 바꿔 주세요 */
export function openDocImages(teamId, folderId = null) {
  const cache = new Map() // 주소 → { at, promise }
  const load = (path, maxAge) => {
    const old = cache.get(path)
    if (old && Date.now() - old.at < maxAge) return old.promise
    const promise = get(path)
    cache.set(path, { at: Date.now(), promise })
    promise.catch(() => { if (cache.get(path)?.promise === promise) cache.delete(path) })
    return promise
  }
  const foldersPath = `/api/teams/${teamId}/folders`
  const filesPath = (id) => `/api/teams/${teamId}/files${id == null ? '' : `?folderId=${id}`}`
  const isPicture = (f) => f.previewable && /^image\//.test(f.mimeType ?? '')

  async function here({ dirs, name }, maxAge) {
    const folders = await load(foldersPath, maxAge)
    const dir = walk(folders, images.folderId, dirs)
    if (dir === undefined) return null
    return (await load(filesPath(dir), maxAge)).find((f) => f.name === name) ?? null
  }

  /** 문서를 다른 폴더로 옮겨 경로가 어긋났을 때. 이름이 같은 그림이 딱 하나일 때만이에요 */
  async function elsewhere({ name }) {
    const found = (await load(`/api/teams/${teamId}/files?q=${encodeURIComponent(name)}`, RECHECK)).filter((f) => f.name === name && isPicture(f))
    if (found.length !== 1) return null
    return { file: found[0], src: relativePath(await load(foldersPath, RECHECK), images.folderId, found[0].folderId ?? null, name) }
  }

  /** @returns {{ url, movedTo? } | null} movedTo: 경로는 틀렸지만 찾은 그림의 맞는 경로 */
  async function find(src, { again = false } = {}) {
    const path = splitPath(src)
    if (!path) return null
    let movedTo
    let file = await here(path, Infinity) ?? await here(path, RECHECK)
    if (!file) {
      const other = await elsewhere(path)
      if (!other) return null
      file = other.file
      movedTo = other.src
    }
    if (!isPicture(file)) return null
    const { previewUrl } = await load(`/api/files/${file.id}/links`, again ? 0 : LINK_FOR)
    return previewUrl ? { url: previewUrl, movedTo } : null
  }

  async function attachFolder() {
    const look = async () => (await load(foldersPath, 0)).find((f) => (f.parentId ?? null) === images.folderId && f.name === ATTACH)?.id
    const id = await look()
    if (id != null) return id
    try {
      return (await post(foldersPath, { name: ATTACH, parentId: images.folderId })).id
    } catch (e) {
      const made = e.status === 409 ? await look() : null // 다른 창이 방금 만들었어요
      if (made != null) return made
      throw e
    } finally {
      cache.delete(foldersPath)
    }
  }

  /** 올리고 { src, alt } 를 줘요. abort 신호를 받으면 멈춰요 */
  async function add(file, { onProgress, signal } = {}) {
    const folder = await attachFolder()
    signal?.throwIfAborted()
    const name = imageName(file)
    const sending = upload(`/api/teams/${teamId}/files`, new File([file], name, { type: file.type }), { folderId: folder }, onProgress)
    signal?.addEventListener('abort', sending.abort)
    await sending.promise
    cache.delete(filesPath(folder))
    return { src: `${ATTACH}/${encode(name)}`, alt: name.replace(/-[a-z0-9]{6}\.[a-z]+$/, '') }
  }

  /**
   * 그림을 넣을 수 없는 문서면 까닭. 발사 폴더는 ZIP 으로 받을 때 시작하기.md 만 맨 위에 두고 나머지를 "설정" 으로 옮겨서 경로가 어긋나요
   */
  async function whyNot() {
    if (images.folderId == null) return null
    const folders = await load(foldersPath, Infinity)
    const byId = new Map(folders.map((f) => [f.id, f]))
    const parent = byId.get(byId.get(images.folderId)?.parentId)
    return parent?.name === LAUNCH_ROOT && parent.parentId == null
      ? '커뮤니티에서 가져온 설계도 폴더의 문서에는 그림을 넣을 수 없어요. AI 도구로 시작할 때 그림 위치가 어긋나요.' : null
  }

  const images = { folderId, find, add, whyNot, forget: () => cache.clear() }
  return images
}
