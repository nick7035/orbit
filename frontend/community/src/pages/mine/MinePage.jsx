import { Link } from 'react-router-dom'
import { listMine } from '../../client.js'
import CardPages from '../../components/CardPages.jsx'

/** 내가 올린 설계도 (최근에 올린 순). 숨긴 글도 나와요. 로그인해야 들어와요 (App.jsx 의 RequireLogin) */
export default function MinePage() {
  return (
    <>
      <div className="cm-list-head">
        <div className="cm-list-intro">
          <h1>내 설계도</h1>
          <p>내가 올린 설계도를 모아 두는 곳이에요. 최근에 올린 순서예요.</p>
        </div>
      </div>
      <CardPages
        name="mine"
        load={listMine}
        empty={(
          <div className="cm-state">
            <p>아직 올린 설계도가 없어요.</p>
            <p className="cm-muted">만든 과정을 올리면 여기에 모여요.</p>
            <Link className="btn btn-primary" to="/new">설계도 올리기</Link>
          </div>
        )}
      />
    </>
  )
}
