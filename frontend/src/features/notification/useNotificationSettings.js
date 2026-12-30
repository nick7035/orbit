import { useCallback, useEffect, useState } from 'react'
import { api } from '../../api.js'

/** "23:00:00" → "23:00" */
const hhmm = (time) => (time ? time.slice(0, 5) : '')

/** 알림 설정 불러오기·고치기·저장. PC(Orbit · 마켓)와 휴대폰 화면이 같이 써요. url 은 불러오고 저장하는 주소. 저장을 누르기 전에는 화면에만 바뀌어요 */
export default function useNotificationSettings(url) {
  const [form, setForm] = useState(null)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  const apply = (s) => setForm({ ...s, quietHours: { ...s.quietHours, start: hhmm(s.quietHours.start), end: hhmm(s.quietHours.end) } })

  const load = useCallback(() => {
    setError('')
    api(url).then(apply).catch((e) => setError(e.message))
  }, [url])
  useEffect(() => { load() }, [load])

  const edit = (next) => {
    if (saving) return // 저장 중에 바꾼 값은 늦게 온 답에 덮여요
    setMessage('')
    setForm(next)
  }
  const setQuiet = (patch) => edit({ ...form, quietHours: { ...form.quietHours, ...patch } })
  const toggleType = (type) => edit({
    ...form,
    types: form.types.map((t) => (t.type === type ? { ...t, site: !t.site } : t)),
  })
  const toggleDay = (day) => {
    const { days } = form.quietHours
    setQuiet({ days: days.includes(day) ? days.filter((d) => d !== day) : [...days, day] })
  }

  const save = async (e) => {
    e.preventDefault()
    setSaving(true)
    try {
      apply(await api(url, { method: 'PUT', body: JSON.stringify(form) }))
      setMessage('저장했어요.')
      setError('')
    } catch (err) {
      setError(err.message)
      setMessage('')
    } finally {
      setSaving(false)
    }
  }

  return { form, message, error, saving, load, setQuiet, toggleType, toggleDay, save }
}
