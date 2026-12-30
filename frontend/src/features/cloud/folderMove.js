/* 폴더를 어디로 옮길 수 있는지 · 누른 곳이 옮기기 자리인지. 화면 없이 시험해요. 서버(CloudService)와 같은 규칙이에요 */

const LAUNCHPAD = 'Launchpad 설계도'

const isLaunchpadTop = (folder) => !!folder && folder.parentId == null && folder.name === LAUNCHPAD

/** 설계도 폴더(맨 위 "Launchpad 설계도" 와 그 바로 아래)는 옮길 수 없어요. 자리로 알아보기 때문이에요 */
export const isDesignFolder = (folder, byId) => isLaunchpadTop(folder) || isLaunchpadTop(byId.get(folder.parentId))

/** id 가 ancestorId 자신이거나 그 아래인지 */
export function isInside(id, ancestorId, byId) {
  const seen = new Set()
  for (let cur = id; cur != null && !seen.has(cur); cur = byId.get(cur)?.parentId) {
    if (cur === ancestorId) return true
    seen.add(cur)
  }
  return false
}

/** files · folders 를 target(null = 맨 위)에 놓을 수 있는지. 옮길 것이 하나도 없으면(지금 있는 곳) 못 놓아요 */
export function canDrop(target, files, folders, byId) {
  if (folders.some((f) => target != null && isInside(target, f.id, byId))) return false
  if (folders.length && isLaunchpadTop(byId.get(target))) return false
  return files.some((f) => (f.folderId ?? null) !== target) || folders.some((f) => (f.parentId ?? null) !== target)
}

/**
 * 누른 곳에서 끌면 무엇을 할지. 'move'(옮기기) · 'select'(네모로 고르기) · 'none'(둘 다 아님).
 * 옮기기 자리 = 이름(아이콘 포함), 고른 줄, 아이콘 칸, 폴더 칸. 그 안의 다른 버튼 · 체크는 둘 다 아니에요
 */
export function dragZone(el) {
  if (el.closest('input, textarea, select, label, a')) return 'none'
  const button = el.closest('button')
  if (button && !button.matches('.file-name, .cl-a-gopen, .cl-a-folder-open')) return 'none'
  const item = el.closest('[data-pick]')
  if (!item) return 'select'
  if (item.matches('[data-picked], .cl-a-gitem, .cl-a-folder')) return 'move'
  return el.closest('.file-name > :not(.file-where)') ? 'move' : 'select'
}
