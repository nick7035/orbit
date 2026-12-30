// 첫 화면이 번쩍이지 않게, 화면을 그리기 전에 어두운 모드를 정해요 (값·표시는 Orbit 의 src/theme.js 와 같아요)
try {
  if (localStorage.getItem('orbit.theme') === 'dark') document.documentElement.dataset.theme = 'dark'
} catch (e) {
  // 저장이 막힌 브라우저에서는 밝은 모드로 보여요
}
