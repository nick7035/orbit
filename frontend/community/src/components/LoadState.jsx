/**
 * 불러오는 중 · 실패(다시 시도).
 * children 을 주면 불러오는 동안 그것(뼈대 화면)을 보여 줘요. 없으면 "불러오는 중…" 글자.
 */
export default function LoadState({ error, retry, children }) {
  if (!error) return children ?? <p className="cm-state" role="status">불러오는 중…</p>
  return (
    <div className="cm-state" role="alert">
      <p>불러오지 못했어요. {error.message}</p>
      <button type="button" className="btn btn-surface" onClick={retry}>다시 시도</button>
    </div>
  )
}
