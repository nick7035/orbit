import { beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { Transform } from '@tiptap/pm/transform'

globalThis.localStorage = { getItem: () => null, setItem() {}, removeItem() {} }
const { imageName, imageProblem, openDocImages, relativePath, splitPath, walk } = await import('./docImages.js')
const { putImage } = await import('./docImageNode.js')
const { openMarkdown, saveMarkdown } = await import('./markdownBlocks.js')

const FOLDERS = [
  { id: 1, name: '설계', parentId: null }, { id: 2, name: '첨부', parentId: 1 }, { id: 3, name: '첨부', parentId: null },
  { id: 4, name: 'Launchpad 설계도', parentId: null }, { id: 5, name: '로그인 (2)', parentId: 4 }, { id: 6, name: '더 안', parentId: 5 },
]
let files, folders, asked, posts
const picture = (id, name, folderId) => ({ id, name, folderId, previewable: true, mimeType: 'image/png' })
globalThis.fetch = async (url, { method = 'GET', body } = {}) => {
  asked.push(`${method} ${url}`)
  const ok = (data) => new Response(JSON.stringify({ success: true, data }), { status: 200 })
  const u = new URL(url, 'http://x')
  if (method === 'POST' && u.pathname.endsWith('/folders')) {
    const answer = posts.shift()
    if (answer) return answer()
    const made = { id: 50, ...JSON.parse(body) }
    folders = [...folders, made]
    return ok(made)
  }
  if (u.pathname.endsWith('/folders')) return ok(folders)
  if (u.pathname.endsWith('/links')) return ok({ previewUrl: `/api/files/content?token=${u.pathname.split('/')[3]}` })
  const q = u.searchParams.get('q')
  const folder = u.searchParams.get('folderId')
  return ok(files.filter((f) => (q ? f.name.includes(q) : f.folderId === (folder ? Number(folder) : null))))
}
// 올리기는 XMLHttpRequest 를 써요
let sent, failUpload
globalThis.XMLHttpRequest = class {
  upload = {}
  open(method, url) { this.url = url }
  setRequestHeader() {}
  abort() { this.onabort() }
  send(form) {
    sent.push({ url: this.url, name: form.get('file').name })
    setImmediate(() => {
      this.status = failUpload ? 500 : 201
      this.responseText = JSON.stringify(failUpload ? { success: false, error: { message: '실패' } } : { success: true, data: {} })
      this.onload()
    })
  }
}
beforeEach(() => {
  folders = FOLDERS
  files = [picture(10, '화면-a.png', 2), picture(11, '맨위.png', 3), { id: 12, name: '글.pdf', folderId: 2, previewable: true, mimeType: 'application/pdf' }]
  asked = []
  posts = []
  sent = []
  failUpload = false
})

const png = (name = '화면.png', type = 'image/png', body = 'x') => new File([body], name, { type })

test('PNG · JPG · GIF · WebP · AVIF 만, 10MB 까지', () => {
  for (const type of ['image/png', 'image/jpeg', 'image/gif', 'image/webp', 'image/avif']) assert.equal(imageProblem(png('a', type)), null)
  for (const type of ['image/svg+xml', 'text/html', 'application/pdf', '']) assert.ok(imageProblem(png('a', type)), type)
  assert.ok(imageProblem({ name: 'a', type: 'image/png', size: 10 * 1024 * 1024 + 1 }))
  assert.ok(imageProblem(png('a', 'image/png', '')))
})

test('올리는 이름은 겹치지 않고, ZIP 이 바꾸지 않는 글자만 써요', () => {
  assert.equal(imageName(png('로그인 화면.PNG'), 'abc123'), '로그인 화면-abc123.png')
  assert.equal(imageName(png('image.png'), 'abc123'), '그림-abc123.png')
  assert.equal(imageName(png('a:b?c*|.jpeg', 'image/jpeg'), 'abc123'), 'a_b_c__-abc123.jpg')
  assert.ok(imageName(png(`${'가'.repeat(200)}.png`)).length < 80)
  assert.match(imageName(png()), /^화면-[a-z0-9]{6}\.png$/)
  assert.notEqual(imageName(png()), imageName(png()))
})

test('상대 경로만 이 공간의 그림이에요', () => {
  assert.deepEqual(splitPath('첨부/a%20b.png'), { dirs: ['첨부'], name: 'a b.png' })
  assert.deepEqual(splitPath('./첨부/../a.png?x=1#y'), { dirs: ['첨부', '..'], name: 'a.png' })
  assert.deepEqual(splitPath('100%.png'), { dirs: [], name: '100%.png' })
  for (const src of ['https://a.kr/x.png', 'data:image/png;base64,x', 'java\nscript:1', '//a.kr/x.png', '/api/x', '\\\\pc\\x', '..', '첨부/', '', null]) {
    if (src === '첨부/') assert.deepEqual(splitPath(src), { dirs: [], name: '첨부' })
    else assert.equal(splitPath(src), null, String(src))
  }
})

test('폴더를 따라가고, 맨 위를 넘으면 없는 그림이에요', () => {
  assert.equal(walk(FOLDERS, 1, ['첨부']), 2)
  assert.equal(walk(FOLDERS, null, ['첨부']), 3)
  assert.equal(walk(FOLDERS, 1, ['..', '첨부']), 3)
  assert.equal(walk(FOLDERS, 1, ['..']), null)
  assert.equal(walk(FOLDERS, 1, ['..', '..']), undefined)
  assert.equal(walk(FOLDERS, 1, ['없음']), undefined)
})

test('다른 폴더까지의 경로를 만들고, 다시 읽으면 그 폴더예요', () => {
  for (const [from, to, want] of [[1, 2, '첨부/a.png'], [3, 2, '../설계/첨부/a.png'], [null, 5, 'Launchpad%20설계도/로그인%20%282%29/a.png'], [2, null, '../../a.png'], [2, 2, 'a.png']]) {
    const src = relativePath(FOLDERS, from, to, 'a.png')
    assert.equal(src, want)
    assert.equal(walk(FOLDERS, from, splitPath(src).dirs), to)
  }
})

test('그림을 찾아 서명 주소를 주고, 그림이 아닌 파일은 안 보여 줘요', async () => {
  const images = openDocImages(9, 1)
  assert.deepEqual(await images.find('첨부/화면-a.png'), { url: '/api/files/content?token=10', movedTo: undefined })
  const before = asked.length
  await images.find('첨부/화면-a.png')
  assert.equal(asked.length, before) // 받아 둔 것을 써요
  await images.find('첨부/화면-a.png', { again: true })
  assert.equal(asked.length, before + 1) // 주소만 새로
  assert.equal(await images.find('첨부/글.pdf'), null)
  assert.equal(await images.find('../../밖.png'), null)
})

test('문서를 옮겨 어긋났으면 이름이 같은 하나를 찾아 맞는 경로를 알려 줘요', async () => {
  const images = openDocImages(9, null)
  assert.deepEqual(await images.find('첨부/화면-a.png'), { url: '/api/files/content?token=10', movedTo: '설계/첨부/화면-a.png' })
  files.push(picture(20, '화면-a.png', 5)) // 둘이면 어느 것인지 몰라요
  assert.equal(await openDocImages(9, null).find('첨부/화면-a.png'), null)
})

test('첨부 폴더를 만들어 올리고, 올린 그림을 바로 찾아요', async () => {
  const images = openDocImages(9, 6)
  const made = await images.add(png('로그인 (새) 화면.png'))
  assert.match(made.src, /^첨부\/로그인%20%28새%29%20화면-[a-z0-9]{6}\.png$/)
  assert.equal(made.alt, '로그인 (새) 화면')
  assert.equal(sent[0].url, '/api/teams/9/files?folderId=50')
  assert.equal(splitPath(made.src).name, sent[0].name)
  files.push(picture(30, sent[0].name, 50))
  assert.equal((await images.find(made.src)).url, '/api/files/content?token=30')
  await images.add(png())
  assert.equal(asked.filter((a) => a.startsWith('POST')).length, 1) // 폴더는 한 번만
})

test('다른 창이 첨부 폴더를 먼저 만들었으면 그 폴더에 올려요', async () => {
  posts.push(() => {
    folders = [...folders, { id: 60, name: '첨부', parentId: 6 }]
    return new Response(JSON.stringify({ success: false, error: { message: '이미 있어요' } }), { status: 409 })
  })
  await openDocImages(9, 6).add(png())
  assert.equal(sent[0].url, '/api/teams/9/files?folderId=60')
  failUpload = true
  await assert.rejects(openDocImages(9, 1).add(png()))
})

test('발사 폴더의 문서에는 그림을 못 넣어요', async () => {
  assert.ok(await openDocImages(9, 5).whyNot())
  for (const id of [null, 1, 4, 6]) assert.equal(await openDocImages(9, id).whyNot(), null, String(id))
})

/** 글에서 find 의 끝에 그림을 넣고 저장해요 */
function put(raw, find, count = 1) {
  const { doc, source } = openMarkdown(raw)
  let pos = 1
  if (find) doc.descendants((n, p) => { if (n.isText && n.text.includes(find)) pos = p + n.text.indexOf(find) + find.length })
  const tr = new Transform(doc)
  const { image } = doc.type.schema.nodes
  for (let i = 1; i <= count; i++) pos = putImage(tr, pos, image.create({ src: `첨부/그림%20${i}.png`, alt: `그림 ${i}` }))
  return saveMarkdown(tr.doc, source)
}
test('그림은 빈 줄이면 그 자리에, 글이 있으면 그 줄 아래에 순서대로 들어가요', () => {
  assert.equal(put('', null), '![그림 1](첨부/그림%201.png)\n')
  assert.equal(put('앞 글\n\n뒤 글\n', '앞', 2), '앞 글\n\n![그림 1](첨부/그림%201.png)\n\n![그림 2](첨부/그림%202.png)\n\n뒤 글\n')
  assert.equal(put('```\n코드\n```\n', '코'), '```\n코드\n```\n\n![그림 1](첨부/그림%201.png)\n')
  assert.match(put('- 하나\n- 둘\n', '하나'), /^- 하나\n\n {2}!\[그림 1\]\(첨부\/그림%201\.png\)\n+- 둘\n$/)
  assert.match(put('| 가 |\n| - |\n| 나 |\n', '나'), /\| 나!\[그림 1\]\(첨부\/그림%201\.png\) \|/)
})

test('그림이 든 글을 열고 저장해도 그대로예요', () => {
  const raw = '![설명](첨부/화면-a1b2c3.png)\n\n글 ![](./b%20c.png "제목") 끝\n'
  const { doc, source } = openMarkdown(raw)
  assert.equal(saveMarkdown(doc, source), raw)
})
