/**
 * 파일 미리보기 옆의 "AI 요약" 칸 (세 줄 요약 + 태그).
 * ai: 서버의 FileAi { status, lines, tags, stale, error }. status 가 null 이면 요약한 적 없는 파일이에요.
 * enabled: 팀 설정에서 자료 자동 요약이 켜져 있는지 (꺼져 있으면 버튼을 숨겨요)
 * latestOnly: 옛 버전을 보는 중인지. 요약은 최신 버전 것이라 그렇게 적어요
 * canMake: 요약하는 형식인지. false 면 예전에 만든 요약만 보여 주고 버튼은 숨겨요
 */
export default function FileAiBrief({ ai, enabled, canMake = true, latestOnly, busy, error, onRequest, current, onTag }) {
  const status = ai?.status ?? null
  const lines = ai?.lines ?? []
  const tags = ai?.tags ?? []
  const working = status === 'PENDING' || status === 'RUNNING'
  const canRequest = canMake && enabled && !working && status !== 'SKIPPED'

  return (
    <section className="ai-brief" aria-label="AI 요약" aria-busy={working}>
      <h3>AI 요약</h3>

      {lines.length > 0 ? (
        <>
          {latestOnly && !ai.stale && <p className="ai-brief-note">지금 보는 버전이 아니라 최신 버전의 요약이에요</p>}
          <ul className="ai-brief-lines">
            {lines.map((line, i) => <li key={i}>{line}</li>)}
          </ul>
          {tags.length > 0 && (
            <div className="ai-brief-tags">
              {tags.map((t) => (
                <button key={t} type="button" className={`tag-chip${t === current ? ' on' : ''}`} onClick={() => onTag?.(t)}
                  title={t === current ? '다시 누르면 태그를 풀어요' : `'${t}' 태그가 붙은 자료 보기`}>
                  #{t}
                </button>
              ))}
            </div>
          )}
          {working && <p className="ai-brief-note">{ai.stale ? '새 버전을 요약하고 있어요' : '다시 요약하고 있어요'}</p>}
          {status === 'DONE' && !ai.stale && ai.error && <p className="ai-brief-note">{ai.error}</p>}
          {!working && ai.stale && <p className="ai-brief-note">예전 버전의 요약이에요</p>}
        </>
      ) : working ? (
        <>
          <div className="ai-brief-skeleton" aria-hidden="true"><span /><span /><span /></div>
          <p className="ai-brief-note">요약하고 있어요. 보통 몇 초 걸려요</p>
        </>
      ) : status === 'SKIPPED' ? (
        <p className="ai-brief-note">{ai.error || '이 형식은 요약하지 않아요'}</p>
      ) : status === 'FAILED' ? (
        <p className="ai-brief-note bad">{ai.error || '요약하지 못했어요'}</p>
      ) : (
        <p className="ai-brief-note">{enabled ? '아직 요약하지 않은 자료예요' : '팀 설정에서 자료 자동 요약이 꺼져 있어요'}</p>
      )}

      {error && <p className="ai-brief-note bad" role="alert">{error}</p>}

      {canRequest && (
        <button type="button" className="btn btn-surface btn-sm ai-brief-action" onClick={onRequest} disabled={busy}>
          {lines.length > 0 || status === 'FAILED' ? '다시 요약' : 'AI 요약 만들기'}
        </button>
      )}
      {lines.length > 0 && <p className="ai-brief-foot">AI 가 만든 요약이라 틀릴 수 있어요</p>}
    </section>
  )
}
