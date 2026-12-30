import { useEffect, useState } from 'react'
import Modal from '../../../src/components/Modal.jsx'
import { Picker } from '../camera/Attach.jsx'
import { useMobile } from '../shell/navigation.jsx'

const TITLE = {
  submit: '제출하기', review: '검토하기',
  complete: '완료한 일로 표시할까요?', 'cancel-submit': '제출을 취소할까요?',
}

export default function TaskSheet({ task, mode, submissionId, act, busy, error }) {
  const { close } = useMobile()
  const [text, setText] = useState('')
  // 시트를 열 때 보고 있던 제출. 그 사이 다시 냈으면 서버가 막아요
  const [seen, setSeen] = useState(submissionId)
  useEffect(() => { if (error) setSeen(null) }, [error]) // 막힌 뒤에는 새로 받은 제출을 보고 눌러요
  const [picking, setPicking] = useState(false)
  const [files, setFiles] = useState([])
  const path = `/tasks/${task.id}/`
  const value = text.trim()
  const field = label => <label>{label}
    <textarea rows={4} maxLength={2000} value={text} onChange={e => setText(e.target.value)} disabled={busy} />
  </label>
  return <Modal title={TITLE[mode]} onClose={close}>
    {error && <p className="m-error" role="alert">{error}</p>}
    {mode === 'submit' && <>
      {field('한 일 설명')}
      {files.map(f => <div className="m-row" key={f.id}>
        <span className="m-grow">{f.name}</span>
        <button className="secondary" disabled={busy} aria-label={f.name + ' 빼기'}
          onClick={() => setFiles(list => list.filter(item => item.id !== f.id))}>빼기</button>
      </div>)}
      {picking ? <Picker task destination="할 일 제출" onCancel={() => setPicking(false)} done={f => {
        setFiles(list => [...list, f])
        setPicking(false)
      }} /> : <>
        <button className="secondary" disabled={busy || files.length >= 10} onClick={() => setPicking(true)}>사진 붙이기</button>
        {files.length >= 10 && <p>10개까지 붙일 수 있어요</p>}
        <button disabled={!value || busy} onClick={() => act(path + mode, {
          note: value, branch: null, fileIds: files.map(f => f.id), links: [],
        })}>제출하기</button>
      </>}
    </>}
    {mode === 'review' && <>
      <button disabled={busy} onClick={() => act(path + 'approve', { message: null, submissionId: seen ?? submissionId })}>승인하기</button>
      {field('고쳐야 하는 이유')}
      <button className="secondary" disabled={busy || !value} onClick={() => act(path + 'reject', { message: value, submissionId: seen ?? submissionId })}>고쳐 달라고 하기</button>
    </>}
    {mode === 'complete' && <button disabled={busy} onClick={() => act(path + mode)}>완료하기</button>}
    {mode === 'cancel-submit' && <button disabled={busy} onClick={() => act(path + mode)}>제출 취소</button>}
  </Modal>
}
