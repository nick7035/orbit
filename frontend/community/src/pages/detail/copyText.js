/**
 * 글자를 복사해요. 내 IP(http)로 접속하면 navigator.clipboard 가 없어서 예전 방식으로 한 번 더 해 봐요.
 * 성공하면 true
 */
export async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    const area = document.createElement('textarea')
    area.value = text
    area.setAttribute('readonly', '')
    area.style.position = 'fixed'
    area.style.opacity = '0'
    // 창(dialog)이 열려 있으면 그 밖은 고를 수 없어서 창 안에 붙여요
    const host = [...document.querySelectorAll('dialog[open]')].at(-1) ?? document.body
    host.appendChild(area)
    area.select()
    try {
      return document.execCommand('copy')
    } catch {
      return false
    } finally {
      area.remove()
    }
  }
}
