import { createContext, useContext, useEffect, useId } from 'react'

/**
 * 저장하지 않은 글이 있는지 모아 두는 곳. 창을 닫기 전에 물어볼 때 써요.
 *   const unsaved = useRef(new Set()).current
 *   <UnsavedContext value={unsaved}> …폼들… </UnsavedContext>
 *   if (!unsaved.size || (await dialog.confirm(DISCARD))) 닫기()
 * 안쪽 폼은 useUnsaved(고친 게 있는지) 만 부르면 돼요. 감싼 곳이 없으면 아무 일도 하지 않아요
 */
export const UnsavedContext = createContext(null)

export function useUnsaved(dirty) {
  const set = useContext(UnsavedContext)
  const id = useId()
  useEffect(() => {
    if (!set || !dirty) return undefined
    set.add(id)
    return () => { set.delete(id) }
  }, [set, id, dirty])
}

/** 물어볼 때 쓰는 문구 (AskDialog 의 confirm · askConfirm) */
export const DISCARD = {
  title: '쓰던 내용을 버릴까요?',
  description: '아직 저장하지 않은 내용이 있어요. 닫으면 사라져요.',
  confirmText: '버리고 닫기',
  danger: true,
}
