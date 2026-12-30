import test from 'node:test'
import assert from 'node:assert/strict'
import { MAX_SKILLS, addSkills, commonSkills, skillOptions, toggleSkill } from './skills.js'

test('고른 분야의 기술을 이어 붙이고, 겹치는 것은 한 번만 보여 준다', () => {
  const both = commonSkills(['DESIGN', 'VIDEO'])
  assert.equal(both.filter((s) => s === 'Photoshop').length, 1)
  assert.deepEqual(commonSkills([]), [])
})

test('목록에 없는 내 기술은 뒤에 붙고, 대소문자만 다른 것은 같은 기술로 본다', () => {
  assert.deepEqual(skillOptions(['DESIGN'], ['figma', 'Rhino']).slice(-1), ['Rhino'])
  assert.deepEqual(toggleSkill(['figma', 'Rhino'], 'Figma'), ['Rhino'])
})

test('직접 적은 말은 쉼표로 나누고, 목록에 있으면 그 이름으로, 20개까지만 넣는다', () => {
  assert.deepEqual(addSkills(['React'], ' react, figma , Rhino,, rhino'), ['React', 'Figma', 'Rhino'])
  assert.equal(addSkills([], Array.from({ length: 30 }, (_, i) => `s${i}`).join(',')).length, MAX_SKILLS)
})
