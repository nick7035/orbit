try {
  if (localStorage.getItem('orbit.theme') === 'dark') {
    document.documentElement.dataset.theme = 'dark'
    document.querySelector('meta[name="theme-color"]').content = '#202027'
  }
} catch { /* 저장이 막혀 있으면 밝게 시작해요 */ }
