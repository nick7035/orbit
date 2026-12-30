// 화면 크기는 작게 · 원래대로 · 크게 세 가지뿐이에요. 여러 번 눌러도 더 작아지거나 커지지 않아요
// (숫자는 Electron 의 zoomLevel. -1 은 약 83%, 1 은 120%)
const SMALL = -1
const NORMAL = 0
const LARGE = 1

/** 단축키(Ctrl + / Ctrl -)로 한 칸 옮긴 크기. 세 가지 안에서만 움직여요 */
function stepZoom(level, dir) {
  if (dir > 0) return level < NORMAL ? NORMAL : LARGE
  return level > NORMAL ? NORMAL : SMALL
}

module.exports = { SMALL, NORMAL, LARGE, stepZoom }
