import test from 'node:test'
import assert from 'node:assert/strict'
import { draftText } from './draftText.js'

test('묶음마다 소제목을 붙여 글 하나로 만든다', () => {
  assert.equal(draftText([{ title: '화면', body: '만들었습니다.' }, { title: '회의', body: '참석했습니다.' }]),
    '■ 화면\n만들었습니다.\n\n■ 회의\n참석했습니다.')
  assert.equal(draftText(undefined), '')
})
