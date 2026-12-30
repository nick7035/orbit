import { useEffect, useRef } from 'react'
import { useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'

// 홈과 할 일 보기가 같이 쓰는 보드. 할 일 전부와 내 권한이 들어 있어요.
export default function useBoard() {
  const { team, reloadTeams } = useMobile()
  const retried = useRef(false)
  const board = useData(`/api/teams/${team.id}/board`, e => {
    // 보드 자체가 계속 거절되면 새 권한으로 한 번만 다시 받아요.
    if (e.status !== 403 || retried.current) return
    retried.current = true
    checkRole(e)
  })
  useEffect(() => { if (board.data) retried.current = false }, [board.data])
  function checkRole(e) {
    if (e.status !== 403) return
    reloadTeams()
    board.reload()
  }
  return { board, checkRole }
}
