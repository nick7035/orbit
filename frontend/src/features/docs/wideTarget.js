/* 화면 아래에 붙는 가로 스크롤바(WideScroll.jsx)가 따라갈 블록 고르기. 화면 없이 시험해요 */

/**
 * 옆으로 넘치는 블록 중 보이는 아래 끝을 가로지르는 것 하나 (윗부분은 보이고 자기 스크롤바는 아래로 가려진 것).
 * 블록: { top, bottom, scrollWidth, clientWidth }. 없으면 -1 — 자기 스크롤바가 보이면 막대를 두 개 보이지 않아요
 */
export const wideTarget = (blocks, viewBottom) =>
  blocks.findIndex((b) => b.scrollWidth > b.clientWidth && b.top < viewBottom && b.bottom > viewBottom + 1)
