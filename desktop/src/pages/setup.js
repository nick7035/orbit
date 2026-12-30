const $ = (id) => document.getElementById(id)
const desk = window.orbitDesktop

desk.getTheme?.().then((t) => {
  if (t === 'dark') document.documentElement.dataset.theme = 'dark'
})

$('app-menu')?.addEventListener('click', (e) => {
  const r = e.currentTarget.getBoundingClientRect()
  desk.popupMenu?.({ x: r.left, y: r.bottom + 4 })
})

desk.getServer().then((url) => {
  if (url) {
    $('url').value = url
    $('cancel').hidden = false
  }
  $('url').focus()
  $('url').select()
})

$('cancel').addEventListener('click', () => desk.retry())

$('form').addEventListener('submit', async (e) => {
  e.preventDefault()
  $('error').textContent = ''
  $('ok').disabled = true
  try {
    const r = await desk.setServer($('url').value)
    if (!r?.ok) $('error').textContent = r?.message || '주소를 확인해 주세요'
  } finally {
    $('ok').disabled = false
  }
})
