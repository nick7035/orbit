import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { useLocation } from 'react-router-dom'
import { post } from '../api.js'
import { getLoginUser } from '../auth.js'
import Icon from './Icon.jsx'
import Modal from './Modal.jsx'

/** 데스크톱 앱(desktop/src/main.js)이 윈도우에 등록하는 주소. 뒤에 붙일 수 있는 것은 한 번짜리 로그인 코드뿐이에요 */
const APP_LINK = 'orbit://open'

const UA = typeof navigator === 'undefined' ? '' : navigator.userAgent
/** 앱에서 연 마켓 창에는 window.orbitDesktop 이 없어서 브라우저 이름으로 알아봐요 */
export const IN_ORBIT_APP = /Electron\//.test(UA)
/** 데스크톱 앱은 윈도우용만 있어요 */
export const CAN_USE_APP = /Windows/.test(UA)

/** 코드를 이만큼만 기다려요. 더 늦으면 브라우저가 "방금 누른 버튼" 으로 보지 않아 앱을 못 열 수 있어요 */
const CODE_WAIT_MS = 2000

/** 웹에 로그인돼 있으면 앱도 같은 계정으로 로그인되게 할 한 번짜리 코드. 못 받으면 null (앱은 그래도 열어요) */
function loginCode() {
  if (!getLoginUser()) return Promise.resolve(null)
  return Promise.race([
    post('/api/auth/app-code').then((r) => r.code).catch(() => null),
    new Promise((done) => { setTimeout(() => done(null), CODE_WAIT_MS) }),
  ])
}

/** 컴퓨터에 깔린 앱을 켜요 (이미 켜져 있으면 그 창을 앞으로) */
export async function openOrbitApp() {
  const code = IN_ORBIT_APP ? null : await loginCode()
  window.location.href = code ? `${APP_LINK}?code=${code}` : APP_LINK
}

/** 앱 설치 화면으로 가요 */
function goInstall() {
  window.location.assign('/download')
}

let asking = false // 창이 떠 있는지
const listeners = new Set()
const setAsking = (on) => {
  asking = on
  listeners.forEach((fn) => fn())
}
const subscribe = (fn) => {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

/** <OrbitAppAsk /> 가 화면에 그려져 있는지 */
export function hasOrbitAsk() {
  return listeners.size > 0
}

/** 묻지 않고 바로 앱을 불러요. 안 열리면 설치를 권하는 창을 띄워요 */
export function launchOrbitApp() {
  if (!CAN_USE_APP) goInstall()
  else setAsking(true)
}

/** 앱 열기 창. 화면에 한 번만 그려요 */
export default function OrbitAppAsk() {
  const open = useSyncExternalStore(subscribe, () => asking, () => false)
  // 다른 화면으로 옮겼는데 뒤늦게 창이 뜨지 않게, 사라지거나 주소가 바뀔 때 닫아요
  const { pathname } = useLocation()
  useEffect(() => () => setAsking(false), [pathname])
  return open ? <OpenModal onClose={() => setAsking(false)} /> : null
}

/**
 * 웹은 컴퓨터에 깔린 프로그램을 직접 볼 수 없어요. 그래서 앱을 불러 보고, 브라우저의 "열기" 창이나 앱이 떠서
 * 이 화면이 뒤로 가면 열린 것으로 봐요. 이 시간 안에 아무 일도 없으면 안 열렸다고 알려 줘요.
 * 앱이 없는지, 0.3.0 전 버전이라 orbit:// 를 모르는지, 늦게 켜지는지는 구분할 수 없어서 설치 화면으로 바로 보내지 않아요.
 */
const WAIT_MS = 3000

/** 앱이 열리면 아무 창도 안 보여요. 옛 버전이면 앱 안에서 알려 줘요 (AppUpdateAsk.jsx) */
function OpenModal({ onClose }) {
  const [step, setStep] = useState('ready') // 'ready' 로그인 코드 받는 중 → 'waiting' 앱이 뜨기를 기다리는 중 → 'failed' 안 열림
  const started = useRef(false)
  const closeRef = useRef(onClose)
  useEffect(() => { closeRef.current = onClose })

  const launch = () => {
    setStep('ready')
    openOrbitApp().then(() => setStep('waiting'))
  }
  useEffect(() => {
    if (started.current) return
    started.current = true
    launch()
  }, [])

  useEffect(() => {
    if (step === 'ready') return undefined
    const opened = () => closeRef.current()
    window.addEventListener('blur', opened) // 'failed' 뒤에 늦게 열려도 창을 닫아요
    if (step === 'failed') return () => window.removeEventListener('blur', opened)
    const look = setInterval(() => { if (document.hidden || !document.hasFocus()) opened() }, 200)
    const giveUp = setTimeout(() => setStep('failed'), WAIT_MS)
    return () => {
      clearInterval(look)
      clearTimeout(giveUp)
      window.removeEventListener('blur', opened)
    }
  }, [step])

  if (step !== 'failed') return null
  return (
    <Modal title="오르빗 앱이 열리지 않았어요" onClose={onClose} width={440}
      footer={<>
        <button type="button" className="btn btn-surface" onClick={launch}><Icon name="refresh" size={14} />다시 열기</button>
        <button type="button" className="btn btn-primary" onClick={goInstall}><Icon name="download" size={14} />최신 버전 설치하기</button>
      </>}>
      <p role="status" style={{ margin: 0 }}>앱이 이미 있다면 예전 버전이라 웹에서 열 수 없는 것일 수 있어요.</p>
      <p className="muted small" style={{ margin: '10px 0 0' }}>최신 버전을 설치하고 앱을 한 번 켜 두면, 다음부터는 바로 열려요.</p>
    </Modal>
  )
}
