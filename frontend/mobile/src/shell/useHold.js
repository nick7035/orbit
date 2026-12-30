import { useEffect, useRef } from 'react'

// 꾹 누르거나 오른쪽 단추를 누르면 menu 를 열어요. 링크 위에서도 열고, 그 누름의 클릭은 막아요.
export default function useHold() {
  const timer = useRef()
  const start = useRef()
  const opened = useRef(false)
  const cancel = () => {
    clearTimeout(timer.current)
    start.current = null
  }
  useEffect(() => () => {
    cancel()
    opened.current = false
  }, [])

  return menu => {
    function show() {
      cancel()
      if (opened.current) return
      opened.current = true
      menu()
    }
    return {
      onPointerDown(e) {
        cancel()
        opened.current = false
        if (e.button !== 0) return
        start.current = { x: e.clientX, y: e.clientY }
        timer.current = setTimeout(show, 520)
      },
      onPointerMove(e) {
        const p = start.current
        if (p && Math.hypot(e.clientX - p.x, e.clientY - p.y) > 10) cancel()
      },
      onPointerUp: cancel,
      onPointerCancel: cancel,
      onContextMenu(e) {
        e.preventDefault()
        if (start.current || e.button === 2) show()
      },
      onClickCapture(e) {
        if (!opened.current) return
        opened.current = false
        e.preventDefault()
        e.stopPropagation()
      },
    }
  }
}
