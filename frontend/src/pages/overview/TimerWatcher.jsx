import { useEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link, useLocation } from 'react-router-dom'
import { getLoginUser, useLoginUser } from '../../auth.js'
import Icon from '../../components/Icon.jsx'
import { ALERT, finishDue } from './timerStore.js'
import './timer-watcher.css'
import { APP_HOME } from '../../paths.js'

/**
 * 앱 어디에 있든 대시보드 타이머·알림이 끝났는지 1초마다 확인하고,
 * 끝나면 오른쪽 아래에 앱 안 알림을 띄워요 (소리·브라우저 알림은 timerStore 가 해요).
 */
export default function TimerWatcher() {
  const [all, setToasts] = useState([])
  const { pathname } = useLocation()
  const userId = useLoginUser()?.id
  const toasts = all.filter((t) => t.userId === userId) // 계정이 바뀌면 앞 사람의 알림은 안 보여요

  // 알림을 받을 준비를 먼저 해요. 아래에서 처음 확인할 때 이미 끝난 것도 놓치지 않게요 (순서를 바꾸지 마세요)
  useEffect(() => {
    let seq = 0
    const onAlert = (e) => {
      seq += 1
      const toast = { id: `${Date.now()}-${seq}`, userId: getLoginUser()?.id, title: e.detail?.title ?? '알림', body: e.detail?.body ?? '' }
      setToasts((cur) => [...cur.slice(-2), toast])
    }
    window.addEventListener(ALERT, onAlert)
    return () => window.removeEventListener(ALERT, onAlert)
  }, [])

  // 계정이 바뀌면 새 사람의 타이머를 바로 확인해요
  useEffect(() => {
    finishDue()
    const id = setInterval(() => finishDue(), 1000)
    // 탭을 다시 보면 바로 확인 (숨은 탭은 브라우저가 타이머를 늦춰요)
    const onVisible = () => { if (document.visibilityState === 'visible') finishDue() }
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      clearInterval(id)
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [userId])

  // 알림은 직접 닫을 때까지 두되, 20초가 지나면 저절로 거둬요
  useEffect(() => {
    if (!all.length) return undefined
    const t = setTimeout(() => setToasts((cur) => cur.slice(1)), 20000)
    return () => clearTimeout(t)
  }, [all])

  if (!toasts.length) return null
  const close = (id) => setToasts((cur) => cur.filter((t) => t.id !== id))

  return createPortal(
    <div className="tw-stack" role="region" aria-label="타이머 알림">
      {toasts.map((t) => (
        <div key={t.id} className="tw-toast" role="alert">
          <span className="tw-icon"><Icon name="bell" size={16} /></span>
          <span className="tw-text">
            <b>{t.title}</b>
            {t.body && <small>{t.body}</small>}
          </span>
          {pathname !== APP_HOME && <Link className="tw-link" to={APP_HOME} onClick={() => close(t.id)}>대시보드</Link>}
          <button type="button" className="icon-btn" aria-label="알림 닫기" onClick={() => close(t.id)}>
            <Icon name="close" size={14} />
          </button>
        </div>
      ))}
    </div>,
    document.body,
  )
}
