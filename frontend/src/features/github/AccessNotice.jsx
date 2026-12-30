import { useEffect, useState } from 'react'
import { api } from '../../api.js'

/**
 * 팀에서 나가거나 내보내도 GitHub 저장소에 올리는 권한은 남아요 (Orbit 이 대신 지우지 않아요: 원래 협업자였을 수 있어요).
 * 어디서 직접 빼는지 알려 줘요. 연결한 저장소가 없으면 아무것도 안 그려요.
 */
export default function AccessNotice({ teamId, leaving = false }) {
  const [repos, setRepos] = useState([])
  useEffect(() => {
    let alive = true
    api(`/api/teams/${teamId}/repos`).then((list) => { if (alive) setRepos(list) }).catch(() => {})
    return () => { alive = false }
  }, [teamId])
  if (repos.length === 0) return null
  if (leaving) {
    return (
      <p className="muted small">
        팀을 나가도 GitHub 저장소에 올리는 권한은 남아요. 필요 없으면{' '}
        <a href="https://github.com/settings/repositories" target="_blank" rel="noreferrer">GitHub 저장소 설정</a>에서 직접 나가 주세요.
      </p>
    )
  }
  return (
    <p className="muted small">
      내보내도 GitHub 저장소에 올리는 권한은 남아요. 저장소 관리자가 GitHub에서 직접 빼 주세요:{' '}
      {repos.map((r, i) => (
        <span key={r.id}>{i > 0 && ', '}<a href={`${r.url}/settings/access`} target="_blank" rel="noreferrer">{r.fullName}</a></span>
      ))}
    </p>
  )
}
