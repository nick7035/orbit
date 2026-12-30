import { put } from '../../../src/api.js'
import Icon from '../../../src/components/Icon.jsx'
import { whenLabel } from '../lib/rules.js'
import MobileText from '../shell/MobileText.jsx'
import { Failure, Header, Loading, useGone, useMobile } from '../shell/navigation.jsx'
import useAct from '../shell/useAct.js'
import useData from '../shell/useData.js'

// 공지 읽기. 쓰기 · 고치기 · 누가 확인했는지는 웹 화면에서 해요.
export default function NoticePage({ id }) {
  const { team } = useMobile()
  const list = useData(`/api/teams/${team.id}/notices`)
  const notice = list.data?.notices.find(n => n.id === id)
  const { act, busy, error } = useAct(list.reload)
  useGone(!!list.data && !notice, '지워진 공지예요')
  return <>
    <Header title="공지" back="/m" />
    <main className="m-scroll">
      <Failure error={list.error} retry={list.reload} />
      {!notice && !list.error && <Loading label="공지를 불러오고 있어요" />}
      {notice && <section className="m-section">
        <h2 className="m-title">{notice.title}</h2>
        <p className="m-subline">
          {[notice.mustRead && '필독', notice.author?.name ?? '나간 팀원', whenLabel(notice.createdAt)].filter(Boolean).join(' · ')}
        </p>
        {notice.body ? <div className="m-select"><MobileText text={notice.body} /></div> : <p>내용 없이 제목만 있어요</p>}
        {error && <p className="m-error" role="alert">{error}</p>}
      </section>}
    </main>
    {notice?.mustRead && <div className="m-input m-actions">
      {notice.readByMe ? <p><Icon name="check" size={18} /> 확인했어요</p>
        : <button disabled={busy} onClick={() => act(`/notices/${id}/read`, null, put)}>확인했어요</button>}
    </div>}
  </>
}
