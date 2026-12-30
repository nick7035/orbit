import { useState } from 'react'
import Icon from '../../../components/Icon.jsx'
import { KEY_POINTS, TERMS, TERMS_VERSION } from './marketTerms.js'
import './terms.css'

/** 약관 본문: [제목, 문장들] 목록 */
export function TermsDoc({ doc }) {
  return doc.map(([title, lines]) => (
    <section key={title}>
      <h3>{title}</h3>
      {lines.length === 1 ? <p>{lines[0]}</p> : <ol>{lines.map((l) => <li key={l}>{l}</li>)}</ol>}
    </section>
  ))
}

/**
 * 마켓 약관 동의서. 회원가입의 마지막 단계(SignupPage)와 이미 Orbit 계정이 있는 사람의 첫 입장(MarketTermsGate)이 같이 써요.
 * onSubmit 에 서버가 받는 모양({ version, age, service, trade, privacy, marketing })을 그대로 넘겨요.
 */
export default function MarketTermsForm({ submitLabel, busyLabel, busy, error, onSubmit, children }) {
  const [checked, setChecked] = useState(() => Object.fromEntries(TERMS.map((t) => [t.key, false])))
  const [open, setOpen] = useState(null)
  const all = TERMS.every((t) => checked[t.key])
  const ready = TERMS.every((t) => !t.required || checked[t.key])

  const submit = (e) => {
    e.preventDefault()
    if (ready && !busy) onSubmit({ version: TERMS_VERSION, ...checked })
  }

  return (
    <form className="mterm-form" onSubmit={submit}>
      <div className="mterm-points">
        <b>동의하기 전에 꼭 확인해 주세요</b>
        <ul>{KEY_POINTS.map((p) => <li key={p}>{p}</li>)}</ul>
      </div>

      <label className="mterm-all">
        <input type="checkbox" checked={all}
          onChange={(e) => setChecked(Object.fromEntries(TERMS.map((t) => [t.key, e.target.checked])))} />
        <span>모두 동의합니다<small>선택 항목도 함께 동의해요</small></span>
      </label>

      <ul className="mterm-list">
        {TERMS.map((t) => (
          <li key={t.key}>
            <div className="mterm-row">
              <label>
                <input type="checkbox" checked={checked[t.key]}
                  onChange={(e) => setChecked((c) => ({ ...c, [t.key]: e.target.checked }))} />
                <span><em className={t.required ? 'is-must' : undefined}>{t.required ? '필수' : '선택'}</em> {t.title}</span>
              </label>
              {t.doc && (
                <button type="button" className="mterm-more" aria-expanded={open === t.key} aria-controls={`mterm-doc-${t.key}`}
                  aria-label={`${t.title} ${open === t.key ? '접기' : '보기'}`}
                  onClick={() => setOpen(open === t.key ? null : t.key)}>
                  {open === t.key ? '접기' : '보기'}<Icon name="chevronDown" size={14} />
                </button>
              )}
            </div>
            {t.doc && open === t.key && (
              <div className="mterm-doc" id={`mterm-doc-${t.key}`} role="region" aria-label={t.title} tabIndex={0}>
                <TermsDoc doc={t.doc} />
              </div>
            )}
          </li>
        ))}
      </ul>

      {error && <p className="error-banner" role="alert">{error}</p>}
      <button type="submit" className="btn btn-primary auth-submit" disabled={!ready || busy}>
        {busy ? busyLabel : submitLabel}
      </button>
      {children}
    </form>
  )
}
