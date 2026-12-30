import { useEffect, useState } from 'react'
import { fetchContract } from '../contract/contractApi.js'

const REFRESH_MS = 20000

/**
 * 외주(계약) 하나를 받아 두고 계속 새로 받아요: 화면으로 돌아왔을 때(포커스·탭 전환) + 화면을 보는 동안 20초마다.
 * 의뢰 화면에서도 외주 화면과 같은 데이터로 진행 단계를 보여 주려고 써요 (어느 화면이든 진행 상태가 같게).
 *   const contract = useLiveContract(contractId) // contractId 가 없으면 null
 */
export default function useLiveContract(contractId) {
  const [contract, setContract] = useState(null)
  useEffect(() => {
    setContract(null)
    if (!contractId) return undefined
    let alive = true
    const load = () => {
      if (document.visibilityState === 'hidden') return
      fetchContract(contractId).then((c) => alive && setContract(c)).catch(() => {})
    }
    load()
    const timer = setInterval(load, REFRESH_MS)
    window.addEventListener('focus', load)
    document.addEventListener('visibilitychange', load)
    return () => {
      alive = false
      clearInterval(timer)
      window.removeEventListener('focus', load)
      document.removeEventListener('visibilitychange', load)
    }
  }, [contractId])
  return contract
}
