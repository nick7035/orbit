/**
 * 팀 클라우드 정렬 (이름 · 크기 · 등록자 · 수정일).
 *   팀 클라우드에 들어올 때마다 수정일 최근 것부터 (휴지통이면 삭제일 최근 것부터) — 저장하지 않아요
 *   날짜로 정렬하면 오늘 · 어제 · 이번 주 · 이번 달 · 그 전 달마다 묶어서 보여 줘요
 *   폴더는 늘 파일보다 위. 이름·날짜 정렬이면 폴더끼리도 같은 기준, 크기·등록자면 폴더는 이름순
 */
export const SORTS = [
  { key: 'name', label: '이름', first: 'asc' },
  { key: 'size', label: '크기', first: 'desc' },
  { key: 'uploader', label: '등록자', first: 'asc' },
  { key: 'date', label: '수정일', first: 'desc' },
]
/** 위쪽 정렬 칩에서 고르는 것 (등록자는 바로 옆에 거르기 칩이 있어서 빼요) */
export const CHIP_SORTS = SORTS.filter((s) => s.key !== 'uploader')
export const DEFAULT_SORT = { key: 'date', dir: 'desc' }

const collator = new Intl.Collator('ko', { numeric: true, sensitivity: 'base' })
const byName = (a, b) => collator.compare(a.name ?? '', b.name ?? '')
const time = (v) => (v ? Date.parse(v) || 0 : 0)

/** 그 칸에 맞는 첫 방향 (이름은 가나다순, 크기는 큰 것부터, 날짜는 최근 것부터) */
export const firstSort = (key) => ({ key, dir: SORTS.find((s) => s.key === key)?.first ?? 'asc' })

/** 같은 칸을 다시 누르면 방향만 바꾸고, 다른 칸이면 그 칸에 맞는 첫 방향으로 */
export function nextSort(current, key) {
  if (current.key === key) return { key, dir: current.dir === 'asc' ? 'desc' : 'asc' }
  return firstSort(key)
}

export function sortFiles(files, sort, trash) {
  const sign = sort.dir === 'asc' ? 1 : -1
  const dateOf = (f) => time(trash ? f.deletedAt : f.updatedAt)
  const compare = {
    name: byName,
    size: (a, b) => (a.sizeBytes ?? 0) - (b.sizeBytes ?? 0),
    uploader: (a, b) => collator.compare(a.uploadedBy?.name ?? '', b.uploadedBy?.name ?? ''),
    date: (a, b) => dateOf(a) - dateOf(b),
  }[sort.key] ?? byName
  // 값이 같으면 이름순으로 (방향과 상관없이 늘 같은 순서)
  return [...files].sort((a, b) => sign * compare(a, b) || byName(a, b))
}

/**
 * 날짜별 묶음: 정렬된 순서를 그대로 두고 이어진 파일끼리 묶어요.
 *   오늘 · 어제 · 이번 주(그제 ~ 6일 전) · 이번 달 · 그 전은 "2026년 10월" 처럼 달마다
 * @returns [{ key, label, files }]
 */
export function dateGroups(files, trash, now = new Date()) {
  const startOf = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()
  const today = startOf(now)
  const DAY = 86400000
  const labelOf = (iso) => {
    if (!iso) return { key: 'none', label: '날짜 없음' }
    const d = new Date(iso)
    const day = startOf(d)
    if (day >= today) return { key: 'today', label: '오늘' }
    if (day >= today - DAY) return { key: 'yesterday', label: '어제' }
    if (day >= today - 6 * DAY) return { key: 'week', label: '이번 주' }
    if (d.getFullYear() === now.getFullYear() && d.getMonth() === now.getMonth()) return { key: 'month', label: '이번 달' }
    return { key: `${d.getFullYear()}-${d.getMonth()}`, label: `${d.getFullYear()}년 ${d.getMonth() + 1}월` }
  }
  const groups = []
  for (const f of files) {
    const g = labelOf(trash ? f.deletedAt : f.updatedAt)
    const last = groups[groups.length - 1]
    if (last && last.key === g.key) last.files.push(f)
    else groups.push({ ...g, files: [f] })
  }
  return groups
}

export function sortFolders(folders, sort) {
  if (sort.key === 'name') return [...folders].sort((a, b) => (sort.dir === 'asc' ? 1 : -1) * byName(a, b))
  if (sort.key === 'date') {
    const sign = sort.dir === 'asc' ? 1 : -1
    return [...folders].sort((a, b) => sign * (time(a.updatedAt ?? a.createdAt) - time(b.updatedAt ?? b.createdAt)) || byName(a, b))
  }
  return [...folders].sort(byName)
}
