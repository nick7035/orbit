/* 휴지통 영구 삭제 요청의 주소. 화면 없이 시험해요 */

/** 시각 글을 견줄 수 있게: [초까지의 ms, 초 아래 자리(9자리 글)]. Date 는 ms 까지만이라 마이크로초를 잃어요 */
function parts(time) {
  const [, head, fraction = '', zone] = /^(.*?T\d\d:\d\d(?::\d\d)?)(?:\.(\d+))?(Z|[+-]\d\d:?\d\d)?$/.exec(time)
  return [Date.parse(`${head}${zone ?? ''}`), fraction.padEnd(9, '0')]
}

const later = (a, b) => {
  const [am, af] = parts(a)
  const [bm, bf] = parts(b)
  return am !== bm ? am > bm : af > bf
}

/** 고른 것들의 deletedAt 중 가장 늦은 것 (서버가 준 글 그대로). 없으면 null */
export const latestDeletedAt = (items) =>
  items.reduce((latest, { deletedAt }) => (deletedAt && (!latest || later(deletedAt, latest)) ? deletedAt : latest), null)

/**
 * 나눠 보낼 주소의 ? 뒤. ids= 는 늘 붙여요 — 옛 서버는 folderIds 를 몰라서, ids 가 없으면 휴지통을 전부 비워요.
 * until 은 확인 창을 열 때 본 것까지만 지우게 해요 (+ 는 %2B 로 바꿔 보내요)
 */
export function purgeQueries(files, dirs, until, size = 200) {
  const items = [...files.map((f) => ['ids', f.id]), ...dirs.map((d) => ['folderIds', d.id])]
  const out = []
  for (let i = 0; i < items.length; i += size) {
    const chunk = items.slice(i, i + size)
    const of = (key) => chunk.filter(([k]) => k === key).map(([, id]) => id).join(',')
    out.push([`ids=${of('ids')}`, of('folderIds') && `folderIds=${of('folderIds')}`, until && `until=${encodeURIComponent(until)}`]
      .filter(Boolean).join('&'))
  }
  return out
}
