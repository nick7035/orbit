import { useEffect, useState } from 'react'
import { getLoginUser } from '../../../auth.js'

/**
 * 한 번 받은 목록을 이 창에서만 기억해요. 메뉴를 오갈 때 화면을 비우지 않고 아까 본 것을 바로 보여 준 다음,
 * 화면이 뒤에서 새로 받아 바꿔 끼워요 (받는 일은 화면이 그대로 해요. 여기는 기억만 해요).
 * 고치는 칸(입력란)을 채우는 데에는 쓰지 않아요. 예전 값을 채운 채 저장하면 새 값을 덮어써요.
 * 새로고침하거나 다른 계정으로 바뀌면 지워져요.
 */
const MAX = 40
const store = new Map()
let owner

function mine() {
  const id = getLoginUser()?.id ?? null
  if (id !== owner) {
    store.clear()
    owner = id
  }
  return store
}

/** 기억해 둔 것. 없으면 null */
export const recall = (name) => mine().get(name) ?? null

export function keep(name, value) {
  const s = mine()
  s.delete(name) // 최근 것이 뒤로 가게
  s.set(name, value)
  if (s.size > MAX) s.delete(s.keys().next().value)
}

/** useState(null) 처럼 쓰는데, 아까 본 것이 있으면 그것으로 시작해요. name 은 화면이 떠 있는 동안 바꾸지 않아요 */
export function useKept(name) {
  const [value, setValue] = useState(() => recall(name))
  useEffect(() => {
    if (value != null) keep(name, value)
  }, [name, value])
  return [value, setValue]
}
