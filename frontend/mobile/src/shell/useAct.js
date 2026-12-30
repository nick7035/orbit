import { useEffect, useRef, useState } from 'react'
import { post } from '../../../src/api.js'
import { actionError } from '../lib/rules.js'
import { useMobile } from './navigation.jsx'

// 단추 하나로 끝나는 일. 두 번 누름, 다른 사람이 먼저 한 일, 바뀐 권한을 같은 방법으로 다뤄요.
export default function useAct(refresh, checkRole) {
  const { team, sheet, close, fail, setNotice } = useMobile()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const locked = useRef(false)
  const alive = useRef(true)
  useEffect(() => () => { alive.current = false }, [])
  async function act(path, body, send = post) {
    if (locked.current) return
    locked.current = true
    setBusy(true)
    setError('')
    try {
      await send(`/api/teams/${team.id}${path}`, body)
      if (!alive.current) return
      setError('')
      if (path.startsWith('/join-requests/')) window.dispatchEvent(new Event('orbit:teams-changed'))
      if (sheet) close()
      refresh()
    } catch (e) {
      if (!alive.current || fail(e)) return
      checkRole?.(e)
      const { stale, message } = actionError(e)
      if (stale) {
        setNotice(message)
        if (sheet) close()
        refresh()
      } else {
        setError(message)
        if (e.status === 409) refresh() // 그 사이 바뀐 내용을 시트 뒤에 바로 보여 줘요
      }
    } finally {
      locked.current = false
      setBusy(false)
    }
  }
  return { act, busy, error, setError }
}
