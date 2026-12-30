import { useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import './look.css'
import { installCardHover } from './cardHover.js'

// 마켓 카드 기울기·빛 (한 번만 설치돼요)
installCardHover()

/**
 * 찾기 화면 보기 방식 (일거리 찾기 · 전문가 찾기가 같은 값을 써요).
 *   list: 깔끔한 리스트 (원티드·위시켓)   card: 사진 중심 카드 (크몽)
 * 마지막에 고른 걸 이 브라우저에 기억해요. 처음에는 리스트예요 (마켓 웹 디자인: 위시켓처럼 한 줄씩).
 * (미니멀 표 보기는 뺐어요. 예전에 미니멀을 골랐으면 리스트로 보여요)
 */
export const LOOKS = [
  { value: 'list', label: '리스트' },
  { value: 'card', label: '카드' },
]
const KEY = 'orbit.market.look'
const valid = (v) => LOOKS.some((l) => l.value === v)

function read() {
  try {
    const v = localStorage.getItem(KEY)
    return valid(v) ? v : 'list'
  } catch {
    return 'list'
  }
}

export function useLook() {
  const [look, setLookState] = useState(read)
  const setLook = (v) => {
    if (!valid(v)) return
    setLookState(v)
    try {
      localStorage.setItem(KEY, v)
    } catch {
      /* 저장 못 해도 이번 화면에서는 바뀌어요 */
    }
  }
  return [look, setLook]
}

/** 리스트 · 카드 전환 버튼 */
export function LookSwitch({ look, onChange }) {
  return (
    <div className="lk-switch" role="group" aria-label="보기 방식">
      {LOOKS.map((l) => (
        <button key={l.value} type="button" aria-pressed={look === l.value} className={look === l.value ? 'is-on' : ''}
          onClick={() => onChange(l.value)}>
          <LookIcon kind={l.value} />{l.label}
        </button>
      ))}
    </div>
  )
}

function LookIcon({ kind }) {
  return <Icon name={kind === 'list' ? 'menu' : 'grid'} size={14} />
}
