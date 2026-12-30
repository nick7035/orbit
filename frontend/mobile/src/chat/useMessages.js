import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { get } from '../../../src/api.js'
import { onStatus } from '../../../src/realtime.js'
import { latest, mergeMessages, messageProgress } from '../lib/rules.js'

// 방과 1:1은 페이지 크기와 이전 묶음을 가리키는 인자가 달라요.
export default function useMessages(url, size, before, onError) {
  const [messages, setMessages] = useState([])
  const [more, setMore] = useState(false)
  const [loaded, setLoaded] = useState(false)
  const [stuck, setStuck] = useState(false) // 이전 대화를 못 받았어요. 스크롤로는 다시 받지 않고 버튼을 기다려요
  const log = useRef(null)
  const bottom = useRef(true)
  const restore = useRef(null)
  const busy = useRef(null)
  const [progress] = useState(messageProgress)
  useEffect(() => onStatus(progress.status), [progress])
  const gen = useRef(0)
  const seq = useRef(0)
  const current = useRef([])
  const update = useCallback(fn => {
    current.current = fn(current.current)
    setMessages(current.current)
  }, [])
  const reload = useCallback(async () => {
    const n = ++seq.current
    progress.start()
    const previous = current.current
    try {
      const page = await get(url)
      if (n !== seq.current) return
      const { messages: merged, gap } = latest(previous, page, size, progress.through)
      progress.received(page)
      if (!previous.length || gap) {
        gen.current++
        setMore(page.length === size)
        bottom.current = true
      }
      // 요청 도중 온 방송이나 이전 페이지도 남겨요.
      const old = new Map(previous.map(m => [m.id, m]))
      const changes = current.current.filter(m => old.get(m.id) !== m && (!gap || m.id >= page[0].id))
      const changed = new Set(changes.map(m => m.id))
      update(() => mergeMessages(merged.filter(m => !changed.has(m.id)), changes))
      setLoaded(true)
    } catch (e) { if (n === seq.current) onError(e) }
  }, [url, size, onError, update, progress])
  useEffect(() => {
    reload()
    return () => { seq.current++; gen.current++ }
  }, [reload])

  async function older() {
    const n = gen.current
    if (!more || busy.current === n || !messages.length) return
    busy.current = n
    setStuck(false)
    try {
      const page = await get(`${url}&${before}=${messages[0].id}`)
      if (n !== gen.current || !log.current) return
      restore.current = log.current.scrollHeight - log.current.scrollTop
      setMore(page.length === size)
      update(list => mergeMessages(list, page.filter(m => m.id < messages[0].id)))
    } catch (e) {
      if (n === gen.current) {
        setStuck(true)
        onError(e)
      }
    } finally { if (busy.current === n) busy.current = null }
  }
  const pin = useCallback(() => {
    if (log.current && bottom.current) log.current.scrollTop = log.current.scrollHeight
  }, [])
  useLayoutEffect(() => {
    if (!log.current) return
    if (restore.current !== null) {
      log.current.scrollTop = log.current.scrollHeight - restore.current
      restore.current = null
    } else pin()
  }, [messages, pin])
  useEffect(() => {
    if (!log.current) return
    const observer = new ResizeObserver(pin)
    observer.observe(log.current)
    return () => observer.disconnect()
  }, [loaded, pin])
  function scroll() {
    const el = log.current
    bottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 12
    if (el.scrollTop < 60 && !stuck) older()
  }
  return { messages, update, reload, more, stuck, older, loaded, bottom, log, pin, scroll, progress }
}
