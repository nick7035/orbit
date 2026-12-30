import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useLoginUser } from '../../../../src/auth.js'
import { getProfile, profileRecipes, profileResults } from '../../client.js'
import CardPages from '../../components/CardPages.jsx'
import CmIcon from '../../components/CmIcon.jsx'
import LoadState from '../../components/LoadState.jsx'
import MemberFollowButton from '../../components/MemberFollowButton.jsx'
import ProfileAvatar from '../../components/ProfileAvatar.jsx'
import ProfileDialog, { PROFILE_CHANGED } from '../../components/ProfileDialog.jsx'
import { profilePath } from '../../lib/avatars.js'
import { safeHref } from '../../lib/links.js'
import { useLoad } from '../../lib/useLoad.js'
import NotFoundPage from '../NotFoundPage.jsx'
import { whenText } from '../list/RecipeCard.jsx'

export default function ProfilePage() {
  const { handle } = useParams()
  const user = useLoginUser()
  if (!handle.startsWith('@')) return <NotFoundPage />
  return <Profile key={user?.id ?? 'none'} nickname={handle.slice(1)} />
}

const nameKey = (name) => name?.normalize('NFC').toLowerCase()

function Profile({ nickname }) {
  const navigate = useNavigate()
  const [editing, setEditing] = useState(null)
  const [revision, setRevision] = useState(0)
  const editButton = useRef(null)
  const restoreFocus = useRef(false)
  const savedRoute = useRef(null)
  const { data, error, retry } = useLoad(() => getProfile(nickname), JSON.stringify([nickname, revision]))
  // 팔로우 단추를 누른 뒤의 팔로워 수. 그때 보던 프로필에만 써요
  const [followed, setFollowed] = useState({ data: null, count: 0 })
  const followers = followed.data === data ? followed.count : data?.followerCount

  useEffect(() => {
    if (savedRoute.current !== nickname) {
      setEditing(null)
      restoreFocus.current = false
    }
    savedRoute.current = null
  }, [nickname])

  useEffect(() => {
    const changed = ({ detail: { before, nickname: next } }) => {
      const key = nameKey(nickname)
      if (!data?.mine && key !== nameKey(before) && key !== nameKey(next)) return
      if (nickname !== next) {
        savedRoute.current = next
        navigate(profilePath(next), { replace: true })
      } else {
        setRevision((n) => n + 1)
      }
    }
    window.addEventListener(PROFILE_CHANGED, changed)
    return () => window.removeEventListener(PROFILE_CHANGED, changed)
  }, [data, nickname, navigate])

  useEffect(() => {
    if (!editing && restoreFocus.current && editButton.current) {
      restoreFocus.current = false
      editButton.current.focus({ preventScroll: true })
    }
  }, [editing, data])

  return (
    <>
      {editing && <ProfileDialog current={editing} onClose={() => {
        restoreFocus.current = true
        setEditing(null)
      }} />}
      {data ? (
        <>
          <section className="cm-panel cm-profile-head">
            <div className="cm-profile-summary">
              <ProfileAvatar nickname={data.nickname} avatar={data.avatar} size={96} />
              <div>
                <h1>{data.nickname}</h1>
                <div className="cm-profile-counts">
                  <span>팔로워 <b>{followers.toLocaleString()}</b></span>
                  <span>설계도 <b>{data.recipeCount.toLocaleString()}</b></span>
                  <span>받은 좋아요 <b>{data.likeCount.toLocaleString()}</b></span>
                  <span>발사됨 <b>{data.launchCount.toLocaleString()}</b></span>
                </div>
              </div>
              {data.mine ? <button ref={editButton} className="btn btn-secondary" type="button"
                onClick={() => setEditing(data)}>프로필 꾸미기</button>
                : <MemberFollowButton nickname={data.nickname} following={data.following} followId={data.followId}
                  onChange={({ count }) => setFollowed({ data, count })} />}
            </div>
            <Tags title="자주 쓰는 도구" names={data.tools} />
            <Tags title="자주 쓰는 모델" names={data.models} />
            {data.awards.length > 0 && (
              <div className="cm-profile-awards">
                {data.awards.map((a) => (
                  <Link key={a.contestId} className="cm-contest-badge is-award" to={`/blueprint/${a.recipeId}`}
                    title={a.recipeTitle} aria-label={`${a.award} · ${a.contestTitle} · ${a.recipeTitle}`}>
                    <CmIcon name="trophy" size={14} /> {a.award} · {a.contestTitle}
                  </Link>
                ))}
              </div>
            )}
          </section>
          <Lists profile={data} />
        </>
      ) : error?.status === 404 ? <p className="cm-state">없는 프로필이에요</p>
        : <LoadState error={error} retry={retry} />}
    </>
  )
}

function Tags({ title, names }) {
  if (!names.length) return null
  return (
    <div className="cm-profile-tags">
      <b>{title}</b>
      {names.map((name) => <span className="cm-tag" key={name}>{name}</span>)}
    </div>
  )
}

function Lists({ profile }) {
  const [results, setResults] = useState(false)
  const [sort, setSort] = useState('new')
  const { nickname, resultCount } = profile
  return (
    <>
      <div className="cm-cats cm-profile-tabs">
        <button type="button" aria-pressed={!results} onClick={() => setResults(false)}>설계도</button>
        <button type="button" aria-pressed={results} onClick={() => setResults(true)}>만든 결과물 {resultCount}</button>
        {!results && <select aria-label="설계도 정렬" value={sort} onChange={(e) => setSort(e.target.value)}>
          <option value="new">최신순</option>
          <option value="popular">인기순</option>
        </select>}
      </div>
      {results ? (
        <CardPages key="results" name={`results/${nickname}`} load={(page) => profileResults(nickname, page)} renderItem={(item) => <Result item={item} />}
          empty={<p className="cm-state">아직 올린 결과물이 없어요.</p>} />
      ) : (
        <CardPages key={sort} name={`recipes/${nickname}/${sort}`} load={(page) => profileRecipes(nickname, sort, page)}
          empty={<p className="cm-state">아직 올린 설계도가 없어요.</p>} />
      )}
    </>
  )
}

function Result({ item }) {
  const href = safeHref(item.siteUrl)
  return (
    <article className="cm-panel cm-profile-result">
      {item.imageUrl && <img src={item.imageUrl} loading="lazy" alt="" />}
      <p>{item.note}</p>
      <Tags title="도구" names={item.tools} />
      <Tags title="모델" names={item.models} />
      <time className="cm-muted" dateTime={item.createdAt}>{whenText(item.createdAt)}</time>
      {href && <a href={href} target="_blank" rel="noopener noreferrer nofollow">사이트 열기 ↗</a>}
      <Link to={`/blueprint/${item.recipeId}`}>원래 설계도 · {item.recipeTitle}</Link>
    </article>
  )
}
