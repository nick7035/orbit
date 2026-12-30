import { test } from 'node:test'
import assert from 'node:assert/strict'
import { getSchema } from '@tiptap/core'
import { EditorState, TextSelection } from '@tiptap/pm/state'
import { findMenu, isMenuOff, isPersonalOut, menuDefsFor, teamMenus } from '../../teamMenus.js'
import { BLOCKS, dropPassing, headingsOf, slashAt } from './docEditor.js'
import { isWebImage, keepableHref, openableHref, typedHref } from './docLinks.js'
import { cutText, fitTitle, titleOf, titleProblem } from './docName.js'
import { docExtensions } from './docSchema.js'
import { openMarkdown, saveMarkdown, writeMarkdown } from './markdownBlocks.js'

test('문서 메뉴는 개인 공간에만 있어요', () => {
  const keys = (list) => list.map((m) => m.key)
  assert.deepEqual(keys(menuDefsFor('SOLO', true)), ['board', 'docs', 'cloud', 'calendar', 'code'])
  assert.ok(!keys(menuDefsFor('DEV')).includes('docs'))
  assert.ok(!keys(menuDefsFor('TRAVEL')).includes('docs'))
  assert.equal(findMenu('docs').label, '문서')
  assert.deepEqual(keys(teamMenus({ personal: true, menus: [{ key: 'docs', on: false }, { key: 'chat', on: true }] })), ['docs'])
  // 꺼 둔 문서는 "없는 기능" 이 아니라 "꺼져 있어요" 로 알려요
  const off = { personal: true, menus: [{ key: 'docs', on: false }] }
  assert.ok(isMenuOff(off, 'docs') && !isPersonalOut(off, 'docs'))
})

test('누르면 열리는 주소는 http · https · mailto 와 앱 안의 주소뿐이에요', () => {
  for (const href of ['https://a.kr', 'HTTP://a.kr', 'mailto:a@b.kr', '/teams/1/board']) assert.equal(openableHref(href), href)
  for (const href of ['javascript:alert(1)', ' JaVaScript:alert(1)', 'java\nscript:alert(1)', '\u0001javascript:1', 'data:text/html,x',
    'vbscript:x', 'file:///c:/x', 'blob:https://a', '//evil.kr', '/\\evil.kr', '/\t/evil.kr', './다른글.md', '다른글.md', '#제목', '', null]) {
    assert.equal(openableHref(href), null, String(href))
  }
})

test('상대 주소는 링크로 두고, 위험한 주소는 링크로 두지 않아요', () => {
  for (const href of ['./다른글.md', '#제목', 'https://a.kr']) assert.ok(keepableHref(href), href)
  for (const href of ['javascript:1', 'java\tscript:1', 'data:x', '//evil.kr', '\\\\evil', '']) assert.ok(!keepableHref(href), href)
})

test('적은 주소를 다듬어요', () => {
  assert.equal(typedHref('orbit.kr'), 'https://orbit.kr')
  assert.equal(typedHref(' orbit.kr/a?b=1 '), 'https://orbit.kr/a?b=1')
  assert.equal(typedHref('a@b.kr'), 'mailto:a@b.kr')
  assert.equal(typedHref('다른글.md'), '다른글.md')
  assert.equal(typedHref('/teams/1'), '/teams/1')
  assert.equal(typedHref('javascript:alert(1)'), null)
})

test('바깥 그림만 "그림 보기" 가 나와요', () => {
  assert.ok(isWebImage('https://a.kr/x.png'))
  for (const src of ['./x.png', 'data:image/png;base64,x', 'javascript:1', '//a.kr/x.png', null]) assert.ok(!isWebImage(src), String(src))
})

test('제목은 .md 를 뺀 파일 이름이고 길이와 쓸 수 있는 글자를 확인해요', () => {
  assert.equal(titleOf('회의.v2.md'), '회의.v2')
  assert.equal(titleOf('README.MD'), 'README')
  assert.ok(titleProblem('a/b'))
  assert.ok(titleProblem('a\\b'))
  assert.equal(titleProblem('3월 회의: 정리?'), null)
})

/** 글의 끝에 커서를 둔 상태 */
const stateOf = (text, type = 'paragraph') => {
  const { schema } = EditorState.create({ schema: getSchema(docExtensions) })
  const doc = schema.node('doc', null, [schema.node(type, null, text ? [schema.text(text)] : [])])
  return EditorState.create({ doc, selection: TextSelection.atEnd(doc) })
}
test('/ 메뉴는 문단 맨 앞에서만 열려요', () => {
  assert.equal(slashAt(stateOf('/')).query, '')
  assert.equal(slashAt(stateOf('/제ㅁ')).query, '제ㅁ')
  for (const text of ['', '가/', ' /', '/제목 1', '//', '/a/b']) assert.equal(slashAt(stateOf(text)), null, text)
  assert.equal(slashAt(stateOf('/', 'heading')), null)
  assert.equal(slashAt(stateOf('/', 'codeBlock')), null)
  const { doc } = openMarkdown('| a |\n| - |\n| / |\n')
  assert.equal(slashAt(EditorState.create({ doc, selection: TextSelection.atEnd(doc) })), null) // 표 안
  assert.equal(new Set(BLOCKS.map((b) => b.key)).size, BLOCKS.length)
})

test('편집기가 새로 만든 스키마로 열어도 원문 그대로 저장돼요', () => {
  const schema = getSchema(docExtensions)
  const raw = '# 제목\n\n* 하나\n* 둘\n\n<div>그대로</div>\n'
  const { doc, source } = openMarkdown(raw, schema)
  assert.equal(doc.type.schema, schema)
  assert.equal(saveMarkdown(doc, source), raw)
})

test('복사한 조각은 원문 없이도 Markdown 이 돼요', () => {
  const { doc } = openMarkdown('## 할 일\n\n- [x] 끝\n- [ ] 남음\n')
  assert.equal(writeMarkdown(doc.type.create(null, doc.content)).trimEnd(), '## 할 일\n\n- [x] 끝\n- [ ] 남음')
})

test('목차는 글자가 있는 제목만, 몇 번째 블록인지와 함께 나와요', () => {
  const { doc } = openMarkdown('# 하나\n\n글\n\n### **둘** 셋\n\n#\n\n> # 인용 안\n')
  assert.deepEqual(headingsOf(doc), [{ index: 0, level: 1, text: '하나' }, { index: 2, level: 3, text: '둘 셋' }])
})

test('곧 끊기는 임시 주소는 붙여넣을 때 빼요. 글과 다른 주소는 남아요', () => {
  const { doc } = openMarkdown('앞 ![그림](/api/files/content?token=a) [파일](https://orbit.kr/api/files/content?token=b) [글](https://a.kr) ![옆](첨부/a.png)\n')
  const kept = dropPassing(doc.slice(0, doc.content.size))
  const text = writeMarkdown(doc.copy(kept.content))
  assert.equal(text, '앞  파일 [글](https://a.kr) ![옆](첨부/a.png)\n')
  const plain = openMarkdown('[글](https://a.kr)\n').doc.slice(0, 3)
  assert.equal(dropPassing(plain), plain)
  assert.equal(typedHref('/api/files/content?token=a'), null)
})

test('제목은 길이에 맞춰 자르고 꼬리말은 지켜요', () => {
  assert.equal(fitTitle('회의', ' (내 글)'), '회의 (내 글)')
  const long = fitTitle('가'.repeat(250), ' (내 글)')
  assert.equal(long.length, 250)
  assert.ok(long.endsWith('가 (내 글)'))
  assert.equal(cutText('가😀', 2), '가')
})
