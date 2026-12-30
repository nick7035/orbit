import { useCallback, useEffect, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { get, post } from '../../../api.js'
import { useLoginUser } from '../../../auth.js'
import Modal from '../../../components/Modal.jsx'
import { formatFull } from '../../../format.js'
import { subscribe } from '../../../realtime.js'
import { CATEGORIES, labelOf } from '../common/codes.js'
import { useSafeSrc } from '../common/SafeImg.jsx'
import CatArt from '../shop/CatArt.jsx'
import './notice.css'

/**
 * 관리자가 내 서비스·의뢰·리뷰를 멈추거나 숨기거나 지웠을 때 뜨는 창: 어떤 게시물인지(사진) → 왜 → 이제 어떻게 되는지.
 *   마켓에 들어와 있으면 바로, 아니면 다음에 들어올 때 떠요. 닫으면 다시 안 떠요.
 *   종 알림(주소의 ?notice=번호)을 누르면 이미 본 것도 다시 열려요. MarketApp 이 한 번만 그려요.
 */
const WHAT = { SERVICE: '서비스', REQUEST: '의뢰', REVIEW: '리뷰' }
const TEXT = {
  'SERVICE-STOP': ['서비스 판매가 멈췄어요', '마켓에서 내려가서 새로 주문을 받을 수 없어요. 이미 시작한 외주는 그대로 이어져요. 이유에 맞게 고친 뒤 문의 사항으로 알려 주시면 관리자가 확인해요.'],
  'SERVICE-DELETE': ['서비스가 삭제됐어요', '내 서비스와 마켓에서 사라졌고 되돌릴 수 없어요. 이미 시작한 외주는 그대로 이어져요.'],
  'REQUEST-STOP': ['의뢰가 멈췄어요', '일거리 찾기에서 내려가서 견적을 받거나 전문가를 고를 수 없어요. 이유에 맞게 고친 뒤 문의 사항으로 알려 주시면 관리자가 확인해요.'],
  'REQUEST-DELETE': ['의뢰가 삭제됐어요', '받은 견적과 함께 사라졌고 되돌릴 수 없어요. 필요하면 의뢰를 새로 올려 주세요.'],
  'REVIEW-HIDE': ['리뷰가 숨겨졌어요', '전문가 프로필과 별점 평균에서 빠졌어요.'],
  'REVIEW-DELETE': ['리뷰가 삭제됐어요', '되돌릴 수 없고, 같은 외주에 리뷰를 다시 쓸 수 없어요.'],
}

export default function AdminNoticeDialog() {
  const userId = useLoginUser()?.id ?? null
  const [params, setParams] = useSearchParams()
  const [unseen, setUnseen] = useState([])
  const [again, setAgain] = useState(null) // 알림을 눌러 다시 연 것
  const asked = Number(params.get('notice')) || null

  const load = useCallback(() => {
    get('/api/market/notices').then(setUnseen).catch(() => {}) // 못 받으면 다음에 들어올 때 다시 떠요
  }, [])
  useEffect(() => {
    setUnseen([])
    if (userId == null) return undefined
    load()
    return subscribe('/user/queue/market', (ev) => {
      if (ev.type !== 'NOTICE') return
      load()
      window.dispatchEvent(new Event('market:notice')) // 보고 있던 내 서비스 목록도 새로 받게
    })
  }, [userId, load])

  useEffect(() => {
    setAgain(null)
    if (userId == null || !asked) return undefined
    let alive = true
    get(`/api/market/notices/${asked}`).then((n) => alive && setAgain(n)).catch(() => {})
    return () => { alive = false }
  }, [userId, asked])

  const rest = unseen.filter((n) => n.id !== again?.id)
  const now = again ?? rest[0]
  if (!now) return null
  const left = again ? rest.length : rest.length - 1

  const close = () => {
    post(`/api/market/notices/${now.id}/seen`).catch(() => {})
    setUnseen((list) => list.filter((n) => n.id !== now.id))
    if (again) {
      setAgain(null)
      setParams((p) => { p.delete('notice'); return p }, { replace: true })
    }
  }
  return <Notice key={now.id} n={now} left={left} onClose={close} />
}

function Notice({ n, left, onClose }) {
  const navigate = useNavigate()
  const [photo, photoFailed] = useSafeSrc(n.imageUrl)
  const [title, next] = TEXT[`${n.targetType}-${n.action}`]
  const ask = () => {
    onClose()
    navigate(n.targetType === 'SERVICE' ? '/studio/inquiries' : '/market/inquiries')
  }
  return (
    <Modal title={title} width={480} onClose={onClose}
      footer={(
        <>
          <button type="button" className="btn btn-secondary" onClick={ask}>문의하기</button>
          <button type="button" className="btn btn-primary" onClick={onClose}>{left > 0 ? `다음 안내 보기 (${left}개 남음)` : '확인'}</button>
        </>
      )}>
      <div className="an-post">
        <div className="an-photo">
          {photo ? <img src={photo} alt={`${n.title} 사진`} onError={photoFailed} /> : <CatArt category={n.category} className="cat-art an-art" />}
        </div>
        <span className="muted small">{WHAT[n.targetType]}{n.category && ` · ${labelOf(CATEGORIES, n.category)}`}</span>
        <strong>{n.title}</strong>
        {n.excerpt && <p className="an-excerpt">{n.excerpt}</p>}
      </div>
      <div className="an-reason">
        <b>관리자가 적은 이유</b>
        <p>{n.reason}</p>
      </div>
      <p className="an-next">{next}</p>
      <p className="muted small an-at">{formatFull(n.createdAt)}</p>
    </Modal>
  )
}
