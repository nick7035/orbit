import { useCallback, useEffect, useRef, useState } from 'react'
import { get } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { afterReconnect } from '../../reconnect.js'

/**
 * 팀에 지금 진행 중인 회의 수 (왼쪽 메뉴 "회의실" 의 "진행 중" 표시). 어느 화면에 있든 따라와요.
 * - 회의가 예약·시작·입퇴장·종료되면 서버가 팀원 모두에게 /user/queue/meetings 로 MEETING_CHANGED 를 보내요 → 다시 세요
 * - 연결이 끊겼다 붙거나, 다른 창에 있다 돌아오면 서버에서 다시 세요
 */

const REFRESH_GAP = 15_000

export function useTeamLiveMeetings(teamId, meId) {
  const [live, setLive] = useState([]) // 진행 중인 회의 [{ id, title, participants }]
  const lastLoad = useRef(0)
  const seq = useRef(0)

  const load = useCallback(async () => {
    const mine = ++seq.current
    if (!teamId || !meId) {
      setLive([])
      return
    }
    lastLoad.current = Date.now()
    try {
      const list = await get(`/api/teams/${teamId}/meetings`)
      if (mine !== seq.current || !Array.isArray(list)) return
      setLive(list.filter((m) => m.status === 'LIVE'))
    } catch {
      // 못 세면 그대로 둬요 (다음 신호나 창으로 돌아올 때 다시 세요)
    }
  }, [teamId, meId])

  useEffect(() => {
    setLive([])
    load()
  }, [load])

  useEffect(() => {
    if (!teamId || !meId) return undefined
    return subscribe('/user/queue/meetings', (e) => {
      if (e?.event === 'MEETING_CHANGED' && String(e.teamId) === String(teamId)) load()
    })
  }, [teamId, meId, load])

  useEffect(() => {
    const off = onStatus(afterReconnect(load))
    const onVisible = () => {
      if (document.visibilityState === 'visible' && Date.now() - lastLoad.current > REFRESH_GAP) load()
    }
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('focus', onVisible)
    return () => {
      off()
      document.removeEventListener('visibilitychange', onVisible)
      window.removeEventListener('focus', onVisible)
    }
  }, [load])

  return live
}
