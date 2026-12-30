import { useEffect, useRef, useState } from 'react'
import { get, post } from '../../../src/api.js'
import { Failure, Header, useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'
import { createdTeam } from '../lib/files.js'

export default function NewTeam() {
  const { enterTeam, fail } = useMobile()
  const templates = useData('/api/templates')
  const [name, setName] = useState('')
  const [kind, setKind] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [checking, setChecking] = useState(false)
  const [canRestart, setCanRestart] = useState(false)
  const before = useRef(null)
  const locked = useRef(false)
  const alive = useRef(true)
  useEffect(() => () => { alive.current = false }, [])

  async function submit(e) {
    e.preventDefault()
    if (locked.current || !name.trim() || !kind || kind === 'TRAVEL') return
    locked.current = true
    setBusy(true)
    setCanRestart(false)
    setError('')
    try {
      if (!before.current) {
        const list = await get('/api/teams')
        if (!alive.current) return
        before.current = list
        try {
          const result = await post('/api/teams', { name: name.trim(), template: kind })
          if (result?.team?.id) {
            if (alive.current) enterTeam({ ...result.team, myRole: result.myRole })
            return
          }
        } catch (err) {
          if (!alive.current) return
          if (err.status >= 400 && err.status < 500 && err.status !== 408) {
            before.current = null
            throw err
          }
        }
      }
      if (!alive.current) return
      setChecking(true)
      const after = await get('/api/teams')
      if (!alive.current) return
      const team = createdTeam(before.current, after, name, kind)
      if (team) enterTeam(team)
      else {
        setCanRestart(true)
        setError('팀이 만들어지지 않은 것 같아요')
      }
    } catch (err) {
      if (alive.current && !fail(err)) setError(err.message)
    } finally {
      locked.current = false
      if (alive.current) setBusy(false)
    }
  }
  return <>
    <Header title="새 팀 만들기" back="/m" />
    <main className="m-scroll">
      <Failure error={templates.error} retry={templates.reload} />
      <form className="m-stack" onSubmit={submit}>
        <label>팀 이름<input required maxLength={100} value={name} disabled={busy || checking}
          onChange={e => setName(e.target.value)} /></label>
        <label>종류<select required value={kind} disabled={busy || checking} onChange={e => setKind(e.target.value)}>
          <option value="">종류를 골라 주세요</option>
          {templates.data?.map(t => <option key={t.code} value={t.code}>{t.name}</option>)}
        </select></label>
        {error && <p role="alert" className="m-error">{error}</p>}
        {kind === 'TRAVEL' ? <>
          <p>여행 날짜가 필요해요. 웹에서 여행을 다시 골라 주세요</p>
          <a className="button" href="/teams/new">웹에서 만들기</a>
        </> : <button disabled={busy || !kind || !name.trim()}>{checking ? '다시 확인하기' : '만들기'}</button>}
        {canRestart && <button type="button" className="secondary" onClick={() => {
          before.current = null
          setChecking(false)
          setCanRestart(false)
          setError('')
        }}>다시 만들기</button>}
      </form>
    </main>
  </>
}
