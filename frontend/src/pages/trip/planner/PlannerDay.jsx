import { Fragment, useEffect, useRef, useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import { DayWeatherLine } from '../DayWeather.jsx'
import { formatDateLabel, formatDuration, kindText, timeRange } from '../tripCodes.js'
import { formatDistance, lastCategory } from '../placeShared.jsx'
import { menuScope } from '../../../components/AppContextMenu.jsx'
import { isComposingKey } from '../../../ime.js'
import PlaceQuickAdd from './PlaceQuickAdd.jsx'
import { distanceM, openTripAi, routeUrl } from './plannerLib.js'

/** 하루 계획: 제목(접기·날씨) → 순서대로 들른 곳(사이에 거리·길찾기) → 장소 추가 칸. 다른 날의 일정이나 가고 싶은 곳을 끌어다 놓을 수 있어요 */
export default function PlannerDay({ teamId, area, plan, weather, clashIds, selectedId, hasMap, drag, onDrag, actions }) {
  const { day, title, color, items, byId, outside } = plan
  const [folded, setFolded] = useState(false)
  const [over, setOver] = useState(false)
  const depth = useRef(0) // 안쪽 칸을 지날 때 표시가 깜빡이지 않게
  const canDrop = drag && !outside && !(drag.stop && drag.stop.day === day)
  const doneCount = items.filter((i) => i.done).length

  return (
    <section id={`pl-day-${day}`} data-spy={`day-${day}`} className={`pl-day${over && canDrop ? ' is-over' : ''}`} style={{ '--day': color }} aria-label={title}
      onDragEnter={() => { depth.current += 1; if (canDrop) setOver(true) }}
      onDragLeave={() => { depth.current -= 1; if (depth.current <= 0) { depth.current = 0; setOver(false) } }}
      onDragOver={(e) => { if (canDrop) e.preventDefault() }}
      onDrop={(e) => {
        e.preventDefault()
        depth.current = 0
        setOver(false)
        if (canDrop) actions.drop(drag, day)
        onDrag(null)
      }}>
      <header className="pl-day-head">
        <button type="button" className="pl-fold" aria-expanded={!folded} aria-label={`${title} ${folded ? '펼치기' : '접기'}`} onClick={() => setFolded(!folded)}>
          <Icon name={folded ? 'chevron' : 'chevronDown'} size={16} />
        </button>
        <h3>
          <button type="button" className="pl-day-title" onClick={() => actions.focusDay(day)} title="지도에서 이 날만 보기">
            {formatDateLabel(day)}
          </button>
          <span className="pl-day-no">{title}</span>
          <DayWeatherLine forecast={weather.get(day)} />
        </h3>
        <span className="pl-day-tools">
          {items.length > 0 && <span className="muted small num">{doneCount > 0 ? `${doneCount}/${items.length} 완료` : `${items.length}곳`}</span>}
          {!outside && <button type="button" className="link-button" onClick={openTripAi}><Icon name="sparkles" size={13} /> AI 추천</button>}
        </span>
      </header>

      {!folded && (
        <>
          {items.length > 0 && (
            <ol className="pl-stops">
              {items.map((item, i) => {
                const prev = i > 0 ? byId[items[i - 1].placeId] : null
                const here = byId[item.placeId]
                const far = prev?.lat != null && here?.lat != null && prev.id !== here.id ? distanceM(prev, here) : null
                return (
                  <Fragment key={item.id}>
                    {far != null && (
                      <li className="pl-leg">
                        <span className="num">직선 {formatDistance(far)}</span>
                        <a href={routeUrl(prev, here)} target="_blank" rel="noopener noreferrer">길찾기</a>
                      </li>
                    )}
                    <Stop teamId={teamId} area={area} item={item} no={i + 1} place={here} clash={clashIds.has(item.id)}
                      selected={here && here.id === selectedId} hasMap={hasMap} onDrag={onDrag} actions={actions} />
                  </Fragment>
                )
              })}
            </ol>
          )}
          {outside ? (
            <p className="muted small pl-day-note">여행 기간 밖의 일정이에요. 여행 날짜로 끌어 옮기거나 지워 주세요.</p>
          ) : (
            <div className="pl-day-add">
              <PlaceQuickAdd teamId={teamId} area={area} placeholder="장소 추가"
                onPick={(p) => actions.addPlace(day, p)} onText={(t) => actions.addText(day, t)} />
              <button type="button" className="icon-btn pl-round" aria-label="시간·종류까지 직접 적어서 추가" title="시간·종류까지 직접 적어서 추가"
                onClick={() => actions.addDetailed(day)}><Icon name="edit" size={16} /></button>
            </div>
          )}
        </>
      )}
    </section>
  )
}

function Stop({ teamId, area, item, no, place, clash, selected, hasMap, onDrag, actions }) {
  const [memo, setMemo] = useState(null) // null 이면 읽기, 글자면 고치는 중
  const [linking, setLinking] = useState(false) // 직접 적은 일정을 지도의 장소와 잇는 중
  const memoRef = useRef(null)
  const cancelled = useRef(false)
  const [saving, setSaving] = useState(false)
  const [failed, setFailed] = useState(false)
  const editing = memo != null
  useEffect(() => {
    if (editing) memoRef.current?.focus()
  }, [editing])

  const startMemo = () => {
    cancelled.current = false
    setFailed(false)
    setMemo(item.memo ?? '')
  }
  // 저장이 끝난 뒤에 닫아요. 실패하면 적은 글을 그대로 두고 다시 저장할 수 있게 해요
  const saveMemo = async () => {
    if (saving) return
    const next = memo.trim()
    if (cancelled.current || next === (item.memo ?? '')) {
      setMemo(null)
      return
    }
    setSaving(true)
    setFailed(false)
    try {
      await actions.patch(item, { memo: next || null })
      setMemo(null)
    } catch {
      setFailed(true)
    } finally {
      setSaving(false)
    }
  }

  return (
    <li id={`pl-stop-${item.id}`} className={`pl-stop${item.done ? ' is-done' : ''}${selected ? ' is-on' : ''}`} draggable={!editing && !linking}
      onDragStart={(e) => { e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', item.title); onDrag({ stop: item }) }}
      onDragEnd={() => onDrag(null)}
      ref={menuScope(() => ({
        title: item.title,
        items: [
          { key: 'ps-edit', label: '시간·이름 고치기', icon: 'edit', onSelect: () => actions.edit(item) },
          { key: 'ps-memo', label: item.memo ? '메모 고치기' : '메모 쓰기', icon: 'note', onSelect: startMemo },
          { key: 'ps-done', label: item.done ? '완료 취소' : '완료로 표시', icon: 'checkCircle', onSelect: () => actions.toggleDone(item) },
          place && { key: 'ps-place', label: '장소 정보', icon: 'info', onSelect: () => actions.openPlace(place) },
          { divider: true },
          { key: 'ps-del', label: '일정 지우기', icon: 'trash', danger: true, onSelect: () => actions.remove(item) },
        ],
      }))}>
      <button type="button" className={`pl-no${place ? '' : ' is-off'}`} onClick={() => place && actions.select(place.id)}
        disabled={!place || !hasMap} title={!hasMap ? undefined : place ? '지도에서 보기' : '직접 적은 곳이라 지도에 없어요'} aria-label={`${no}번째${place && hasMap ? ', 지도에서 보기' : ''}`}>{no}</button>
      <div className="pl-stop-main">
        <div className="pl-stop-top">
          <button type="button" className="pl-stop-title" onClick={() => (place && hasMap ? actions.select(place.id) : actions.edit(item))}>{item.title}</button>
          {item.kind !== 'NORMAL' && <span className="pill accent">{kindText(item)}</span>}
          {clash && <span className="pill warn" title="같은 시간대에 다른 일정이 있어요">시간 겹침</span>}
        </div>
        <p className="pl-stop-meta">
          <button type="button" className="pl-time num" onClick={() => actions.edit(item)} title="시간 고치기">
            {item.startTime ? timeRange(item) : '시간 정하기'}
          </button>
          {item.durationMinutes > 0 && <span>{formatDuration(item.durationMinutes)}</span>}
          <span>{place ? lastCategory(place.category) || kindText(item) : kindText(item)}</span>
          {item.placeName && item.placeName !== item.title && <span>{item.placeName}</span>}
          {!place && hasMap && <button type="button" className="link-button pl-link" aria-expanded={linking} onClick={() => setLinking(!linking)}>{linking ? '그만두기' : '지도에 표시하기'}</button>}
        </p>
        {linking && !place && (
          <PlaceQuickAdd teamId={teamId} area={area} placeholder="지도에서 장소 찾기" initialText={(item.placeName || item.title).slice(0, 40)} autoFocus
            onPick={async (p) => { await actions.link(item, p); setLinking(false) }} />
        )}
        {editing ? (
          <>
          <textarea ref={memoRef} className="pl-memo-edit" value={memo} readOnly={saving} maxLength={500} rows={2} placeholder="메모" aria-label={`${item.title} 메모`}
            onChange={(e) => setMemo(e.target.value)} onBlur={saveMemo}
            onKeyDown={(e) => {
              if (isComposingKey(e)) return
              if (e.key === 'Escape') { cancelled.current = true; memoRef.current.blur() }
              if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) memoRef.current.blur()
            }} />
          {saving && <span className="muted small" role="status">저장하는 중…</span>}
          {failed && (
            <span className="bad small" role="alert">저장하지 못했어요. <button type="button" className="link-button" onClick={saveMemo}>다시 저장</button></span>
          )}
          </>
        ) : item.memo ? (
          <button type="button" className="pl-memo" onClick={startMemo} title="메모 고치기">{item.memo}</button>
        ) : null}
      </div>
      {place?.imageUrl && <img className="pl-thumb" src={place.imageUrl} alt="" loading="lazy" referrerPolicy="no-referrer" draggable={false} />}
      <div className="pl-stop-tools">
        <input type="checkbox" checked={item.done} onChange={() => actions.toggleDone(item)} aria-label={`${item.title} 완료`} title="완료" />
        {!item.memo && !editing && <button type="button" className="icon-btn pl-hover" aria-label={`${item.title} 메모 쓰기`} title="메모" onClick={startMemo}><Icon name="note" size={15} /></button>}
        <button type="button" className="icon-btn pl-hover" aria-label={`${item.title} 고치기`} title="고치기" onClick={() => actions.edit(item)}><Icon name="edit" size={15} /></button>
        <button type="button" className="icon-btn pl-hover" aria-label={`${item.title} 지우기`} title="지우기" onClick={() => actions.remove(item)}><Icon name="trash" size={15} /></button>
      </div>
    </li>
  )
}
