/**
 * 브랜치 지도 배치 계산 (git log --graph 와 같은 방식).
 * commits 는 위→아래 그리는 순서(자식이 부모보다 먼저)여야 해요. 서버(/graph)가 그 순서로 줘요.
 *
 * 줄(lane) 규칙
 * - 어떤 줄도 기다리지 않던 커밋 = 브랜치 끝: 빈 줄을 새로 잡아요
 * - 첫 번째 부모는 같은 줄로 이어져요. 두 번째 부모(머지)는 그 부모를 기다리는 줄로, 없으면 새 줄로 가요
 * - 같은 커밋을 여러 줄이 기다리고 있었다면(갈라진 곳) 그 줄들이 여기로 모여요
 * - 받은 범위 밖의 부모는 맨 아래까지 이어진 점선으로 그려요
 */

export const ROW = 34 // 한 줄 높이
export const LANE = 16 // 줄 간격
const PAD = 12

export const LANE_COLORS = ['#3182f6', '#0b8a5b', '#d9480f', '#c2255c', '#0c8599', '#4e5968', '#b85d00', '#1b64da']

export const laneX = (col) => PAD + col * LANE
export const rowY = (row) => row * ROW + ROW / 2

/** 두 점을 세로로 부드럽게 잇는 곡선 */
function curve(x1, y1, x2, y2) {
  const my = (y1 + y2) / 2
  return `C ${x1} ${my} ${x2} ${my} ${x2} ${y2}`
}

/**
 * start(자식 위치) → lane(그 줄을 타고) → (toRow, toCol)(부모 위치)
 * toCol 이 null 이면 아래 끝까지 (받은 범위 밖의 부모)
 */
export function edgePath(fromRow, fromCol, lane, toRow, toCol) {
  const sx = laneX(fromCol)
  const sy = rowY(fromRow)
  const ex = laneX(toCol ?? lane)
  const ey = toCol == null ? rowY(toRow) - ROW / 2 : rowY(toRow)
  if (fromCol === lane && lane === (toCol ?? lane)) return `M ${sx} ${sy} L ${ex} ${ey}`
  if (toRow - fromRow <= 1) return `M ${sx} ${sy} ${curve(sx, sy, ex, ey)}`
  let d = `M ${sx} ${sy}`
  let y = sy
  if (fromCol !== lane) {
    // 다음 줄에서 자기 줄로 들어가요
    y = rowY(fromRow + 1)
    d += ` ${curve(sx, sy, laneX(lane), y)}`
  }
  if (lane !== (toCol ?? lane)) {
    const y2 = rowY(toRow - 1)
    if (y2 > y) d += ` L ${laneX(lane)} ${y2}`
    d += ` ${curve(laneX(lane), Math.max(y, y2), ex, ey)}`
  } else {
    d += ` L ${ex} ${ey}`
  }
  return d
}

/**
 * @param commits [{ sha, parents: [sha] }] 그리는 순서
 * @returns {{ nodes: [{ commit, row, col, color }], edges: [{ d, color, open }], lanes: number }}
 */
export function layout(commits) {
  const lanes = [] // 줄마다 기다리는 커밋 sha (없으면 null)
  const laneColor = []
  const pending = [] // 줄마다 그 줄로 들어오는 선의 시작점들 [{ fromRow, fromCol, color }]
  const nodes = []
  const edges = []
  let colorSeq = 0
  let maxLanes = 0

  const freeLane = () => {
    const i = lanes.indexOf(null)
    return i < 0 ? lanes.length : i
  }
  const openLane = (sha) => {
    const i = freeLane()
    lanes[i] = sha
    laneColor[i] = LANE_COLORS[colorSeq++ % LANE_COLORS.length]
    pending[i] = []
    return i
  }

  commits.forEach((c, row) => {
    let col = lanes.indexOf(c.sha)
    if (col < 0) col = openLane(c.sha) // 브랜치 끝
    const color = laneColor[col]

    // 이 커밋을 기다리던 줄을 모두 여기로 모아요
    for (let i = 0; i < lanes.length; i++) {
      if (lanes[i] !== c.sha) continue
      for (const s of pending[i] || []) edges.push({ d: edgePath(s.fromRow, s.fromCol, i, row, col), color: s.color })
      pending[i] = []
      if (i !== col) lanes[i] = null
    }
    nodes.push({ commit: c, row, col, color })

    const parents = c.parents || []
    if (parents.length === 0) {
      lanes[col] = null
    } else {
      lanes[col] = parents[0]
      pending[col] = [{ fromRow: row, fromCol: col, color }]
      for (const p of parents.slice(1)) {
        let j = lanes.indexOf(p)
        if (j < 0) j = openLane(p)
        pending[j].push({ fromRow: row, fromCol: col, color: laneColor[j] })
      }
    }
    while (lanes.length && lanes[lanes.length - 1] == null) lanes.pop()
    maxLanes = Math.max(maxLanes, lanes.length, col + 1)
  })

  // 받은 범위 밖으로 이어지는 선 (점선)
  lanes.forEach((sha, i) => {
    if (sha == null) return
    for (const s of pending[i] || []) {
      edges.push({ d: edgePath(s.fromRow, s.fromCol, i, commits.length, null), color: s.color, open: true })
    }
  })

  return { nodes, edges, lanes: Math.max(maxLanes, 1) }
}

/** headSha 에서 부모를 따라 닿는 커밋만 (지금 브랜치만 보기) */
export function reachable(commits, headSha) {
  const bySha = new Map(commits.map((c) => [c.sha, c]))
  const seen = new Set()
  const stack = headSha ? [headSha] : []
  while (stack.length) {
    const s = stack.pop()
    if (seen.has(s) || !bySha.has(s)) continue
    seen.add(s)
    stack.push(...bySha.get(s).parents)
  }
  return commits.filter((c) => seen.has(c.sha))
}
