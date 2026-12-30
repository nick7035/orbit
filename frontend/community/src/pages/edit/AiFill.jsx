import { useState } from 'react'
import CmIcon from '../../components/CmIcon.jsx'
import { AI_TEMPLATE, AiFillError, fillEmpty, parseAiAnswer, sameValue, shown, toValues } from './aiFill.js'

/**
 * 올리기 화면 맨 위의 "AI에게 정리 맡기기".
 * 1) 양식을 복사해 만든 AI 세션에 붙여 넣고 2) AI 답을 여기에 붙여 넣으면 빈 칸을 채워요.
 * onFill(새 글, 알림 문구): RecipeForm 이 글을 바꾸고 "되돌리기"를 띄워요
 */
export default function AiFill({ form, onFill, disabled }) {
  const [copied, setCopied] = useState('')
  const [answer, setAnswer] = useState('')
  const [result, setResult] = useState(null) // { ok, message }
  const [differs, setDiffers] = useState([]) // 이미 써 있어서 두었는데 AI 답과 다른 칸

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(AI_TEMPLATE)
      setCopied('복사했어요. AI 세션에 붙여 넣어 주세요.')
    } catch {
      setCopied('복사하지 못했어요. 아래 "양식 보기"에서 직접 복사해 주세요.')
    }
  }

  const fill = () => {
    try {
      const { form: next, filled, kept, before, differs: found } = fillEmpty(form, toValues(parseAiAnswer(answer)))
      setDiffers(found)
      if (filled.length === 0) {
        setResult({ ok: false, message: kept > 0 ? '채울 빈 칸이 없어요. 이미 쓴 칸은 그대로 뒀어요.' : 'AI 답에 채울 내용이 없어요.' })
        if (found.length > 0) setAnswer('')
        return
      }
      onFill(next, `AI 답으로 ${filled.length}가지를 채웠어요.`)
      setAnswer('')
      setResult({
        ok: true,
        message: [
          `채운 칸: ${filled.join(', ')}.`,
          kept > 0 && `이미 쓴 ${kept}칸은 그대로 뒀어요.`,
          found.length > 0 && '그중 AI 답과 다른 칸은 아래에서 바꿀 수 있어요.',
          before > 0 && `AI 프롬프트는 이미 있던 프롬프트 ${before}개 뒤에 붙였어요. 필요 없는 건 지워 주세요.`,
          'AI 가 틀릴 수 있으니 올리기 전에 꼭 확인해 주세요.',
        ].filter(Boolean).join(' '),
      })
    } catch (err) {
      if (!(err instanceof AiFillError)) throw err
      setResult({ ok: false, message: err.message })
      setDiffers([])
    }
  }

  // 그 사이에 직접 고쳐서 같아진 칸은 빼요
  const open = differs.filter((d) => !sameValue(form[d.field], d.ai))
  const useAi = (list) => {
    const next = { ...form }
    for (const d of list) next[d.field] = d.ai
    onFill(next, list.length === 1 ? `${list[0].label}을(를) AI 답으로 바꿨어요.` : `${list.length}칸을 AI 답으로 바꿨어요.`)
    setDiffers((all) => all.filter((d) => !list.includes(d)))
  }

  return (
    <details className="cm-ai-fill">
      <summary className="cm-quick-head">
        <span className="cm-quick-icon" aria-hidden="true"><CmIcon name="note" size={20} /></span>
        <span className="cm-quick-text">
          <span className="cm-quick-title">AI에게 정리 맡기기</span>
          <span className="cm-quick-desc">만든 AI 세션에 양식을 주면 칸을 대신 채워요</span>
        </span>
        <span className="cm-quick-go" aria-hidden="true">양식 받기 <CmIcon name="chevronDown" size={14} /></span>
      </summary>
      <ol className="cm-ai-fill-steps">
        <li>
          <p><b>양식을 복사</b>해서 이 프로젝트를 만든 AI 세션(Claude Code, Codex, agy 등)에 붙여 넣어요.</p>
          <div className="cm-ai-fill-row">
            <button type="button" className="btn btn-secondary btn-sm" onClick={copy}>양식 복사</button>
            {copied && <span className="cm-muted" role="status">{copied}</span>}
          </div>
          <details className="cm-ai-fill-template">
            <summary>양식 보기</summary>
            <pre className="cm-code">{AI_TEMPLATE}</pre>
          </details>
        </li>
        <li>
          <p><b>AI 답을 붙여 넣고</b> 칸 채우기를 눌러요. 비어 있는 칸만 채우고, 프롬프트·설정은 뒤에 이어 붙여요.</p>
          <label htmlFor="cm-ai-fill-answer" className="sr-only">AI 답</label>
          <textarea
            id="cm-ai-fill-answer"
            className="mono"
            rows={4}
            value={answer}
            spellCheck={false}
            placeholder={'```json\n{ "title": "…", … }\n```'}
            onChange={(e) => {
              setAnswer(e.target.value)
              setResult(null)
            }}
          />
          <div className="cm-ai-fill-row">
            <button type="button" className="btn btn-primary btn-sm" disabled={disabled || !answer.trim()} onClick={fill}>칸 채우기</button>
          </div>
        </li>
      </ol>
      {result && <p className={result.ok ? 'cm-ai-fill-result' : 'cm-ai-fill-result is-bad'} role="status">{result.message}</p>}
      {open.length > 0 && (
        <div className="cm-ai-fill-diff">
          <p><b>AI 답과 다른 칸</b> 이미 써 있어서 그대로 뒀어요. 맞는 쪽을 골라 주세요.</p>
          <ul>
            {open.map((d) => (
              <li key={d.field}>
                <span className="cm-ai-fill-diff-label">{d.label}</span>
                <span className="cm-ai-fill-diff-values">
                  <span><span className="cm-muted">지금</span> {shown(d.field, form[d.field])}</span>
                  <span><span className="cm-muted">AI 답</span> {shown(d.field, d.ai)}</span>
                </span>
                <button type="button" className="btn btn-secondary btn-sm" disabled={disabled} onClick={() => useAi([d])}>AI 답으로 바꾸기</button>
              </li>
            ))}
          </ul>
          {open.length > 1 && (
            <button type="button" className="btn btn-ghost btn-sm" disabled={disabled} onClick={() => useAi(open)}>모두 AI 답으로 바꾸기</button>
          )}
        </div>
      )}
      <p className="cm-edit-hint">AI 는 지금 세션에 남아 있는 대화만 기억해요. 빠진 프롬프트나 비용·걸린 시간은 직접 채워 주세요.</p>
    </details>
  )
}
