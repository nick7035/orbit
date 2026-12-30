import { Link } from 'react-router-dom'
import { listFollowing } from '../../client.js'
import ProfileAvatar from '../../components/ProfileAvatar.jsx'
import CardPages from '../../components/CardPages.jsx'
import MemberFollowButton from '../../components/MemberFollowButton.jsx'
import { profilePath } from '../../lib/avatars.js'

/** 내가 팔로우한 사람 (최근에 팔로우한 순). 나만 봐요. 로그인해야 들어와요 (App.jsx 의 RequireLogin) */
export default function FollowingPage() {
  return (
    <>
      <div className="cm-list-head">
        <div className="cm-list-intro">
          <h1>팔로잉</h1>
          <p>팔로우한 사람이 새 설계도를 올리면 종으로 알려 드려요. 이 목록은 나만 볼 수 있어요.</p>
        </div>
      </div>
      <CardPages
        name="following"
        // 쪽 번호가 아니라 마지막 줄 다음부터 받아요. 목록에서 취소해도 건너뛰는 사람이 없어요
        load={(_, last) => listFollowing(last?.id)}
        renderItem={(item) => <Person item={item} />}
        empty={(
          <div className="cm-state">
            <p>아직 팔로우한 사람이 없어요.</p>
            <p className="cm-muted">프로필에서 팔로우를 누르면 새 설계도를 알려 드려요.</p>
            <Link className="btn btn-primary" to="/">설계도 둘러보기</Link>
          </div>
        )}
      />
    </>
  )
}

/** 취소해도 줄은 그대로 둬요. 잘못 눌렀으면 그 자리에서 다시 팔로우할 수 있어요 */
function Person({ item }) {
  return (
    <article className="cm-panel cm-following">
      <Link className="cm-following-link" to={profilePath(item.author.nickname)}>
        <ProfileAvatar nickname={item.author.nickname} avatar={item.author.avatar} size={40} />
        <span>
          <b className="cm-author-name">{item.author.nickname}</b>
          <span className="cm-muted">설계도 {item.recipeCount.toLocaleString()}</span>
        </span>
      </Link>
      <MemberFollowButton nickname={item.author.nickname} following followId={item.id} />
    </article>
  )
}
