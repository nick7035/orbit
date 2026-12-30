import { useEffect, useState } from 'react'

const REASONS = {
  NO_FOLDER: '작업 폴더를 먼저 골라 주세요',
  DENIED: '취소했어요',
  BUSY: '앱 확인창을 먼저 닫아 주세요',
  TOO_MANY: '터미널 창은 4개까지 열 수 있어요',
}
const explain = (result) => REASONS[result?.reason] || '할 수 없었어요. 데스크톱 앱을 다시 켜 주세요'

/**
 * 실시간 코딩 아래 터미널 패널: 작업 폴더·터미널 열기.
 * 터미널은 데스크톱 앱의 별도 창에서만 돌아가요. 이 웹 화면은 터미널에 입력을 보낼 수 없어요.
 * 작업 폴더는 팀·저장소·브랜치마다 따로 기억해요.
 */
export default function TerminalPanel({ teamId, repoId, branch, onClose }) {
  const desktop = window.orbitDesktop?.terminal?.open ? window.orbitDesktop : null
  const wsKey = `team-${teamId}/repo-${repoId ?? 'space'}/${branch}`
  return (
    <div className="code-term">
      {desktop ? (
        <DesktopActions key={wsKey} desktop={desktop} wsKey={wsKey} onClose={onClose} />
      ) : (
        <>
          <div className="code-term-bar">
            <b className="small" style={{ flex: 1 }}>터미널</b>
            <button type="button" className="btn btn-ghost" onClick={onClose}>닫기</button>
          </div>
          <p className="code-term-msg">터미널은 Orbit 데스크톱 앱에서 쓸 수 있어요. 데스크톱 앱으로 열어 주세요.</p>
        </>
      )}
    </div>
  )
}

function DesktopActions({ desktop, wsKey, onClose }) {
  const [folder, setFolder] = useState(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')

  useEffect(() => {
    let alive = true
    desktop.workspace.get(wsKey)
      .then((p) => alive && setFolder(p))
      .catch(() => alive && setFolder(null))
    return () => { alive = false }
  }, [desktop, wsKey])

  const run = async (task) => {
    setBusy(true)
    setMessage('')
    try {
      await task()
    } catch (e) {
      setMessage(e.message)
    } finally {
      setBusy(false)
    }
  }

  const pick = () => run(async () => setFolder(await desktop.workspace.pick(wsKey)))

  const openTerminal = (mode) => run(async () => {
    const result = await desktop.terminal.open({ key: wsKey, mode })
    if (!result?.ok) setMessage(explain(result))
  })

  return (
    <>
      <div className="code-term-bar">
        <span className="code-term-folder" title={folder || ''}>{folder || '작업 폴더를 골라 주세요'}</span>
        <button type="button" className="btn" onClick={pick} disabled={busy}>폴더 고르기</button>
        <button type="button" className="btn btn-primary" onClick={() => openTerminal()} disabled={!folder || busy}>터미널 열기</button>
        <button type="button" className="btn" onClick={() => openTerminal('claude')} disabled={!folder || busy}
          title="Claude Code(내 PC에 설치·로그인한 것)를 이 창 옆에 붙여서 열어요">Claude</button>
        <button type="button" className="btn btn-ghost" onClick={onClose}>닫기</button>
      </div>
      {message && <p className="code-term-msg" role="status">{message}</p>}
      <p className="code-term-foot">
        터미널은 별도 창으로 열려요. Claude는 각자 PC에 설치하고 로그인한 Claude Code를 써요 (Orbit은 계정·키를 다루지 않아요). 터미널에서 직접 git push 하면 Orbit 커밋(공동 작성자·할 일 연결·보호 브랜치)을 거치지 않아요.
      </p>
    </>
  )
}
