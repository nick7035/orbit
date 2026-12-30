import { Link } from 'react-router-dom'
import { listSaved } from '../../client.js'
import CardPages from '../../components/CardPages.jsx'

/** 저장한 레시피 (최근에 저장한 순). 로그인해야 들어와요 (App.jsx 의 RequireLogin) */
export default function SavedPage() {
  return (
    <>
      <div className="cm-list-head">
        <div className="cm-list-intro">
          <h1>저장한 설계도</h1>
          <p>다시 보고 싶은 설계도를 모아 두는 곳이에요. 최근에 저장한 순서예요.</p>
        </div>
      </div>
      <CardPages
        name="saved"
        load={listSaved}
        empty={(
          <div className="cm-state">
            <p>아직 저장한 설계도가 없어요.</p>
            <p className="cm-muted">마음에 드는 설계도에서 저장을 누르면 여기에 모여요.</p>
            <Link className="btn btn-primary" to="/">설계도 둘러보기</Link>
          </div>
        )}
      />
    </>
  )
}
