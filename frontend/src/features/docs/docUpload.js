import { fitTitle, isDoc, titleOf } from './docName.js'

export async function readDocFile(file) {
  const fail = (why) => new Error(`${file.name} · ${why}`)
  if (!isDoc(file.name)) throw fail('.md 파일만 올릴 수 있어요')
  if (file.size > 512 * 1024) throw fail('512KB까지 올릴 수 있어요')
  const bytes = await file.arrayBuffer().catch(() => { throw fail('파일을 읽지 못했어요') })
  try {
    const text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)
    return { name: fitTitle(titleOf(file.name)), text }
  } catch {
    throw fail('UTF-8로 저장한 파일을 골라 주세요')
  }
}
