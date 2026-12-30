import { useEffect, useId, useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import { readRecent, rememberSearch, saveRecent } from './searchTerms.js'
import './search.css'

/**
 * 마켓 검색창. 서비스 홈·서비스 찾기·전문가 찾기·일거리 찾기가 모두 이 하나를 써요.
 * 누르면 내가 최근에 찾은 말 5개가 아래에 열려요 (없으면 안 열려요). ↑↓ 와 Enter 로 고르고, Delete 로 지우고, Esc 면 닫혀요.
 *
 *   <SearchBox value={q} onSearch={setQ} placeholder="어떤 일을 맡기고 싶으세요?" label="서비스 검색" />
 *
 * @param keepOnClear true 면 글자를 다 지워도 보던 결과를 그대로 두고, 빈 칸으로 검색을 눌렀을 때만 onSearch('') 를 불러요
 * @param recent false 면 검색창만 쓰고, 찾은 말을 남기지 않아요 (관리자 화면)
 */
export default function SearchBox({ value = '', onSearch, placeholder, label = '검색', recent = true, keepOnClear = false }) {
  const [text, setText] = useState(value)
  const [open, setOpen] = useState(false)
  const [cursor, setCursor] = useState(-1)
  const [terms, setTerms] = useState([])
  const listId = useId()
  useEffect(() => setText(value), [value])

  const shown = open && terms.length > 0
  const show = (on) => {
    if (recent && on) setTerms(readRecent())
    setOpen(recent && on)
    setCursor(-1)
  }
  const pick = (term) => { show(false); setText(term); rememberSearch(term); onSearch(term) }
  const forget = (next) => { saveRecent(next); setTerms(next); setCursor(-1) }
  const submit = (e) => {
    e.preventDefault()
    const q = text.trim()
    if (shown && cursor >= 0) return pick(terms[cursor])
    show(false)
    if (!q && !value) return
    if (recent && q && q !== value) rememberSearch(q)
    onSearch(q)
  }
  const onKey = (e) => {
    if (e.key === 'Escape' && shown) { e.preventDefault(); show(false) }
    if (e.key === 'Delete' && shown && cursor >= 0) { e.preventDefault(); forget(terms.filter((_, i) => i !== cursor)) }
    if (!recent || (e.key !== 'ArrowDown' && e.key !== 'ArrowUp')) return
    e.preventDefault()
    if (!shown) return show(true)
    const step = e.key === 'ArrowDown' ? 1 : -1
    setCursor((c) => (c < 0 ? (step > 0 ? 0 : terms.length - 1) : (c + step + terms.length) % terms.length))
  }

  return (
    <form className="mh-search" role="search" onSubmit={submit}
      onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) show(false) }}>
      <Icon name="search" size={21} />
      <input type="search" value={text} maxLength={100} placeholder={placeholder} aria-label={label} autoComplete="off"
        {...(recent && { role: 'combobox', 'aria-expanded': shown, 'aria-controls': listId, 'aria-autocomplete': 'none', 'aria-activedescendant': shown && cursor >= 0 ? `${listId}-${cursor}` : undefined })}
        onFocus={() => show(true)} onClick={() => { if (!open) show(true) }} onKeyDown={onKey}
        onChange={(e) => {
          setText(e.target.value)
          show(!e.target.value) // 적기 시작하면 최근 검색어는 비켜 줘요
          if (!e.target.value && value && !keepOnClear) onSearch('')
        }} />
      <button type="submit">검색</button>
      {shown && (
        <div className="mh-search-pop" onPointerDown={(e) => e.preventDefault()}>
          <div className="mh-search-pop-head">
            <p>최근 검색어</p>
            <button type="button" onClick={() => forget([])}>전체 지우기</button>
          </div>
          <ul role="listbox" id={listId} aria-label="최근 검색어">
            {terms.map((term, i) => (
              <li key={term} role="presentation" className={i === cursor ? 'is-cursor' : undefined} onPointerEnter={() => setCursor(i)}>
                <span id={`${listId}-${i}`} role="option" aria-selected={i === cursor} onClick={() => pick(term)}>
                  <Icon name="clock" size={16} /><span>{term}</span>
                </span>
                <button type="button" aria-label={`${term} 지우기`} title="지우기" onClick={() => forget(terms.filter((t) => t !== term))}><Icon name="close" size={14} /></button>
              </li>
            ))}
          </ul>
        </div>
      )}
    </form>
  )
}
