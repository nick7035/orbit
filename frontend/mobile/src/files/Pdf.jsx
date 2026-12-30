import { useEffect, useRef } from 'react'
import { getDocument, PDFWorker } from 'pdfjs-dist/legacy/build/pdf.mjs'
import Worker from 'pdfjs-dist/legacy/build/pdf.worker.mjs?worker'
import { canvasSize, pagesToDraw } from '../lib/files.js'

const resource = name => new URL('/pdfjs/' + name + '/', location.origin).href

export default function Pdf({ url, current, onError }) {
  const container = useRef(null)
  useEffect(() => {
    const body = container.current
    const root = body.parentElement
    const drawing = new Map()
    const visible = new Set()
    let stopped = false
    let port, worker, loading, observer, resize, doc

    function clear(n) {
      const job = drawing.get(n)
      drawing.delete(n)
      job.render?.cancel()
      if (job.canvas) {
        job.canvas.width = job.canvas.height = 0
        job.canvas.remove()
      }
      job.page?.cleanup()
    }
    async function draw(n) {
      const job = {}
      drawing.set(n, job)
      try {
        const page = await doc.getPage(n)
        if (drawing.get(n) !== job) return
        job.page = page
        const slot = body.children[n - 1]
        const original = page.getViewport({ scale: 1 })
        const width = slot.clientWidth
        const [w, h] = canvasSize(width, width * original.height / original.width, window.devicePixelRatio)
        const canvas = document.createElement('canvas')
        job.canvas = canvas
        canvas.width = w
        canvas.height = h
        slot.append(canvas)
        const viewport = page.getViewport({ scale: Math.min(w / original.width, h / original.height) })
        job.render = page.render({ canvas, viewport })
        await job.render.promise
      } catch {
        if (!stopped && drawing.get(n) === job) onError()
      }
    }
    function update() {
      if (stopped) return
      const pages = pagesToDraw(visible, doc.numPages)
      for (const n of drawing.keys()) if (!pages.includes(n)) clear(n)
      for (const n of pages) if (!drawing.has(n)) draw(n)
      if (visible.size) current.current = Math.min(...visible)
    }
    async function start() {
      port = new Worker()
      port.onerror = () => { if (!stopped) onError() }
      worker = PDFWorker.create({ port })
      loading = getDocument({
        url, worker, cMapUrl: resource('cmaps'), cMapPacked: true,
        standardFontDataUrl: resource('standard_fonts'), wasmUrl: resource('wasm'),
        disableWorkerRendering: true, canvasMaxAreaInBytes: 64_000_000,
      })
      doc = await loading.promise
      if (stopped) return
      observer = new IntersectionObserver(entries => {
        for (const entry of entries) {
          const n = Number(entry.target.dataset.page)
          if (entry.isIntersecting) visible.add(n)
          else visible.delete(n)
        }
        update()
      }, { root })
      let width = body.clientWidth
      resize = new ResizeObserver(() => {
        if (width === body.clientWidth) return
        width = body.clientWidth
        for (const n of drawing.keys()) clear(n)
        update()
      })
      resize.observe(body)
      const restore = Math.min(current.current, doc.numPages)
      let observing = false
      // 비율만 먼저 잡고, 보던 쪽까지 자리가 생기면 관찰을 시작해요.
      for (let n = 1; n <= doc.numPages; n++) {
        const page = await doc.getPage(n)
        if (stopped) return
        const { width, height } = page.getViewport({ scale: 1 })
        const slot = document.createElement('div')
        slot.style.aspectRatio = width + ' / ' + height
        slot.dataset.page = n
        slot.setAttribute('aria-label', n + '쪽')
        body.append(slot)
        if (!observing && n >= restore && (n === doc.numPages || restore === 1 ||
          body.offsetHeight - body.children[restore - 1].offsetTop >= root.clientHeight)) {
          observing = true
          if (restore > 1) root.scrollTop = body.children[restore - 1].offsetTop
          for (const el of body.children) observer.observe(el)
        } else if (observing) observer.observe(slot)
      }
    }
    start().catch(() => { if (!stopped) onError() })
    return () => {
      stopped = true
      observer?.disconnect()
      resize?.disconnect()
      for (const n of drawing.keys()) clear(n)
      body.replaceChildren()
      async function destroy() {
        try { await loading?.destroy() } finally {
          worker?.destroy()
          port?.terminate()
        }
      }
      destroy().catch(() => {})
    }
  }, [url, current, onError])
  return <div className="m-pdf" ref={container} />
}
