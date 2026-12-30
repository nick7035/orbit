import { useSafeSrc } from './SafeImg.jsx'
import './detail.css'

/** 상세 화면(의뢰·서비스)이 같이 쓰는 조각. 모양은 detail.css */

/** 돈이 오가는 방식. 누구에게나 같은 안내라 작은 글로 맨 아래에 둬요 */
export function PayNote() {
  return (
    <p className="dt-fine">
      의뢰인이 결제하면 Orbit이 돈을 보관하고, 단계별 작업물을 확정할 때마다 수수료를 뺀 금액이 전문가에게 넘어가요.
      작업물을 받고 응답이 없으면 정해진 기간이 지나 자동으로 확정돼요. 지금은 연습용 결제라 실제 돈이 오가지 않아요.
    </p>
  )
}

/** 본문 속 사진 한 장: 원래 비율 그대로. 못 불러오면 아무것도 안 보여요 */
export function DetailPhoto({ src, name, onOpen }) {
  const [ok, fail] = useSafeSrc(src)
  if (!ok) return null
  return (
    <button type="button" className="dt-photo" onClick={() => onOpen(ok)} aria-label={`${name} 크게 보기`}>
      <img src={ok} onError={fail} alt={name} />
    </button>
  )
}
