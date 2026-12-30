import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from '../../api.js'
import { cutText } from './seoul.js'

const MAX_MESSAGES = 12
const MAX_TOTAL = 6000
export const MAX_INPUT = 1000
const MAX_REPLY = 1500 // 서버 AssistantSanitizer.REPLY_MAX 와 같아요

let nextId = 1
const newId = () => `m${nextId++}`

/** 서버로 보낼 대화: 실패한 턴은 빼고, 최근 12개·합 6000자 안으로 줄여요 (마지막은 항상 user) */
function toRequest(list) {
  // 한 줄 길이도 서버 검사(내 말 1000자 · AI 답 1500자)에 맞춰 잘라요. 하나라도 넘으면 대화 전체가 400 이에요
  let picked = list.filter((m) => !m.failed)
    .map((m) => ({ role: m.role, text: cutText(m.text, m.role === 'assistant' ? MAX_REPLY : MAX_INPUT) }))
  picked = picked.slice(-MAX_MESSAGES)
  let total = picked.reduce((n, m) => n + m.text.length, 0)
  while (picked.length > 1 && (total > MAX_TOTAL || picked[0].role !== 'user')) {
    total -= picked[0].text.length
    picked = picked.slice(1)
  }
  return picked
}

/**
 * AI 비서 대화 상태. 팀이나 사용자가 바뀌면 진행 중 요청을 끊고 대화를 비워요 (다른 팀 맥락이 섞이지 않게).
 * 대화는 이 화면 메모리에만 있어요 (서버에 저장하지 않아요).
 */
export default function useAssistant(teamId, userId) {
  const [messages, setMessages] = useState([])
  const [busy, setBusy] = useState(false)
  const seq = useRef(0)
  const abort = useRef(null)
  const busyRef = useRef(false)
  const messagesRef = useRef([])
  messagesRef.current = messages

  const setBusyBoth = (v) => {
    busyRef.current = v
    setBusy(v)
  }

  const reset = useCallback(() => {
    seq.current += 1
    abort.current?.abort()
    abort.current = null
    busyRef.current = false
    setBusy(false)
    setMessages([])
  }, [])

  useEffect(() => {
    reset()
    return () => {
      seq.current += 1
      abort.current?.abort()
    }
  }, [teamId, userId, reset])

  const ask = useCallback(
    async (history, userMessageId) => {
      const mine = ++seq.current
      const controller = new AbortController()
      abort.current = controller
      setBusyBoth(true)
      try {
        const res = await api(`/api/teams/${teamId}/assistant/chat`, {
          method: 'POST',
          body: JSON.stringify({ messages: toRequest(history) }),
          signal: controller.signal,
        })
        if (mine !== seq.current) return
        setMessages((list) => [
          ...list.map((m) => (m.id === userMessageId ? { ...m, failed: false, error: '' } : m)),
          { id: newId(), role: 'assistant', text: res.reply, actions: res.actions ?? [], needInfo: !!res.needInfo, teamId },
        ])
      } catch (e) {
        if (mine !== seq.current || e.name === 'AbortError') return
        setMessages((list) => list.map((m) => (m.id === userMessageId ? { ...m, failed: true, error: e.message || '답을 받지 못했어요' } : m)))
      } finally {
        if (mine === seq.current) {
          abort.current = null
          setBusyBoth(false)
        }
      }
    },
    [teamId],
  )

  const send = useCallback(
    (text) => {
      const t = text.trim()
      if (!t || busyRef.current) return false
      const message = { id: newId(), role: 'user', text: cutText(t, MAX_INPUT) }
      const history = [...messagesRef.current, message]
      setMessages(history)
      ask(history, message.id)
      return true
    },
    [ask],
  )

  /** 실패한 말풍선의 [다시 보내기]: 그 말을 맨 끝으로 옮겨 다시 보내요 (마지막이 늘 user 가 되게) */
  const retry = useCallback(
    (id) => {
      if (busyRef.current) return
      const failed = messagesRef.current.find((m) => m.id === id)
      if (!failed) return
      const again = { ...failed, failed: false, error: '' }
      const history = [...messagesRef.current.filter((m) => m.id !== id), again]
      setMessages(history)
      ask(history, id)
    },
    [ask],
  )

  /** 확인 카드의 결과(만들었음·취소·막힘·만드는 중)를 대화에 저장해요. 창을 닫았다 열어도 그대로 보여요 */
  const settleAction = useCallback((messageId, actionId, result) => {
    setMessages((list) => list.map((m) => (m.id !== messageId ? m : {
      ...m,
      actions: m.actions.map((a) => (a.id === actionId ? { ...a, result } : a)),
    })))
  }, [])

  return { messages, busy, send, retry, reset, settleAction }
}
