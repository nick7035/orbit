import { Component, useEffect, useRef, useState } from 'react'
import { useRouteError } from 'react-router-dom'
import { brokenMessage, checkScreen, isLoadError, shouldReload } from '../lib/broken.js'

// 10초 안에 두 번은 저절로 새로 고치지 않아요.
function mayReload() {
  try {
    if (Date.now() - Number(sessionStorage.getItem('m-reload-at')) < 10000) return false
    sessionStorage.setItem('m-reload-at', String(Date.now()))
    return true
  } catch { return false }
}

function Broken({ error }) {
  const load = isLoadError(error)
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(load)
  const active = useRef(null)

  async function check(manual) {
    active.current?.abort()
    const controller = new AbortController()
    active.current = controller
    setBusy(true)
    const entry = document.querySelector('script[type=module][src]')?.getAttribute('src')
    const result = await checkScreen({ entry, signal: controller.signal })
    if (!result) return
    if (shouldReload(result, manual) && (manual || mayReload())) return window.location.reload()
    setMessage(brokenMessage(result))
    setBusy(false)
  }

  useEffect(() => {
    if (load) check(false)
    // 다른 화면으로 가면 늦게 온 답으로 새로 고치지 않아요.
    return () => active.current?.abort()
  }, [load])

  return <main className="m-scroll">
    <p role="alert">{load ? message || '화면을 확인하고 있어요…' : '화면에 문제가 생겼어요'}</p>
    <button disabled={busy} onClick={() => load ? check(true) : window.location.reload()}>
      {load ? '다시 시도' : '다시 열기'}
    </button>
  </main>
}

export default class ErrorBoundary extends Component {
  state = { error: null }

  static getDerivedStateFromError(error) {
    return { error }
  }

  componentDidCatch(error) {
    console.error(error)
  }

  render() {
    return this.state.error ? <Broken error={this.state.error} /> : this.props.children
  }
}

export function RouteBroken() {
  const error = useRouteError()
  useEffect(() => console.error(error), [error])
  return <div className="m-app"><Broken error={error} /></div>
}
