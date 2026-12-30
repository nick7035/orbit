import { useEffect } from 'react'
import { useNavigate } from 'react-router-dom'
import { getLoginUser } from '../../../src/auth.js'
import openAlert from '../lib/openAlert.js'
import { otherAccount } from '../lib/rules.js'

const valid = value => /^[1-9]\d{0,17}$/.test(value)

export default function Open({ search }) {
  const navigate = useNavigate()
  useEffect(() => {
    let alive = true
    function home(reason) {
      if (alive) navigate('/m', { replace: true, state: { pushMessage: reason } })
    }
    async function open() {
      const params = new URLSearchParams(search)
      const n = params.get('n')
      const t = params.get('t')
      const dm = params.get('dm')
      if (otherAccount(params, getLoginUser()?.id)) return home('다른 계정의 알림이에요')
      if (valid(t) && valid(dm)) return navigate('/m/t/' + t + '/dm/' + dm, { replace: true })
      if (!valid(n)) return home()
      const { ok, message, link, teamId, target } = await openAlert(n)
      if (!alive) return
      if (!ok) return home(message)
      if (target === '/m' && teamId && link) {
        try { localStorage.setItem('orbit.homeDashboardTeam', String(teamId)) } catch { /* 기본 팀을 열어요 */ }
      }
      if (target === '/m' || target.startsWith('/m/t/')) navigate(target, { replace: true })
      else window.location.replace(target)
    }
    open().catch(e => {
      if (e.status !== 401) home(e.status === 404 ? '' : '알림을 열지 못했어요.')
    })
    return () => { alive = false }
  }, [search, navigate])
  return <p>알림을 열고 있어요…</p>
}
