import { Link } from 'react-router-dom'
import { isMobilePath } from '../../../src/paths.js'
import { splitMentions, textLinks } from '../lib/rules.js'
import { useMobile } from './navigation.jsx'

export function MobileLink({ href }) {
  const { sheet } = useMobile()
  let url
  try { url = new URL(href, window.location.origin) } catch { return href }
  if (url.origin !== window.location.origin) {
    return <a href={href} target="_blank" rel="noopener noreferrer">{href}</a>
  }
  if (isMobilePath(url.pathname)) {
    return <Link to={url.pathname + url.search + url.hash} replace={!!sheet}>{href}</Link>
  }
  return <a href={href}>{href}</a>
}

export default function MobileText({ text, mentions }) {
  const names = mentions?.map(u => u.name)
  return <span className="m-text">
    {textLinks(text ?? '').map((part, i) => typeof part === 'string'
      ? splitMentions(part, names).map((p, j) => p.called ? <b key={i + ':' + j} className="m-at">{p.text}</b> : p.text)
      : <MobileLink key={i} href={part.href} />)}
  </span>
}
