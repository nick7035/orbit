/** 목록 아래 "더 보기". list 는 useCardList 의 값 */
export default function MoreButton({ list }) {
  if (!list.hasNext) return null
  return (
    <div className="cm-more">
      {list.error && <p role="alert">더 불러오지 못했어요. {list.error.message}</p>}
      <button type="button" className="btn btn-surface" disabled={list.busy} onClick={list.more}>
        {list.busy ? '불러오는 중…' : list.error ? '다시 시도' : '더 보기'}
      </button>
    </div>
  )
}
