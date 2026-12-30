import { formatBytes } from '../../../format.js'
import { IMAGE_ACCEPT, isImage, PendingImageThumb } from '../common/AttachmentThumbs.jsx'

/** 의뢰의 참고 자료 고르기 (양식·질문으로 쓰기). 고른 파일은 의뢰를 올릴 때 같이 올라가요. 사진은 작은 그림으로, 그 밖의 파일은 이름으로 보여요
 * only 를 주면 구성 사진('photo')만, 참고 파일('file')만. 고른 것은 한 목록(files)에 같이 담겨요 */
export default function FilePick({ files, onChange, guest, only }) {
  if (guest) return <p className="muted small">파일과 사진은 로그인하면 올릴 수 있어요. 쓰던 글은 그대로 남아 있어요.</p>
  const drop = (i) => onChange(files.filter((_, j) => j !== i))
  const pick = (e) => { onChange([...files, ...e.target.files]); e.target.value = '' }
  return (
    <>
      {only !== 'file' && files.some((f) => isImage(f.type, f.name)) && (
        <div className="mk-thumbs">
          {files.map((f, i) => (isImage(f.type, f.name) ? <PendingImageThumb key={`${f.name}-${i}`} file={f} onRemove={() => drop(i)} /> : null))}
        </div>
      )}
      {only !== 'photo' && files.map((f, i) => (isImage(f.type, f.name) ? null : (
        <div className="row" key={`${f.name}-${i}`}>
          <span className="grow small">{f.name} <span className="muted">{formatBytes(f.size)} · 저장할 때 올라가요</span></span>
          <button type="button" className="btn-ghost btn-sm" onClick={() => drop(i)}>빼기</button>
        </div>
      )))}
      <div className="row" style={{ gap: 8 }}>
        {only !== 'file' && <label className="btn btn-secondary btn-sm">{only ? '구성 사진' : '사진'} 올리기<input type="file" hidden multiple accept={IMAGE_ACCEPT} onChange={pick} /></label>}
        {only !== 'photo' && <label className="btn btn-secondary btn-sm">파일 올리기<input type="file" hidden multiple onChange={pick} /></label>}
      </div>
    </>
  )
}
