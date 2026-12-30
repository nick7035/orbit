const desk = window.orbitDesktop
desk.getTheme?.().then((t) => {
  if (t === 'dark') document.documentElement.dataset.theme = 'dark'
})
document.getElementById('app-menu')?.addEventListener('click', (e) => {
  const r = e.currentTarget.getBoundingClientRect()
  desk.popupMenu?.({ x: r.left, y: r.bottom + 4 })
})
const q = new URLSearchParams(location.search)
document.getElementById('url').textContent = q.get('url') || '(주소 없음)'
document.getElementById('reason').textContent = q.get('reason') || ''
document.getElementById('retry').addEventListener('click', () => desk.retry())
document.getElementById('change').addEventListener('click', () => desk.changeServer())
// 설치한 앱은 서버 주소가 정해져 있어서 주소 바꾸기 버튼·개발용 안내를 숨겨요
if (q.get('fixed') === '1') {
  document.getElementById('change').hidden = true
  document.getElementById('hint-dev').hidden = true
  document.getElementById('hint-fixed').hidden = false
}
// 30초마다 자동으로 다시 붙어 봐요
setTimeout(() => desk.retry(), 30000)
