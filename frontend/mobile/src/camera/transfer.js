import { api, upload } from '../../../src/api.js'
import { cancelOut, onDm, outboxOf, sendFiles } from '../../../src/features/dm/dmStore.js'
import { filesUrl, photoName, photoSize, uniqueName } from '../lib/files.js'

export const MB = 1024 * 1024

export function rename(file, name) {
  return file.name === name ? file : new File([file], name, { type: file.type })
}

export async function preparePhoto(file) {
  const date = new Date()
  const head = new Uint8Array(await file.slice(0, 6).arrayBuffer())
  if (/^GIF8[79]a$/.test(String.fromCharCode(...head))) {
    return new File([file], photoName(date, 'image/gif'), { type: 'image/gif' })
  }
  const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  const canvas = document.createElement('canvas')
  try {
    const [w, h] = photoSize(bitmap.width, bitmap.height)
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d')
    ctx.drawImage(bitmap, 0, 0, w, h)
    const encode = type => new Promise((resolve, reject) => canvas.toBlob(
      blob => blob?.type === type ? resolve(blob) : reject(new Error()), type, 0.85))
    let blob = head[0] === 137 && head[1] === 80 ? await encode('image/png') : null
    if (!blob || blob.size > 10 * MB) {
      ctx.globalCompositeOperation = 'destination-over'
      ctx.fillStyle = 'white'
      ctx.fillRect(0, 0, w, h)
      blob = await encode('image/jpeg')
    }
    return new File([blob], photoName(date, blob.type), { type: blob.type })
  } finally {
    bitmap.close()
    canvas.width = canvas.height = 0
  }
}

async function submissionFolder(teamId, signal) {
  const path = '/api/teams/' + teamId + '/folders'
  const name = '할 일 제출'
  const find = async () => (await api(path, { signal })).find(f => f.parentId == null && f.name === name)
  const found = await find()
  if (found) return found.id
  try {
    return (await api(path, { method: 'POST', signal, body: JSON.stringify({ name, parentId: null }) })).id
  } catch (e) {
    if (e.status === 409 && e.code === 'CONFLICT') {
      const again = await find()
      if (again) return again.id
    }
    throw e
  }
}

export async function cloudUpload({ teamId, folder, task, room, file, signal, progress }) {
  if (task) folder = await submissionFolder(teamId, signal)
  if (!room) {
    const list = await api(filesUrl(teamId, folder), { signal })
    file = rename(file, uniqueName(file.name, list))
  }
  signal.throwIfAborted()
  const request = upload(filesUrl(teamId), file, room ? { fromChat: true } : { folderId: folder, fromTask: task || undefined }, progress)
  signal.addEventListener('abort', request.abort, { once: true })
  try {
    return await request.promise
  } finally {
    signal.removeEventListener('abort', request.abort)
  }
}

export function sendDirect(peerId, file, signal, progress) {
  sendFiles(peerId, [file])
  const item = outboxOf(peerId).findLast(o => o.file === file)
  if (!item) throw new Error('지금은 보낼 수 없어요')
  return new Promise((resolve, reject) => {
    function stop() {
      off()
      signal.removeEventListener('abort', stop)
      cancelOut(peerId, item.key)
      reject(new Error('보내기를 취소했어요'))
    }
    const off = onDm(event => {
      if (event.type !== 'OUTBOX' || event.peerId !== peerId) return
      const next = outboxOf(peerId).find(o => o.key === item.key)
      if (next?.status === 'sending') return progress(next.progress)
      off()
      signal.removeEventListener('abort', stop)
      if (next) {
        cancelOut(peerId, item.key)
        reject(Object.assign(new Error(next.error), { code: next.code }))
      } else resolve()
    })
    signal.addEventListener('abort', stop, { once: true })
  })
}
