import { useEffect, useState } from 'react'
import { api } from '../../api.js'
import { notifyTeamsChanged, useWorkspace } from '../../components/AppShell.jsx'
import Icon from '../../components/Icon.jsx'
import { IN_PLAN_KEYS, isFixedMenu, teamMenus, usesTripPlan } from '../../teamMenus.js'
import { roleLabel } from './roles.js'
import './team-pages.css'

/**
 * 팀 사이드바 메뉴 설정.
 * - 순서·팀에서 켜기: 팀장만 바꿔요 (팀 전체에 적용)
 * - 나에게 보이기: 팀원 각자 정해요 (내 사이드바에만 적용)
 * 개인 공간(personal)은 나 혼자라 "켜기" 한 칸만 보여요. 메뉴 이름도 개인 공간 이름(팀 클라우드 → 클라우드)으로 나와요
 */
export default function MenusTab({ teamId, travel = false, personal = false }) {
  const [data, setData] = useState(null)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  // 사이드바에서 숨기거나 다시 보이게 하면 팀 목록이 다시 불려요: 그때 이 탭도 새로 읽어 스위치를 맞춰요
  const { teams } = useWorkspace()
  useEffect(() => {
    api(`/api/teams/${teamId}/menus`).then(setData).catch((e) => setError(e.message))
  }, [teamId, teams])

  const save = async (path, body) => {
    setSaving(true)
    setError('')
    try {
      setData(await api(`/api/teams/${teamId}/${path}`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }))
      notifyTeamsChanged()
    } catch (e) {
      setError(e.message)
    } finally {
      setSaving(false)
    }
  }

  const move = (index, delta) => {
    const next = [...data.menus]
    ;[next[index], next[index + delta]] = [next[index + delta], next[index]]
    saveTeam(next)
  }

  const saveTeam = (menus) => save('menus', { menus })

  const toggle = (key) => saveTeam(data.menus.map((m) => (m.key === key ? { ...m, on: !m.on } : m)))

  const toggleVisible = (key) => {
    const hidden = data.hiddenMenus.includes(key)
      ? data.hiddenMenus.filter((k) => k !== key)
      : [...data.hiddenMenus, key]
    save('menus/hidden', { hidden })
  }

  const rows = data ? teamMenus({ ...data, personal }) : []
  const locked = !data?.canEdit || saving
  // 여행 팀: 여행 계획 안에 있는 메뉴는 사이드바에 따로 안 보여요. 끄면 여행 계획에서 빠져요
  const inPlan = usesTripPlan(teams?.find((t) => String(t.id) === String(teamId)))

  return (
    <section className="card">
      <h2>메뉴</h2>
      <p className="muted small">메뉴를 꺼도 데이터는 그대로 남아요.</p>
      {error && <p className="bad small" role="alert">{error}</p>}
      {!data && !error && <p className="muted">불러오는 중…</p>}
      {data && (
        <>
          <div className="tp-menu-head" aria-hidden="true">
            {personal ? (
              <span className="tp-menu-col">켜기</span>
            ) : (
              <>
                <span className="tp-menu-col">팀에서 켜기<br />({roleLabel('LEADER', travel)})</span>
                <span className="tp-menu-col">나에게<br />보이기</span>
              </>
            )}
          </div>
          <ul className="tp-menu-list">
            {!inPlan && <FixedRow icon="home" label="대시보드" />}
            {rows.map((m, i) => {
              const fixed = isFixedMenu(m.key)
              const visible = fixed || !data.hiddenMenus.includes(m.key)
              return (
                <li key={m.key} className="setting-row tp-menu-row">
                  <Icon name={m.icon} size={16} />
                  <span className="grow setting-title">
                    {m.label}
                    {fixed && <small className="muted"> · 고정</small>}
                    {inPlan && IN_PLAN_KEYS.includes(m.key) && <small className="muted"> · 여행 계획 안</small>}
                  </span>
                  <div className="tp-menu-controls">
                    <button type="button" className="icon-btn" aria-label="위로" title={`${m.label} 위로`}
                      onClick={() => move(i, -1)} disabled={locked || i === 0}>
                      <Icon name="arrowUp" size={14} />
                    </button>
                    <button type="button" className="icon-btn" aria-label="아래로" title={`${m.label} 아래로`}
                      onClick={() => move(i, 1)} disabled={locked || i === rows.length - 1}>
                      <Icon name="arrowDown" size={14} />
                    </button>
                    <span className="tp-menu-col">
                      <Switch label={`${m.label} ${personal ? '켜기' : '팀에서 켜기'}`} on={m.on} onClick={() => toggle(m.key)} disabled={locked || fixed} />
                    </span>
                    {!personal && (
                      <span className="tp-menu-col">
                        <Switch label={`${m.label} 나에게 보이기`} on={visible} onClick={() => toggleVisible(m.key)}
                          disabled={saving || !m.on || fixed} />
                        {!m.on && <small className="muted">팀에서 꺼짐</small>}
                      </span>
                    )}
                  </div>
                </li>
              )
            })}
            <FixedRow icon="settings" label={personal ? '개인 공간 설정' : '팀 설정'} />
          </ul>
        </>
      )}
    </section>
  )
}

function Switch({ label, on, onClick, disabled }) {
  return (
    <button type="button" role="switch" aria-checked={on} aria-label={label}
      className={`switch ${on ? 'on' : ''}`} onClick={onClick} disabled={disabled}>
      <span className="switch-knob" />
    </button>
  )
}

function FixedRow({ icon, label }) {
  return (
    <li className="setting-row tp-menu-row is-fixed" aria-disabled="true">
      <Icon name={icon} size={16} />
      <span className="grow">{label} · 항상 보여요</span>
    </li>
  )
}
