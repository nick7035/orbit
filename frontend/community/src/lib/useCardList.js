import { useEffect, useRef, useState } from 'react'
import { useBackKeep } from './back.js'
import { cardsOf, pull } from './recent.js'

/**
 * "더 보기"로 이어 보는 카드 목록.
 * 뒤로 가기로 돌아오면 보던 쪽들을 바로 그리고, 그 사이 바뀐 것(좋아요 수 · 지운 글)은 조용히 다시 받아요.
 *   load(쪽 번호, 화면의 마지막 줄) → { items, hasNext }
 *   name: 목록마다 다른 이름. 계정과 조건을 같이 넣어요. 바뀌면 부르는 쪽이 key 도 바꿔서 새로 그려요
 * @returns pages 가 비었으면 처음 불러오는 중이거나(error 없음) 실패(error)
 */
export function useCardList(load, name) {
  const [found, keep] = useBackKeep(name)
  const [state, setState] = useState({ pages: found ?? [], busy: false, error: null })
  const [turn, setTurn] = useState(0)
  const request = useRef(0) // 늦게 온 예전 응답은 버려요
  const { pages } = state

  useEffect(() => {
    let here = true
    const mine = ++request.current
    const alive = () => here && mine === request.current
    pull(load, found?.length ?? 1, alive).then(
      (next) => next && setState({ pages: next, busy: false, error: null }),
      // 보던 목록이 있으면 그대로 둬요
      (error) => alive() && setState((s) => (s.pages.length > 0 ? s : { ...s, error })),
    )
    return () => { here = false }
    // load 는 그릴 때마다 새로 만들어져요
  }, [turn])

  useEffect(() => {
    if (pages.length > 0) keep(pages)
  }, [pages, keep])

  const items = cardsOf(pages)

  const more = async () => {
    const mine = ++request.current
    setState((s) => ({ ...s, busy: true, error: null }))
    try {
      const page = await load(pages.length, items.at(-1)?.card)
      if (mine === request.current) setState((s) => ({ pages: [...s.pages, page], busy: false, error: null }))
    } catch (error) {
      if (mine === request.current) setState((s) => ({ ...s, busy: false, error }))
    }
  }

  const retry = () => {
    setState((s) => ({ ...s, error: null }))
    setTurn((n) => n + 1)
  }

  return { ready: pages.length > 0, items, hasNext: !!pages.at(-1)?.hasNext, busy: state.busy, error: state.error, more, retry }
}
