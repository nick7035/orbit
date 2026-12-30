const test = require('node:test')
const assert = require('node:assert/strict')
const { canOpenDirectly } = require('../src/safe-open')

test('문서 · 사진 · 영상은 바로 연다', () => {
  for (const n of ['보고서.pdf', 'a.DOCX', '사진.JPG', '회의.mp4', 'C:\\받은 파일\\표.xlsx']) assert.equal(canOpenDirectly(n), true, n)
})

test('프로그램이 돌 수 있거나 모르는 종류는 바로 열지 않는다', () => {
  for (const n of ['a.exe', '보고서.pdf.exe', 'a.bat', 'a.cmd', 'a.ps1', 'a.js', 'a.vbs', 'a.lnk', 'a.url', 'a.msi', 'a.scr', 'a.hta', 'a.html', 'a.svg',
    'a.docm', 'a.xlsm', 'a.exe.', 'a.pdf ', '확장자없음', '.pdf', '', null]) assert.equal(canOpenDirectly(n), false, String(n))
})
