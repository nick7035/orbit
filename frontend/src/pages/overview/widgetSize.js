import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useState } from 'react'

/**
 * 위젯 크기 단계
 * - 본문 너비로 xs · s · m · l 을 정해요 (경계 280 / 440 / 680, 경계 근처에서 왔다 갔다 하지 않게 ±8px 완충).
 *   단 첫 측정은 완충 없이 정확한 경계로 정해요 (273.5px 면 바로 xs).
 * - 높이를 정한 위젯은 높이도 봐요: 160px 이하면 xs, 200px 미만(short)이면 한 단계 낮춰요.
 * - 높이를 정하지 않은(자동) 위젯은 높이로 정보량을 정하지 않아요 (내용 → 높이 → 내용 되먹임을 막으려고).
 * JS 는 "무엇을 그릴지", CSS 는 "모양" (data-tier / data-htier 속성 선택자).
 */

export const BOUNDS = [280, 440, 680]
export const BUFFER = 8
export const TIERS = ['xs', 's', 'm', 'l']
export const TIER_NAME = { xs: '아주 좁게', s: '좁게', m: '보통', l: '넓게' }
export const rank = (tier) => TIERS.indexOf(tier)
export const atLeast = (tier, min) => rank(tier) >= rank(min)

const SHORT_H = 200
const TALL_H = 480
const XS_H = 160

const DEFAULT_SIZE = { tier: 'l', heightTier: 'auto', height: null, fixed: false, cardCols: 2, viewTier: 'l' }
export const WidgetSizeContext = createContext(DEFAULT_SIZE)
/** 편집 중에만 값이 있어요 (보기 모드에서는 null 이라 보고 때문에 다시 그리지 않아요) */
export const WidgetReportContext = createContext(null)

export const useWidgetSize = () => useContext(WidgetSizeContext)

/** 너비 → 단계 번호. prev 가 없으면 정확한 경계, 있으면 올라갈 때 경계+8 이상 · 내려갈 때 경계−8 이하에서만 바뀌어요 */
export function widthIndex(width, prev = null) {
  if (prev == null) return width < BOUNDS[0] ? 0 : width < BOUNDS[1] ? 1 : width < BOUNDS[2] ? 2 : 3
  let i = prev
  while (i < 3 && width >= BOUNDS[i] + BUFFER) i++
  while (i > 0 && width <= BOUNDS[i - 1] - BUFFER) i--
  return i
}

/** 너비 단계 + 정한 높이 → 그리는 단계 */
export function tierOf(index, height) {
  if (height != null && height <= XS_H) return 'xs'
  if (index === 0) return 'xs'
  if (height != null && height < SHORT_H) return TIERS[Math.max(1, index - 1)]
  return TIERS[index]
}

export const heightTierOf = (height) => (height == null ? 'auto' : height < SHORT_H ? 'short' : height < TALL_H ? 'normal' : 'tall')

// ---------------------------------------------------------------- 공유 ResizeObserver (위젯마다 만들지 않고 하나만)
const callbacks = new WeakMap() // el → Set<(width, height) => void>
let observer = null
const boxOf = (e) => {
  const b = e.borderBoxSize?.[0]
  return b ? [b.inlineSize, b.blockSize] : [e.target.getBoundingClientRect().width, e.target.getBoundingClientRect().height]
}

/** 요소의 테두리 상자 크기가 바뀔 때마다 cb(width, height). 돌려주는 함수로 해제 */
export function observeSize(el, cb) {
  if (!observer) {
    observer = new ResizeObserver((entries) => {
      for (const e of entries) {
        const [w, h] = boxOf(e)
        callbacks.get(e.target)?.forEach((fn) => fn(w, h))
      }
    })
  }
  let set = callbacks.get(el)
  if (!set) {
    set = new Set()
    callbacks.set(el, set)
    observer.observe(el)
  }
  set.add(cb)
  return () => {
    set.delete(cb)
    if (!set.size) {
      observer.unobserve(el)
      callbacks.delete(el)
    }
  }
}

/** 편집 사이드바가 격자 옆에 붙어 영역을 줄이고 있으면 그 폭 (하단 시트면 0) */
function sideShare() {
  const side = document.querySelector('.hd-side')
  if (!side || getComputedStyle(side).position === 'fixed') return 0
  return side.offsetWidth + 18
}

const padOf = (tier) => (tier === 'xs' || tier === 's' ? 16 : 20)

/**
 * WidgetFrame 이 쓰는 훅. 본문(.hd-widget-body)을 재서 양자화된 값만 돌려줘요.
 * viewTier: 편집 사이드바를 닫았을 때 예상되는 단계 (편집 중에만 다를 수 있어요)
 * arrange·cols12: 가로 정렬(rows)이면 영역 폭 × 칸 수로 예상해요
 */
export function useWidgetBox(bodyRef, { height, editing, areaRef, arrange, cols12 }) {
  const [box, setBox] = useState({ index: null, view: null, cols: 2 })

  useLayoutEffect(() => {
    const el = bodyRef.current
    if (!el) return undefined
    let last = el.getBoundingClientRect().width
    const apply = (width) => {
      if (!(width > 0)) return
      last = width
      setBox((cur) => {
        const index = widthIndex(width, cur.index)
        let view = index
        if (editing) {
          const area = areaRef?.current?.getBoundingClientRect().width
          const extra = sideShare()
          if (area && extra) {
            const viewWidth = arrange === 'rows'
              ? Math.max(280, ((area + extra + 16) * cols12) / 12 - 16)
              : ((width + 16) * (area + extra)) / area - 16
            view = widthIndex(viewWidth, cur.view)
          }
        }
        const pad = padOf(tierOf(index, null))
        const cols = Math.max(1, Math.floor((width - 2 * pad + 8) / 178)) // CSS minmax(170px, 1fr) + 간격 8px
        return cur.index === index && cur.view === view && cur.cols === cols ? cur : { index, view, cols }
      })
    }
    apply(last) // 첫 그림 전에 실제 너비로
    const offBody = observeSize(el, apply)
    // 영역 폭이 바뀌어도(1180px 를 지나 사이드바가 시트로 바뀔 때 등) 예상 단계를 다시 계산해요
    const area = editing ? areaRef?.current : null
    const offArea = area ? observeSize(area, () => apply(last)) : null
    return () => {
      offBody()
      offArea?.()
    }
  }, [bodyRef, editing, areaRef, arrange, cols12])

  const index = box.index ?? 2
  const tier = tierOf(index, height)
  const viewTier = editing ? tierOf(box.view ?? index, height) : tier
  const heightTier = heightTierOf(height)
  return useMemo(
    () => ({ tier, heightTier, height: height ?? null, fixed: height != null, cardCols: box.cols, viewTier }),
    [tier, heightTier, height, box.cols, viewTier],
  )
}

/** 위젯 안에서 자기 "자동 개수"를 위로 알려요 (사이드바의 "자동 (지금 N개)") */
export function useReportAuto(count) {
  const report = useContext(WidgetReportContext)
  useEffect(() => {
    report?.({ autoCount: count })
  }, [report, count])
}

// ---------------------------------------------------------------- 자동 개수

/** 단계별 자동 개수 (높이가 자동일 때) */
export const AUTO_BY_TIER = { xs: 3, s: 4, m: 6, l: 8 }

/**
 * CSS 와 맞춘 높이(px). 1줄 목록(36+구분선) / 2줄 목록 / 카드 한 줄 / 묶음 제목+첫 줄 / "N개 더 보기" / 제목줄
 * notice: 공지 한 줄(제목+작은 글), noticeL: 본문 첫 줄까지, tl: 타임라인 막대 줄, load: 담당자·기여도 줄
 */
export const ROW_PX = { load: 32, list: 39, list2: 48, card: 116, group: 41, more: 32, head: 40, notice: 42, noticeL: 56, tl: 34 }
/** 내 일 요약 상자 높이 (줄 수에 따라) */
export const memoExtra = (lines) => 56 + 25 * lines

/**
 * 높이를 정한 위젯에서 "들어가는 만큼" 몇 개를 보여 줄지.
 * 1) 전부 들어가면 전부, 2) 아니면 "더 보기" 줄을 뺀 예산으로 다시 셈. 높이가 자동이면 단계별 개수.
 * costOf(item, index) 가 항목 하나의 높이예요 (묶음 제목·카드 열 수까지 반영하려고 함수로 받아요).
 * uncapped: items 보다 많아도 들어가는 만큼을 돌려줘요 (사이드바 "자동 (지금 N개)" 용, 최대 50)
 */
export function autoCountBy(size, items, costOf, extra = 0, uncapped = false) {
  const total = uncapped ? Math.max(items.length, 50) : items.length
  if (!size.fixed) return uncapped ? AUTO_BY_TIER[size.tier] ?? 8 : Math.min(items.length, AUTO_BY_TIER[size.tier] ?? 8)
  const budget = size.height - 2 * padOf(size.tier) - ROW_PX.head - extra
  const run = (room) => {
    let used = 0
    let n = 0
    for (let i = 0; i < total; i++) {
      const cost = costOf(items[i], i)
      if (used + cost > room) break
      used += cost
      n++
    }
    return n
  }
  if (!uncapped && run(budget) >= items.length) return items.length
  return Math.max(1, run(budget - ROW_PX.more))
}

export const autoCount = (size, items, rowPx, extra = 0) => autoCountBy(size, items, () => rowPx, extra)

/**
 * 위젯이 쓰는 개수: widget.limit 이 있으면 그 값, 없으면 지금 크기에 들어가는 만큼.
 * 사이드바에는 사용자 limit 을 적용하기 전 "자동" 개수를 (사이드바를 닫았을 때 단계 기준으로) 알려요.
 */
export function useLimit(size, widgetLimit, items, costOf, extra = 0) {
  const fit = autoCountBy(size, items, costOf, extra)
  const auto = autoCountBy({ ...size, tier: size.viewTier }, items, costOf, extra, true)
  useReportAuto(auto)
  return widgetLimit ?? fit
}
