import assert from 'node:assert/strict'
import test from 'node:test'
import { josa, particle } from './josa.js'

test('받침이 있으면 앞의 조사, 없으면 뒤의 조사를 붙여요', () => {
  assert.equal(josa('금액·내용', '을', '를'), '금액·내용을')
  assert.equal(josa('날짜', '은', '는'), '날짜는')
})

test('숫자와 영어는 읽는 소리로 골라요', () => {
  assert.equal(josa('#3', '이', '가'), '#3이')
  assert.equal(josa('#4', '이', '가'), '#4가')
  assert.equal(josa('대본.pdf', '을', '를'), '대본.pdf를')
  assert.equal(josa('app.html', '을', '를'), 'app.html을')
})

test('끝의 따옴표와 괄호는 건너뛰어요', () => {
  assert.equal(particle('"초당순두부"', '을', '를'), '를')
  assert.equal(particle('표 (최종)', '을', '를'), '을')
})

test('으로는 ㄹ 받침 뒤에서 로예요', () => {
  assert.equal(josa('팀원', '으로', '로'), '팀원으로')
  assert.equal(josa('관리자', '으로', '로'), '관리자로')
  assert.equal(josa('서울', '으로', '로'), '서울로')
})

test('글자가 없어도 멈추지 않아요', () => {
  assert.equal(josa('🎉', '을', '를'), '🎉를')
  assert.equal(particle(undefined, '을', '를'), '를')
})
