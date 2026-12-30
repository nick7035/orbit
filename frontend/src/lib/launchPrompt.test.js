import assert from 'node:assert/strict'
import { test } from 'node:test'
import { launchPrompt, zipFolderName } from './launchPrompt.js'

test('폴더 이름을 ZIP 에서 풀리는 이름으로 정리해요', () => {
  assert.equal(zipFolderName('궤도 점프'), '궤도 점프')
  assert.equal(zipFolderName('제목 (2)'), '제목 (2)')
  assert.equal(zipFolderName('a/b\\c:d*e?f"g<h>i|j'), 'a_b_c_d_e_f_g_h_i_j')
  assert.equal(zipFolderName('「낫표」 제목. . '), '「낫표」 제목')
  for (const name of ['', '.', '..', ' . . ']) assert.equal(zipFolderName(name), '_')
  assert.equal(zipFolderName('CON.a.txt'), '_CON.a.txt')
  assert.equal(zipFolderName('con .txt'), '_con.txt')
  assert.equal(zipFolderName('lPt9... '), '_lPt9')
  assert.equal(zipFolderName('COM10'), 'COM10')
  assert.equal(zipFolderName('CON'), '_CON')
  assert.equal(zipFolderName('lpt1.txt'), '_lpt1.txt')
  // 250바이트까지, 글자를 반으로 자르지 않고 확장자는 남겨요 (ZipNamesTest 와 같은 값)
  assert.equal(zipFolderName(`${'한'.repeat(255)}.txt`), `${'한'.repeat(82)}.txt`)
  assert.equal(zipFolderName(`${'🚀'.repeat(255)}.txt`), `${'🚀'.repeat(61)}.txt`)
  assert.equal(zipFolderName('한'.repeat(100)), '한'.repeat(83))
  assert.equal(zipFolderName(`${'a'.repeat(249)}.${'b'.repeat(40)}`), 'a'.repeat(249), '자른 뒤 끝의 점')
  // 이미 정리한 이름은 그대로예요
  assert.equal(zipFolderName(zipFolderName('CON')), '_CON')
})

test('보낼 말은 폴더 이름만 달라지고 먼저 묻기와 설정 주의를 말해요', () => {
  const message = launchPrompt('궤도 점프')
  assert.match(message, /^이 프로젝트에 풀어 둔 「궤도 점프」 폴더의 시작하기\.md 를 읽고/)
  assert.match(message, /저에게 먼저 물어봐 주세요/)
  assert.match(message, /「설정」 폴더가 있으면/)
  assert.doesNotMatch(message, /프롬프트\.md|\n/)
  // 서버가 준 이름은 다시 정리하지 않아요
  assert.ok(launchPrompt('a「b」').includes('「a「b」」'))
})
