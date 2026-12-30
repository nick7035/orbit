import { createPortal } from 'react-dom'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { discardFailedParts, retryFailedParts, useRecordingUploads } from './recordingUploads.js'

/** 회의 화면 위쪽의 "녹음 중" 줄. 모든 참여자에게 보여요. 녹음 중지는 주최자(onStop 이 있을 때)만 */
export function RecordingBar({ rec, canSpeak, onStop }) {
  if (!rec.active) return null
  const mine = !canSpeak ? '마이크를 쓸 수 없어서 내 목소리는 녹음되지 않아요'
    : rec.recordingMine ? '내 목소리도 녹음하고 있어요'
      : rec.consent === 'agree' ? '내 목소리를 녹음하지 못하고 있어요'
        : '내 목소리는 녹음하지 않아요'
  return (
    <div className="mt-rec" role="status">
      <span className="mt-rec-label"><span className="mt-live-dot" aria-hidden="true" />녹음 중</span>
      <span className="mt-rec-text">
        {rec.startedBy ? `${rec.startedBy.name}님이 시작했어요 · ` : ''}{mine}
      </span>
      {canSpeak && rec.consent !== 'agree' && (
        <button type="button" className="mt-rec-btn" onClick={() => rec.answer('agree')}>내 목소리도 녹음</button>
      )}
      {rec.consent === 'agree' && (
        <button type="button" className="mt-rec-btn" onClick={() => rec.answer('decline')}>내 목소리 빼기</button>
      )}
      {onStop && <button type="button" className="mt-rec-btn is-stop" onClick={onStop} disabled={rec.busy}>녹음 중지</button>}
    </div>
  )
}

/** 다른 메뉴에 있으면 회의 화면은 숨겨져 있어서(누를 수 없어서) 화면 맨 위에 그려요 */
const onTop = (node) => createPortal(node, document.body)

/** 다른 사람이 녹음을 시작했을 때: 내 목소리를 녹음해도 되는지. 답하기 전에는 녹음하지 않아요 */
export function RecordingConsent({ rec, canSpeak }) {
  if (!rec.active || rec.consent !== undefined || !canSpeak) return null
  return onTop(
    <Modal title="회의 녹음에 동의하시나요?" onClose={() => rec.answer('decline')} width={460}
      footer={<>
        <button type="button" className="btn" onClick={() => rec.answer('decline')}>동의하지 않기</button>
        <button type="button" className="btn btn-primary" onClick={() => rec.answer('agree')}>동의하고 녹음</button>
      </>}>
      <p>{rec.startedBy ? `${rec.startedBy.name}님이 회의 녹음을 시작했어요. ` : '회의를 녹음하고 있어요. '}
        동의하면 지금부터 내 마이크 소리가 녹음되고, 회의 뒤에 글로 바뀌어요.</p>
      <RecordingFacts />
    </Modal>,
  )
}

/** 녹음 시작 전 안내 */
export function RecordingStart({ canSpeak, busy, onClose, onStart }) {
  return onTop(
    <Modal title="회의를 녹음할까요?" onClose={onClose} width={460}
      footer={<>
        <button type="button" className="btn" onClick={onClose}>취소</button>
        <button type="button" className="btn btn-primary" onClick={onStart} disabled={busy}>녹음 시작</button>
      </>}>
      <p>모든 참여자에게 녹음 중이라고 표시되고, 동의한 사람의 목소리만 녹음돼요.
        {canSpeak ? ' 녹음을 시작하면 내 목소리 녹음에 동의한 것으로 봐요.' : ' 지금은 마이크를 쓸 수 없어서 내 목소리는 녹음되지 않아요.'}</p>
      <RecordingFacts />
    </Modal>,
  )
}

function RecordingFacts() {
  return (
    <ul className="mt-rec-facts">
      <li>마이크를 끄면 그동안의 말은 녹음되지 않아요.</li>
      <li>글로 바꾸려고 음성을 외부 음성 변환 서비스(Groq)로 보내요.</li>
      <li>변환된 글은 이 팀의 팀원만 볼 수 있어요.</li>
      <li>Orbit 에 저장한 음성 파일은 글로 바꾼 뒤 바로 지워요. 변환에 실패하면 7일 동안 보관해요.</li>
    </ul>
  )
}

/** 올리지 못한 녹음 안내. 회의에서 나간 뒤에도 보여요 */
export function RecordingUploadNotice() {
  const items = useRecordingUploads()
  const failed = items.filter((x) => x.status === 'failed')
  if (failed.length === 0) return null
  const canRetry = failed.some((x) => x.canRetry)
  return (
    <div className="mt-upload" role="alert">
      <Icon name="alert" size={18} />
      <span className="mt-upload-text">
        <b>녹음 {failed.length}개를 올리지 못했어요</b>
        <span>{failed[0].error}</span>
      </span>
      {canRetry && <button type="button" className="btn btn-primary btn-sm" onClick={retryFailedParts}>다시 보내기</button>}
      <button type="button" className="btn btn-sm" onClick={discardFailedParts}>버리기</button>
    </div>
  )
}
