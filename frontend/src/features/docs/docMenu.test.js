import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readDocFile } from './docUpload.js'
import { docMenuItems } from './docMenuItems.js'

test('올릴 때 BOM과 CRLF, 빈 글과 512KB까지 그대로 읽어요', async () => {
  const text = '\ufeff안녕\r\n'
  const read = (body) => readDocFile(new File([body], '원본.MD'))
  assert.deepEqual(await read(text), { name: '원본', text })
  assert.equal((await read('')).text, '')
  assert.equal((await read('x'.repeat(524288))).text.length, 524288)
  await assert.rejects(read('x'.repeat(524289)), /원본.MD.*512KB/)
  await assert.rejects(read(new Uint8Array([0xb0, 0xa1])), /원본.MD.*UTF-8/)
  await assert.rejects(readDocFile(new File([], '글.txt')), /글.txt.*\.md/)
})

test('열린 문서, 발사한 파일, 즐겨찾기에 따라 메뉴가 달라져요', () => {
  const menu = (state) => Object.fromEntries(docMenuItems(state, {}).map((item) => [item.key, item]))
  const waiting = menu({ opened: true, ready: false, starDisabled: true })
  assert.equal(waiting.open, undefined)
  for (const key of ['rename', 'move', 'download', 'trash', 'star']) assert.ok(waiting[key].disabled)
  const fixed = menu({ opened: true, ready: true, fixedName: true, starred: true })
  assert.ok(fixed.rename.disabled && fixed.rename.tip && fixed.move.disabled)
  assert.ok(!fixed.download.disabled && !fixed.trash.disabled)
  assert.equal(fixed.star.label, '즐겨찾기에서 빼기')
  const normal = menu({ opened: false })
  assert.ok(normal.open && !normal.rename.disabled && !normal.move.disabled)
  assert.equal(normal.star.label, '즐겨찾기')
})
