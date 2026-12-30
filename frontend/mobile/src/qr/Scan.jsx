import { useEffect, useRef, useState } from 'react'
import { Header } from '../shell/navigation.jsx'
import { joinUrl } from '../lib/files.js'

export default function Scan() {
  const video = useRef(null)
  const [message, setMessage] = useState('')
  useEffect(() => {
    const element = video.current
    let stop
    async function start() {
      stop?.()
      if (document.hidden) return
      let stream, timer, stopped = false
      const release = () => stream?.getTracks().forEach(track => track.stop())
      stop = () => {
        stopped = true
        clearTimeout(timer)
        release()
        element.srcObject = null
      }
      try {
        if (location.protocol !== 'https:') throw new Error()
        const detector = new BarcodeDetector({ formats: ['qr_code'] })
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } })
        if (stopped) return release()
        element.srcObject = stream
        await element.play()
        if (stopped) return
        setMessage('팀 QR을 화면 안에 맞춰 주세요')
        async function scan() {
          const codes = await detector.detect(element)
          if (stopped) return
          for (const code of codes) {
            const url = joinUrl(code.rawValue, location.origin)
            if (url) {
              stop()
              location.replace(url)
              return
            }
            setMessage('Orbit 팀 QR 이 아니에요')
          }
          timer = setTimeout(() => scan().catch(fallback), 300)
        }
        await scan()
      } catch { fallback() }
      function fallback() {
        if (stopped) return
        stop()
        setMessage('휴대폰 기본 카메라로 찍어 주세요')
      }
    }
    start()
    const hide = () => stop?.()
    const show = e => { if (e.persisted) start() }
    document.addEventListener('visibilitychange', start)
    window.addEventListener('pagehide', hide)
    window.addEventListener('pageshow', show)
    return () => {
      hide()
      document.removeEventListener('visibilitychange', start)
      window.removeEventListener('pagehide', hide)
      window.removeEventListener('pageshow', show)
    }
  }, [])
  return <>
    <Header title="QR 찍고 가입하기" back="/m" />
    <main className="m-scroll">
      <p role="status">{message}</p>
      <video className="m-photo" ref={video} muted playsInline />
    </main>
  </>
}
