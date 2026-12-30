import { useContext, useRef, useState } from 'react'
import { FormContext } from './Field.jsx'
import { valueAt } from './form.js'

// 파일 크기는 글자 수 한도의 몇 배쯤에서 미리 막아요 (한글은 한 글자가 3바이트)
const MAX_BYTES = 200_000

/**
 * md · txt 파일의 내용을 칸에 채워요. 파일은 서버에 올리지 않고, 이 브라우저에서 읽기만 해요.
 * onLoaded(파일 이름): 채운 뒤 할 일 (설정 이름이 비어 있으면 파일 이름으로 채우기 등)
 */
export default function MdFileButton({ field, max, label, onLoaded }) {
  const { form, change } = useContext(FormContext)
  const input = useRef(null)
  const [message, setMessage] = useState('')

  const load = async (file) => {
    setMessage('')
    if (!/\.(md|markdown|txt)$/i.test(file.name)) return setMessage('.md 나 .txt 파일만 불러올 수 있어요.')
    if (file.size > MAX_BYTES) return setMessage(`파일이 너무 커요. ${max.toLocaleString()}자까지 넣을 수 있어요.`)
    let text
    try {
      text = (await file.text()).replace(/^﻿/, '').replace(/\r\n?/g, '\n')
    } catch {
      return setMessage('파일을 읽지 못했어요.')
    }
    if (!text.trim()) return setMessage('빈 파일이에요.')
    if (text.length > max) {
      return setMessage(`${max.toLocaleString()}자까지 넣을 수 있어요. 이 파일은 ${text.length.toLocaleString()}자예요. 나눠서 넣어 주세요.`)
    }
    if (valueAt(form, field).trim() && !window.confirm('지금 쓴 내용을 파일 내용으로 바꿀까요?')) return
    change(field, text)
    onLoaded?.(file.name)
  }

  return (
    <span className="cm-edit-file">
      <button type="button" className="cm-link-button" onClick={() => input.current.click()} aria-label={`${label}에 md 파일 불러오기`}>
        md 파일 불러오기
      </button>
      <input
        ref={input}
        type="file"
        accept=".md,.markdown,.txt,text/markdown,text/plain"
        hidden
        onChange={(e) => {
          const file = e.target.files[0]
          e.target.value = '' // 같은 파일을 다시 골라도 불러오게
          if (file) load(file)
        }}
      />
      {message && <span className="cm-edit-file-error" role="alert">{message}</span>}
    </span>
  )
}
