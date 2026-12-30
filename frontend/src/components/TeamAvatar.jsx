import { useState } from 'react'

/**
 * 팀 이미지. 이미지가 없거나 불러오지 못하면 팀 이름 첫 글자로 기본 이미지를 그려요.
 *   <TeamAvatar name="오르빗 개발팀" imageUrl={team.imageUrl} size={72} />
 */
export default function TeamAvatar({ name = '', imageUrl, size = 48 }) {
  // 어느 주소가 깨졌는지 기억해요. 이미지 주소가 바뀌면 새 이미지는 다시 시도해요
  const [brokenUrl, setBrokenUrl] = useState(null)
  const style = { width: size, height: size, fontSize: Math.round(size * 0.42) }

  if (imageUrl && imageUrl !== brokenUrl) {
    return <img className="team-avatar" src={imageUrl} alt="" style={style} onError={() => setBrokenUrl(imageUrl)} />
  }

  const letter = Array.from(name.trim())[0]?.toUpperCase() || '?'
  return (
    <span className="team-avatar team-avatar-letter" style={{ ...style, background: colorOf(name) }} aria-hidden="true">
      {letter}
    </span>
  )
}

// 팀 이름마다 항상 같은 색이 나오게
const COLORS = ['#4f6bff', '#0f9d76', '#d9480f', '#7048e8', '#c2255c', '#1c7ed6', '#2b8a3e', '#e67700']
function colorOf(name) {
  let hash = 0
  for (const ch of name) hash = (hash * 31 + ch.codePointAt(0)) >>> 0
  return COLORS[hash % COLORS.length]
}
