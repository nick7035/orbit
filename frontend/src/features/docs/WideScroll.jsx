import { useEffect, useRef } from 'react'
import { wideTarget } from './wideTarget.js'

/**
 * 넓은 표 · 코드가 화면 아래로 이어질 때, 화면 아래에 붙는 가로 스크롤바.
 * 세로 스크롤 칸의 맨 마지막 자식으로 두어요 (편집기 밖). 높이가 0 이라 본문은 밀리지 않아요.
 */
export default function WideScroll() {
  const dock = useRef(null)
  const bar = useRef(null)

  useEffect(() => {
    const holder = dock.current
    const strip = bar.current
    const scroller = holder.parentElement
    let target = null
    let frame = 0

    /** 다른 쪽에 맞춰요. 거의 같으면 두어서 서로 되풀이하지 않아요 */
    const follow = (from, to) => { if (Math.abs(from.scrollLeft - to.scrollLeft) > 1) to.scrollLeft = from.scrollLeft }
    const measure = () => {
      frame = 0
      const blocks = [...scroller.querySelectorAll('.doc-body .tableWrapper, .doc-body pre')]
      const view = scroller.getBoundingClientRect().top + scroller.clientTop + scroller.clientHeight
      const found = wideTarget(blocks.map((el) => {
        const { top, bottom } = el.getBoundingClientRect()
        return { top, bottom, scrollWidth: el.scrollWidth, clientWidth: el.clientWidth }
      }), view)
      target = blocks[found] ?? null
      strip.hidden = !target
      if (!target) return
      strip.style.left = `${target.getBoundingClientRect().left + target.clientLeft - holder.getBoundingClientRect().left}px`
      strip.style.width = `${target.clientWidth}px`
      strip.firstChild.style.width = `${target.scrollWidth}px`
      follow(target, strip)
    }
    const later = () => { frame ||= requestAnimationFrame(measure) }
    // scroll 은 위로 올라오지 않아서 잡아 내려가며 들어요
    const onScroll = (e) => {
      if (e.target === scroller) later()
      else if (!target) return
      else if (e.target === strip) follow(strip, target)
      else if (e.target === target) follow(target, strip)
    }

    const sizes = new ResizeObserver(later) // 칸 크기 · 본문 높이 (그림이 늦게 뜨는 것도)
    sizes.observe(scroller)
    for (const child of scroller.children) if (child !== holder) sizes.observe(child)
    const edits = new MutationObserver(later) // 글을 고쳐 표가 커지거나 생기거나 없어질 때
    edits.observe(scroller, { childList: true, characterData: true, subtree: true })
    scroller.addEventListener('scroll', onScroll, true)
    window.addEventListener('resize', later)
    later()
    return () => {
      cancelAnimationFrame(frame)
      sizes.disconnect()
      edits.disconnect()
      scroller.removeEventListener('scroll', onScroll, true)
      window.removeEventListener('resize', later)
    }
  }, [])

  return (
    <div className="doc-wide" ref={dock} aria-hidden="true">
      <div className="doc-wide-bar" ref={bar} tabIndex={-1} hidden><div /></div>
    </div>
  )
}
