/**
 * 대시보드 위젯의 높낮이 맞추기 (화면과 상관없는 계산만).
 * 위젯마다 내용 길이가 달라서 그대로 두면 아래 끝이 들쭉날쭉해요. 아래에 남는 틈만큼 카드를 늘려서
 * 옆 위젯과 끝선이 맞고, 위아래 위젯이 빈틈없이 맞물리게 해요.
 */

const overlap = (a, b) => a.col < b.col + b.w && b.col < a.col + a.w

/** 줄 맞추기: 앞에서부터 자리가 남는 첫 줄에 넣고, 같은 줄은 가장 긴 위젯에 맞춰 위아래 선을 똑같이 해요 */
function inBands(items, cols) {
  const bands = []
  for (const it of items) {
    let band = bands.find((b) => b.used + it.w <= cols)
    if (!band) bands.push(band = { used: 0, rows: 0, list: [] })
    band.list.push({ ...it, col: band.used })
    band.used += it.w
    band.rows = Math.max(band.rows, it.need)
  }
  let row = 0
  return bands.flatMap((b) => {
    const list = b.list.map((p) => ({ ...p, row, rows: p.keep ? p.need : b.rows }))
    row += b.rows
    return list
  })
}

/** 쌓기: 가장 위의 빈자리에 놓고(CSS grid 의 dense 와 같은 규칙), 아래 위젯이나 맨 아래까지 늘려요 */
function stacked(items, cols) {
  const placed = []
  for (const it of items) {
    const free = (col, row) => !placed.some((p) => overlap(p, { col, w: it.w }) && p.row < row + it.need && row < p.row + p.need)
    // 가장 위의 빈자리는 맨 위이거나, 먼저 놓은 위젯의 바로 아래예요
    const tops = [...new Set([0, ...placed.map((p) => p.row + p.need)])].sort((a, b) => a - b)
    let spot = null
    for (const row of tops) {
      for (let col = 0; col + it.w <= cols && !spot; col++) if (free(col, row)) spot = { col, row }
      if (spot) break
    }
    placed.push({ ...it, ...spot })
  }
  const end = Math.max(0, ...placed.map((p) => p.row + p.need))
  return placed.map((p) => {
    const below = placed.filter((o) => o !== p && o.row >= p.row + p.need && overlap(o, p)).map((o) => o.row)
    return { ...p, rows: p.keep ? p.need : Math.min(end, ...below) - p.row }
  })
}

/** 얼마나 휑한지: 늘린 높이와 못 채운 빈칸을 제곱해서 더해요 (한 곳이 크게 비는 것이 조금씩 비는 것보다 나빠요) */
function emptiness(placed, cols) {
  const end = Math.max(0, ...placed.map((p) => p.row + p.rows))
  let sum = 0
  for (let c = 0; c < cols; c++) {
    let row = 0
    for (const p of placed.filter((o) => o.col <= c && c < o.col + o.w).sort((a, b) => a.row - b.row)) {
      sum += (p.row - row) ** 2 + (p.rows - p.need) ** 2
      row = p.row + p.rows
    }
    sum += (end - row) ** 2
  }
  return sum
}

/**
 * 자유 격자 배치. 되도록 같은 줄의 위아래 선을 맞추고, 높이 차이가 커서 휑해지면 짧은 위젯을 쌓아서 채워요.
 * @param items [{ id, w, rows, keep }] w 는 칸 수, rows 는 내용에 필요한 줄 수, keep 이면 늘리지 않아요 (크기를 끄는 중)
 * @returns {Map<id, { col, row, rows }>} 0 부터 세는 자리와 차지할 줄 수
 */
export function interlock(items, cols = 12) {
  const list = items.map((it) => ({ id: it.id, w: Math.min(cols, Math.max(1, it.w)), need: it.rows, keep: !!it.keep }))
  const bands = inBands(list, cols)
  const stack = stacked(list, cols)
  const best = emptiness(bands, cols) <= emptiness(stack, cols) * 1.25 ? bands : stack
  return new Map(best.map((p) => [p.id, { col: p.col, row: p.row, rows: p.rows }]))
}

/**
 * 기둥(2단·3단): 기둥마다 마지막 위젯을 늘려서 아래 끝을 맞춰요.
 * @param columns [[{ id, height, keep }]] 기둥별 위젯
 * @returns {Map<id, number>} 늘릴 높이(px)
 */
export function fillColumns(columns, gap) {
  const heights = columns.map((list) => list.reduce((sum, it) => sum + it.height, 0) + gap * Math.max(0, list.length - 1))
  const end = Math.max(0, ...heights)
  const out = new Map()
  columns.forEach((list, i) => {
    const last = list.at(-1)
    if (last && !last.keep) out.set(last.id, end - heights[i])
  })
  return out
}
