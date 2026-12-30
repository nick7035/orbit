import { useNavigate } from 'react-router-dom'
import { isMobilePath, isMarketPath, isOutsideApp, openCommunity, openMarket } from '../paths.js'

const URL_RE = /https?:\/\/[^\s<>"']+|(?<!\S)\/community\/blueprint\/\d+[^\s<>"']*/g
const TRAILING = /[.,!?;:)\]}'"…]+$/

export default function LinkText({ text }) {
  const navigate = useNavigate()

  function follow(event, path) {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return
    event.preventDefault()
    if (isMobilePath(path)) return window.location.assign(path)
    if (isOutsideApp(path)) {
      const opened = isMarketPath(path) ? openMarket(path) : openCommunity(path)
      if (!opened) window.location.assign(path)
    } else {
      navigate(path)
    }
  }

  const parts = []
  let last = 0
  for (const match of text.matchAll(URL_RE)) {
    const href = match[0].replace(TRAILING, '')
    if (!/^https?:\/\/[^/\s]/.test(href) && !/^\/community\/blueprint\/\d+$/.test(href)) continue
    let url
    try {
      url = new URL(href, window.location.origin)
    } catch {
      continue
    }
    parts.push(text.slice(last, match.index))
    if (url.origin === window.location.origin) {
      const path = url.pathname + url.search + url.hash
      parts.push(<a key={match.index} href={href} onClick={(event) => follow(event, path)}>{href}</a>)
    } else {
      parts.push(<a key={match.index} href={href} target="_blank" rel="noopener noreferrer">{href}</a>)
    }
    last = match.index + href.length
  }
  parts.push(text.slice(last))
  return parts
}
