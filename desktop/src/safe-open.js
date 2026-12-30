// 받은 파일을 앱에서 바로 열어도 되는지 (Electron 을 몰라서 node --test 로 확인해요)
const path = require('node:path')

/**
 * 여는 것만으로 프로그램이 돌지 않는 종류만 적어요. 여기 없으면 폴더에서 보여 주기만 해요.
 * 실행 파일(exe · bat · lnk …), 매크로가 든 문서(docm · xlsm …), 스크립트가 도는 화면 파일(html · svg)은 넣지 마세요
 */
const SAFE = new Set([
  'txt', 'md', 'csv', 'log', 'json',
  'pdf', 'docx', 'xlsx', 'pptx', 'hwp', 'hwpx',
  'png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'heic',
  'mp3', 'wav', 'm4a', 'ogg', 'mp4', 'mov', 'webm', 'mkv', 'avi',
  'zip',
])

/** 파일 이름만 보고 정해요. "보고서.pdf.exe" 처럼 마지막 확장자가 진짜예요 */
function canOpenDirectly(name) {
  return SAFE.has(path.extname(String(name ?? '')).slice(1).toLowerCase())
}

module.exports = { canOpenDirectly }
