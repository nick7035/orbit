import { createContext, useContext, useState } from 'react'
import { createPortal } from 'react-dom'
import { Link, useNavigate } from 'react-router-dom'
import Icon from '../../components/Icon.jsx'
import Modal from '../../components/Modal.jsx'
import { menuScope } from '../../components/AppContextMenu.jsx'
import ShortcutDialog from './ShortcutDialog.jsx'
import { CountUp, fillClass } from './gaugeFill.jsx'
import { chosenShortcuts, shortcutCatalog } from './shortcuts.js'
import { isMarketPath, openMarket } from '../../paths.js'

/** 바로가기를 누를 때: 마켓은 따로 떨어진 웹 페이지라 Orbit 화면을 두고 새 창으로 열어요 */
const openShortcut = (to) => (e) => {
  if (!isMarketPath(to)) return
  e.preventDefault()
  openMarket(to)
}
import { MAX_LINKS, MAX_STICKY, STICKY_COLORS, cleanText, daysBetweenDates, isValidDate, safeUrl, storableUrl } from './dashboardLayout.js'
import DeadlineLink from './DeadlineLink.jsx'
import { todayKst, useNow } from './useNow.js'
import { ROW_PX, atLeast, useLimit, useWidgetSize } from './widgetSize.js'
import { tidyUrl, withHttps } from '../../lib/webUrl.js'

/** 대시보드의 "내 도구" 위젯과, 여러 위젯이 같이 쓰는 조각 */

/** 위젯 아이콘은 WidgetContent 가 넣어 줘요 (위젯마다 일일이 넘기지 않게) */
export const SectionIconContext = createContext(null)

/**
 * 노션 같은 작은 제목줄. meta 는 항상 보이는 글(지역·기간), tools 는 마우스를 올리거나 포커스가 있을 때만 보이는 도구.
 */
export function SectionHead({ icon, title, count, badge, meta, tools }) {
  const fromContext = useContext(SectionIconContext)
  const name = icon ?? fromContext
  return (
    <div className="hd-sec-head">
      {name && <Icon name={name} size={14} className="hd-sec-icon" />}
      <h2>
        <span className="hd-sec-title">{title}</span>
        {count != null && <span className="muted num hd-count-inline">{count}</span>}
        {badge}
      </h2>
      {meta && <span className="hd-sec-meta">{meta}</span>}
      {tools && <span className="hd-sec-tools">{tools}</span>}
    </div>
  )
}

/** 숫자 카드 (아주 좁은 위젯): 카드 전체가 원래 화면으로 가는 링크 */
export function NumberCard({ to, num, label, badge, hint }) {
  return (
    <Link className="hd-numcard" to={to}>
      <span className="hd-numcard-top">
        <span className="hd-numcard-label muted">{label}</span>
        {badge}
      </span>
      <strong className="hd-numcard-num num">{num}</strong>
      {hint && <small className="hd-numcard-hint muted">{hint}</small>}
    </Link>
  )
}

// ---------------------------------------------------------------- 날짜

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

export function formatDate(date, withWeekday = false) {
  const [y, m, d] = date.split('-').map(Number)
  const base = y === Number(todayKst().slice(0, 4)) ? `${m}월 ${d}일` : `${y}년 ${m}월 ${d}일`
  if (!withWeekday) return base
  const wd = WEEKDAYS[new Date(y, m - 1, d).getDay()]
  return `${base} (${wd})`
}

const ddayText = (left) => (left < 0 ? `D+${-left}` : left === 0 ? 'D-DAY' : `D-${left}`)
const ddayTone = (left) => (left <= 3 ? 'bad' : left <= 7 ? 'warn' : '')
const ddayStatus = (left) => {
  if (left < 0) return { label: `${-left}일 지남`, tone: 'bad' }
  if (left === 0) return { label: '오늘 마감', tone: 'bad' }
  if (left === 1) return { label: '내일 마감', tone: 'bad' }
  if (left <= 7) return { label: '임박', tone: 'warn' }
  return { label: left >= 14 ? `약 ${Math.floor(left / 7)}주 남음` : `${left}일 남음`, tone: '' }
}

/** 팀의 최종 마감 (한국 날짜 기준, 자정이 지나면 바뀌어요) */
export function DeadlineMetric({ team }) {
  const today = todayKst(useNow())
  const left = daysBetweenDates(today, team.finalDeadline)
  if (left === null) {
    return (
      <div className="hd-metric hd-deadline-metric">
        <div className="hd-metric-top">
          <span>최종 마감</span>
          <span className="muted small">미설정</span>
        </div>
        <p className="muted small" style={{ margin: '4px 0 0' }}>
          <DeadlineLink team={team} />
        </p>
      </div>
    )
  }
  const span = daysBetweenDates(team.startDate, team.finalDeadline)
  const total = span === null ? null : Math.max(1, span)
  const passed = total === null ? 0 : Math.min(100, Math.max(0, Math.round(((total - left) / total) * 100)))
  const tone = ddayTone(left)
  return (
    <div className="hd-metric hd-deadline-metric">
      <div className="hd-metric-top">
        <span>최종 마감 · {formatDate(team.finalDeadline)}</span>
        <strong className={`hd-deadline-big num${tone ? ` is-${tone}` : ''}`}>{ddayText(left)}</strong>
      </div>
      {total !== null && (
        <div className={`hd-bar is-time${fillClass}`} aria-hidden="true">
          <span className={tone ? `is-${tone}` : ''} style={{ width: `${passed}%` }} />
        </div>
      )}
      <small className="muted num">{left < 0 ? `${-left}일 지났어요` : total === null ? `${left}일 남았어요` : <>전체 {total}일 중 <CountUp value={passed} />% 경과</>}</small>
    </div>
  )
}

export function DdayWidget({ cfg, team, personal = false }) {
  const { tier } = useWidgetSize()
  const custom = cfg.source !== 'final'
  const today = todayKst(useNow())
  const target = custom ? (isValidDate(cfg.date) ? cfg.date : null) : team.finalDeadline
  const left = target ? daysBetweenDates(today, target) : null
  const tone = left === null ? '' : ddayTone(left)
  const status = left === null ? null : ddayStatus(left)
  const span = !custom && target ? daysBetweenDates(team.startDate, target) : null
  const total = span === null ? null : Math.max(1, span)
  const passed = total === null || left === null ? null : Math.min(100, Math.max(0, Math.round(((total - left) / total) * 100)))
  const xs = tier === 'xs'

  return (
    <section className={`sheet hd-dday-sheet${tone ? ` is-${tone}` : ''}`}>
      <SectionHead
        title={custom ? cfg.label || 'D-day' : '최종 마감'}
        badge={!xs && status && status.tone ? <span className={`pill ${status.tone}`}>{status.label}</span> : null}
        meta={!xs && target ? <span className="num">{formatDate(target, atLeast(tier, 'm'))}</span> : null}
      />
      {left === null ? (
        <p className="muted small" style={{ margin: 0 }}>
          {custom ? '위젯 설정에서 목표 날짜를 정해 보세요.' : personal ? "위젯 설정에서 '직접 정하기'를 골라 목표 날짜를 정해 보세요." : <>최종 마감일이 없어요. <DeadlineLink team={team} /></>}
        </p>
      ) : (
        <div className={`hd-dday-body${atLeast(tier, 'm') ? ' is-wide' : ''}`}>
          <div className="hd-dday-hero">
            <strong className={`hd-dday-num num${tone ? ` is-${tone}` : ''}`}>{ddayText(left)}</strong>
            <small className="muted num">
              {xs ? formatDate(target) : (passed !== null ? `전체 ${total}일 중 ${passed}% 경과` : status.label)}
            </small>
          </div>
          {passed !== null && !xs && (
            <div className="hd-dday-progress">
              <div className="hd-bar is-time" aria-hidden="true">
                <span className={tone ? `is-${tone}` : ''} style={{ width: `${passed}%` }} />
              </div>
              {atLeast(tier, 'm') && team.startDate && (
                <div className="hd-dday-ends num">
                  <span>{formatDate(team.startDate)}</span>
                  <span>{formatDate(target)}</span>
                </div>
              )}
            </div>
          )}
        </div>
      )}
    </section>
  )
}

// ---------------------------------------------------------------- 바로가기

const BAD_URL = 'http:// 나 https:// 로 시작하는 주소만 넣을 수 있어요'
const LONG_URL = '주소가 너무 길어요 (500자 이하)'

export function LinksWidget({ cfg, teamId, team, onCfg }) {
  const { tier } = useWidgetSize()
  const xs = tier === 'xs'
  const [form, setForm] = useState(null) // { index (null 이면 새로), label, url, error }
  const navigate = useNavigate()
  const [picking, setPicking] = useState(false) // 버튼으로 넣을 화면을 고르는 창
  const catalog = shortcutCatalog(team, teamId)
  // 팀 메뉴 줄을 꺼 둔 때(cfg.team=false)도 저장해 둔 고른 메뉴는 그대로예요. 편집 창에는 그걸 보여 줘요
  const chosen = chosenShortcuts(catalog, cfg.menus)
  const menus = cfg.team ? chosen : []
  const keys = () => cfg.menus ?? menus.map((m) => m.key)
  const shift = (key, delta) => {
    const shown = menus.map((m) => m.key)
    const other = shown[shown.indexOf(key) + delta]
    const next = [...keys()]
    const a = next.indexOf(key)
    const b = next.indexOf(other)
    if (a < 0 || b < 0) return
    ;[next[a], next[b]] = [next[b], next[a]]
    onCfg({ menus: next })
  }
  const shortcutMenu = (m, i) => menuScope(() => ({
    title: m.label,
    items: [
      { key: 'sc-open', label: '열기', icon: 'eye', onSelect: () => (isMarketPath(m.to) ? openMarket(m.to) : navigate(m.to)) },
      { key: 'sc-prev', label: '앞으로 옮기기', icon: 'arrowLeft', disabled: i === 0, onSelect: () => shift(m.key, -1) },
      { key: 'sc-next', label: '뒤로 옮기기', icon: 'arrowRight', disabled: i === menus.length - 1, onSelect: () => shift(m.key, 1) },
      { key: 'sc-edit', label: '바로가기 항목 편집', icon: 'sliders', onSelect: () => setPicking(true) },
      { divider: true },
      { key: 'sc-remove', label: '바로가기에서 빼기', icon: 'close', danger: true, onSelect: () => onCfg({ menus: keys().filter((k) => k !== m.key) }) },
    ],
  }))

  const save = (e) => {
    e.preventDefault()
    const typed = withHttps(form.url)
    const url = storableUrl(typed)
    if (!url) {
      setForm({ ...form, error: safeUrl(typed) ? LONG_URL : BAD_URL })
      return
    }
    const item = { label: cleanText(form.label.trim(), 40), url }
    onCfg({ items: form.index === null ? [...cfg.items, item] : cfg.items.map((x, i) => (i === form.index ? item : x)) })
    setForm(null)
  }
  const swap = (i, to) => {
    const items = [...cfg.items]
    ;[items[i], items[to]] = [items[to], items[i]]
    onCfg({ items })
    setForm(null)
  }

  return (
    <section className="sheet">
      <SectionHead
        title="바로가기"
        tools={<>
          <button type="button" className="icon-btn" aria-label="바로가기 항목 편집" title="항목 편집" onClick={() => setPicking(true)}>
            <Icon name="sliders" size={14} />
          </button>
          {cfg.items.length < MAX_LINKS && (
            <button type="button" className="icon-btn" aria-label="바로가기 주소 추가" title="주소 추가"
              onClick={() => setForm({ index: null, label: '', url: '', error: '' })}>
              <Icon name="plus" size={14} />
            </button>
          )}
        </>}
      />
      {cfg.team && (
        <div className="hd-link-menus">
          {menus.map((m, i) => (xs ? (
            <Link key={m.key} className="hd-link-chip" to={m.to} aria-label={m.label} title={m.label} ref={shortcutMenu(m, i)} onClick={openShortcut(m.to)}>
              <Icon name={m.icon} size={16} />
            </Link>
          ) : (
            <Link key={m.key} className="btn btn-secondary btn-sm" to={m.to} ref={shortcutMenu(m, i)} onClick={openShortcut(m.to)}>
              <Icon name={m.icon} size={14} /> {m.label}
            </Link>
          )))}
          <button type="button" className={xs ? 'hd-link-chip hd-link-edit' : 'btn btn-ghost btn-sm hd-link-edit'}
            aria-label="바로가기 항목 편집" title="항목 편집" onClick={() => setPicking(true)}>
            <Icon name="sliders" size={xs ? 16 : 14} />{!xs && ' 항목 편집'}
          </button>
        </div>
      )}
      {picking && createPortal(
        <ShortcutDialog catalog={catalog} selected={chosen.map((m) => m.key)} saved={cfg.menus}
          onClose={() => setPicking(false)}
          onSave={(next) => { onCfg({ menus: next, team: true }); setPicking(false) }} />,
        document.body,
      )}
      {cfg.items.length > 0 && (
        <ul className="hd-link-list">
          {cfg.items.map((item, i) => {
            const href = safeUrl(item.url)
            if (!href) return null
            const name = item.label || new URL(href).hostname
            return (
              <li key={`${i}-${item.url}`}>
                <a href={href} target="_blank" rel="noopener noreferrer" title={item.url}>
                  <Icon name="link" size={14} /> <span>{name}</span>
                </a>
                {!xs && <span className="hd-link-actions">
                  <button type="button" className="icon-btn" aria-label={`${name} 위로`} disabled={i === 0} onClick={() => swap(i, i - 1)}><Icon name="arrowUp" size={13} /></button>
                  <button type="button" className="icon-btn" aria-label={`${name} 아래로`} disabled={i === cfg.items.length - 1} onClick={() => swap(i, i + 1)}><Icon name="arrowDown" size={13} /></button>
                  <button type="button" className="icon-btn" aria-label={`${name} 고치기`} onClick={() => setForm({ index: i, label: item.label, url: item.url, error: '' })}><Icon name="edit" size={13} /></button>
                  <button type="button" className="icon-btn" aria-label={`${name} 지우기`} onClick={() => { onCfg({ items: cfg.items.filter((_, j) => j !== i) }); setForm(null) }}><Icon name="trash" size={13} /></button>
                </span>}
              </li>
            )
          })}
        </ul>
      )}
      {!cfg.items.length && !cfg.team && !form && (
        <div className="hd-link-empty">
          <p className="muted small" style={{ margin: 0 }}>자주 가는 주소를 넣어 보세요.</p>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => setForm({ index: null, label: '', url: '', error: '' })}>
            <Icon name="plus" size={14} /> 주소 추가
          </button>
        </div>
      )}
      {form && (
        <form className="hd-link-form" onSubmit={save} noValidate>
          <input value={form.label} maxLength={40} placeholder="이름 (선택)" aria-label="바로가기 이름"
            onChange={(e) => setForm({ ...form, label: e.target.value })} />
          <input value={form.url} maxLength={500} placeholder="https://..." aria-label="바로가기 주소" autoFocus
            onChange={(e) => setForm({ ...form, url: e.target.value, error: '' })} {...tidyUrl(form.url, (url) => setForm({ ...form, url }))} />
          {form.error && <p className="hint bad">{form.error}</p>}
          <span className="hd-link-form-actions">
            <button type="submit" className="btn btn-primary btn-sm">저장</button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => setForm(null)}>취소</button>
          </span>
        </form>
      )}
    </section>
  )
}

// ---------------------------------------------------------------- 공지

export function NoticeWidget({ cfg, notice, onOpen, onCompose }) {
  const size = useWidgetSize()
  const { tier } = size
  const { data, error, markRead, reload } = notice
  const [busy, setBusy] = useState(null)
  const [failed, setFailed] = useState('')
  const all = [...(data?.notices ?? [])]
    .filter((n) => !cfg.mustOnly || n.mustRead)
    .sort((a, b) => Number(b.pinned) - Number(a.pinned) || new Date(b.createdAt) - new Date(a.createdAt))
  // 개수를 정했으면 그 값, 아니면(null) 크기대로
  const limit = useLimit(size, cfg.limit, all, () => (tier === 'l' ? ROW_PX.noticeL : ROW_PX.notice))
  const list = all.slice(0, limit)
  const unreadMust = all.filter((n) => n.mustRead && !n.readByMe).length

  const read = async (id) => {
    setBusy(id)
    setFailed('')
    try {
      await markRead(id)
    } catch (e) {
      setFailed(e.message)
    } finally {
      setBusy(null)
    }
  }

  let message = ''
  if (error && !data) message = '공지를 불러오지 못했어요.'
  else if (!data) message = '불러오는 중…'
  else if (!data.available) message = '서버 DB 에 공지 표가 아직 없어요.'
  else if (!list.length) message = cfg.mustOnly ? '필독 공지가 없어요.' : '아직 공지가 없어요.'

  // 아주 좁으면 도구는 빼지만, 공지가 하나도 없을 때의 "새 공지"는 남겨요
  const tools = data?.canWrite && data.available && (tier !== 'xs' || all.length === 0) && (
    <button type="button" className="link-button small" onClick={onCompose}>새 공지</button>
  )

  return (
    <section className="sheet">
      <SectionHead title="공지" badge={unreadMust > 0 ? <span className="pill bad num">안 읽음 {unreadMust}</span> : null} tools={tools} />
      {message ? (
        <p className="muted small" style={{ margin: 0 }}>
          {message}
          {error && !data && <> <button type="button" className="link-button small" onClick={reload}>다시 시도</button></>}
        </p>
      ) : tier === 'xs' ? (
        <div className="hd-notice-xs">
          <button type="button" className="hd-notice-main" onClick={() => onOpen(list[0].id)}>
            {list[0].mustRead && !list[0].readByMe && <span className="notice-tag is-must">필독</span>}
            <span>{list[0].title}</span>
          </button>
          <button type="button" className="link-button small" onClick={() => onOpen(list[0].id)}>전체 보기</button>
        </div>
      ) : (
        <ul className="hd-notice-list">
          {list.map((n) => {
            const unread = n.mustRead && !n.readByMe
            const date = n.createdAt ? new Date(n.createdAt).toLocaleDateString('ko-KR', { month: 'long', day: 'numeric' }) : null
            const meta = atLeast(tier, 'm') ? [n.author?.name, date].filter(Boolean).join(' · ') : ''
            const first = tier === 'l' ? String(n.body ?? '').split('\n').find((x) => x.trim()) : ''
            return (
              <li key={n.id} className={unread ? 'is-unread' : ''}>
                <button type="button" className="hd-notice-main" onClick={() => onOpen(n.id)}>
                  {n.pinned && <Icon name="pin" size={13} />}
                  {(tier === 's' ? unread : n.mustRead) && <span className="notice-tag is-must">필독</span>}
                  <span className="hd-notice-text">
                    <b>{n.title}</b>
                    {first && <small className="muted">{first}</small>}
                  </span>
                  {meta && <small className="muted hd-notice-meta">{meta}</small>}
                </button>
                {unread && atLeast(tier, 'm') && (
                  <button type="button" className="btn btn-primary btn-sm" disabled={busy === n.id} onClick={() => read(n.id)}>확인했어요</button>
                )}
              </li>
            )
          })}
        </ul>
      )}
      {all.length > list.length && tier !== 'xs' && (
        <button type="button" className="link-button small hd-list-more" onClick={() => onOpen(all[0].id)}>공지 창에서 모두 보기</button>
      )}
      {failed && <p className="hint bad">{failed}</p>}
    </section>
  )
}

// ---------------------------------------------------------------- 포스트잇

export function StickyWidget({ widget, onCfg }) {
  const { text, color } = widget.cfg
  const length = Array.from(text).length
  const name = STICKY_COLORS.find((c) => c.key === color)?.label
  return (
    <section className={`sheet hd-sticky is-${color}${length >= 1800 ? ' is-long' : ''}`}>
      <div className="hd-sticky-head">
        <span className="hd-sticky-label"><Icon name="note" size={13} /> 메모</span>
        <span className="hd-sticky-dots" role="radiogroup" aria-label="포스트잇 색">
          {STICKY_COLORS.map((c) => (
            <button
              key={c.key}
              type="button"
              role="radio"
              aria-checked={color === c.key}
              aria-label={c.label}
              title={c.label}
              className={`hd-sticky-dot is-${c.key}${color === c.key ? ' is-on' : ''}`}
              onClick={() => onCfg({ color: c.key })}
            />
          ))}
        </span>
      </div>
      <textarea
        className="hd-sticky-text"
        aria-label={`${name} 포스트잇`}
        value={text}
        rows={widget.h ? undefined : Math.max(4, text.split('\n').length)}
        placeholder="여기에 적으면 바로 저장돼요"
        onChange={(e) => onCfg({ text: cleanText(e.target.value, MAX_STICKY) })}
      />
      <small className="hd-sticky-count num">{length} / {MAX_STICKY}</small>
    </section>
  )
}

// ---------------------------------------------------------------- 모르는 위젯

export function UnknownWidget() {
  return (
    <section className="sheet">
      <SectionHead title="알 수 없는 위젯" />
      <p className="muted small" style={{ margin: 0 }}>이 위젯은 아직 이 버전에서 볼 수 없어요.</p>
    </section>
  )
}
