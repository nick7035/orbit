import { useCallback, useEffect, useRef, useState } from 'react'
import { get, put } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'

/**
 * 팀 공지 데이터. 다른 팀원이 바꾸면(실시간) 다시 불러요.
 *   const { data, error, loading, reload, markRead } = useNoticeData(teamId, { enabled })
 * data: { available, canWrite, notices }. 못 불러오면 data 는 그대로 두고 error 에 담아요.
 */
export default function useNoticeData(teamId, { enabled = true } = {}) {
  const active = enabled && !!teamId
  const [state, setState] = useState({ teamId: null, data: null, error: null })
  const jobRef = useRef(null) // 진행 중인 불러오기 (같은 팀이면 합쳐요)
  const teamRef = useRef(teamId) // 지금 보고 있는 팀 (앞 팀의 늦은 불러오기가 새 팀 작업을 덮지 않게)
  teamRef.current = active ? teamId : null

  const load = useCallback(() => {
    if (!active || teamRef.current !== teamId) return Promise.resolve()
    const running = jobRef.current
    if (running && running.teamId === teamId) {
      running.again = true // 불러오는 사이에 또 바뀌었을 수 있어서 끝나면 한 번 더
      return running.promise
    }
    const job = { teamId, again: false, promise: null }
    jobRef.current = job
    job.promise = (async () => {
      do {
        job.again = false
        try {
          const data = await get(`/api/teams/${teamId}/notices`)
          if (jobRef.current === job) setState({ teamId, data, error: null })
        } catch (error) {
          if (jobRef.current === job) setState((s) => ({ teamId, data: s.teamId === teamId ? s.data : null, error }))
        }
      } while (job.again && jobRef.current === job)
      if (jobRef.current === job) jobRef.current = null
    })()
    return job.promise
  }, [teamId, active])

  useEffect(() => {
    setState({ teamId: null, data: null, error: null })
    load()
    return () => {
      jobRef.current = null // 늦게 온 응답은 버려요
    }
  }, [load])

  useEffect(() => {
    if (!active) return undefined
    return subscribe(`/topic/teams/${teamId}/notices`, () => load())
  }, [teamId, active, load])

  // 끊겼다가 다시 연결되면 그사이 놓친 것을 불러와요
  useEffect(() => {
    if (!active) return undefined
    let wasDown = false
    return onStatus((status) => {
      // 처음 연결 중(connecting)이었다가 붙는 경우도 구독 전에 놓친 게 있을 수 있어서 다시 불러요
      if (status !== 'connected') wasDown = true
      if (status === 'connected' && wasDown) {
        wasDown = false
        load()
      }
    })
  }, [active, load])

  const markRead = useCallback(async (id) => {
    await put(`/api/teams/${teamId}/notices/${id}/read`)
    if (teamRef.current === teamId) await load() // 그사이 팀을 바꿨으면 앞 팀은 다시 부르지 않아요
  }, [teamId, load])

  const current = active && state.teamId === teamId
  const data = current ? state.data : null
  const error = current ? state.error : null
  return { data, error, loading: active && !data && !error, reload: load, markRead }
}
