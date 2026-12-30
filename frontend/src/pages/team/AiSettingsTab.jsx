import { useEffect, useState } from 'react'
import { api } from '../../api.js'

/**
 * 팀 AI 설정. 팀원 누구나 볼 수 있고, 켜고 끄기는 팀장만 해요.
 * - 자료 자동 요약: 파일을 올리면 AI 가 세 줄 요약과 태그를 만들어요 (파일 내용이 외부 AI 로 나가요)
 */
export default function AiSettingsTab({ teamId }) {
  const [settings, setSettings] = useState(null)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    api(`/api/teams/${teamId}/ai-settings`).then(setSettings).catch((e) => setError(e.message))
  }, [teamId])

  const toggle = async () => {
    setSaving(true)
    setError('')
    try {
      setSettings(await api(`/api/teams/${teamId}/ai-settings`, {
        method: 'PUT',
        body: JSON.stringify({ fileSummary: !settings.fileSummary }),
      }))
    } catch (e) {
      setError(e.message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <section className="card">
      <h2>AI 기능</h2>
      {error && <p className="bad small" role="alert">{error}</p>}
      {!settings && !error && <p className="muted">불러오는 중…</p>}
      {settings && (
        <div className="setting-row">
          <div className="grow">
            <p className="setting-title" id="ai-file-summary-label">자료 자동 요약</p>
            <p className="muted small">
              팀 클라우드에 올린 파일을 AI가 세 줄로 요약하고 태그를 붙여요.
            </p>
            <p className="muted small">
              파일 내용이 AI 서비스(Anthropic)로 보내져요. 민감한 자료가 있으면 꺼 두세요.
            </p>
            {!settings.canEdit && <p className="muted small">팀장만 바꿀 수 있어요.</p>}
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={settings.fileSummary}
            aria-labelledby="ai-file-summary-label"
            className={`switch ${settings.fileSummary ? 'on' : ''}`}
            onClick={toggle}
            disabled={!settings.canEdit || saving}
          >
            <span className="switch-knob" />
          </button>
        </div>
      )}
    </section>
  )
}
