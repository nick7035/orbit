import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { canDrop } from './folderMove.js'

export function pathName(f, byId) {
  const parts = []
  let cur = f
  while (cur) {
    parts.unshift(cur.name)
    cur = cur.parentId ? byId.get(cur.parentId) : null
  }
  return parts.join(' / ')
}

/** moving: 함께 옮기는 폴더들. folders 는 고를 수 있는 곳 (전체 폴더) */
export default function MoveDialog({ files, moving = [], folders, cloudName, onClose, onMove, onCreate, busy, error }) {
  const byId = new Map(folders.map((f) => [f.id, f]))
  const one = files.length + moving.length === 1 ? files[0] ?? moving[0] : null
  const many = [files.length && `파일 ${files.length}개`, moving.length && `폴더 ${moving.length}개`].filter(Boolean).join(' · ')
  const target = (id, label, icon) => (
    <button key={id ?? 'root'} type="button" className="tree-btn" onClick={() => onMove(files, id)}
      disabled={busy || !canDrop(id, files, moving, byId)}>
      <Icon name={icon} size={15} /> {label}
    </button>
  )
  return (
    <Modal title={one ? `'${one.name}' 옮기기` : `${many} 옮기기`} onClose={() => !busy && onClose()}>
      {error && <p className="bad" role="alert">{error}</p>}
      <div className="move-list">
        {target(null, cloudName, 'cloud')}
        {onCreate && <button type="button" className="tree-btn" disabled={busy} onClick={onCreate}>
          <Icon name="folder" size={15} /> 문서 (새로 만들기)
        </button>}
        {folders.map((f) => target(f.id, pathName(f, byId), 'folder'))}
      </div>
    </Modal>
  )
}
