import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import FileTypeIcon, { FolderTypeIcon } from '../../../src/components/FileTypeIcon.jsx'
import Icon from '../../../src/components/Icon.jsx'
import Attach from '../camera/Attach.jsx'
import { filesUrl, folderPath } from '../lib/files.js'
import { whenLabel } from '../lib/rules.js'
import { Failure, Header, useMobile } from '../shell/navigation.jsx'
import useData from '../shell/useData.js'

// 화면 기록마다 찾던 말과 스크롤 위치를 기억해요. 탭으로 새로 들어오면 기록이 달라서 처음부터예요.
const places = new Map()

export default function Files({ folder }) {
  const { user, team, leave, sheet, open, close, exitConversation, setNotice } = useMobile()
  const base = '/m/t/' + team.id + '/files'
  const api = '/api/teams/' + team.id
  const location = useLocation()
  // 시트를 열면 기록이 하나 늘어나서, 처음 들어온 기록을 잡아 둬요.
  const [place] = useState(() => user.id + ':' + location.key + location.pathname + location.search)
  const [saved] = useState(() => places.get(place) ?? { search: '', top: 0 })
  const [search, setSearch] = useState(saved.search)
  const main = useRef(null)
  const restored = useRef(false)
  const remember = patch => places.set(place, { ...saved, ...places.get(place), ...patch })
  const q = search.trim()
  const root = folder === null
  function unavailable(e) {
    if (e.status === 403 && e.code === 'FORBIDDEN') leave()
    if (!root && e.status === 404 && e.code === 'NOT_FOUND') missing()
  }
  function missing() {
    setNotice('폴더를 찾을 수 없어요')
    exitConversation(base)
  }
  const folders = useData(api + '/folders', unavailable)
  const path = folders.data && folderPath(folders.data, folder)
  const parent = path?.at(-2)
  const recent = useData(root && !q && api + '/overview')
  const list = useData(q ? api + '/files?q=' + encodeURIComponent(q) : filesUrl(team.id, folder), unavailable)
  useEffect(() => {
    if (path === null) missing()
  }, [path])
  const children = folders.data?.filter(f => q ? f.name.toLowerCase().includes(q.toLowerCase()) : (f.parentId ?? null) === folder)
  const arrived = !!folders.data && !!list.data && (!root || !!q || !!recent.data)
  useLayoutEffect(() => {
    if (!arrived || restored.current) return
    restored.current = true
    main.current.scrollTop = saved.top
  }, [arrived])
  // 최근 파일은 올린 사람을 이름으로만 주고, 들어 있는 폴더 이름도 줘요.
  const row = f => <Link key={f.id} className="m-row" to={base + '/' + f.id}>
    <FileTypeIcon name={f.name} size={40} />
    <span className="m-grow"><span className="m-cut">{f.name}</span>
      <small className="m-cut">{[f.folderName, f.uploadedByName ?? f.uploadedBy?.name, whenLabel(f.updatedAt)].filter(Boolean).join(' · ')}</small></span>
  </Link>
  // 폴더에 안 넣은 파일은 아래 목록에 바로 보여서 최근 파일에서는 빼요(같은 파일이 두 번 보이지 않게).
  const newest = recent.data?.recentFiles?.filter(f => f.folderName) ?? []
  // 최근 파일이 늦게 와서 누르려던 줄이 밀리지 않게 같이 그려요.
  const waiting = root && !q && !recent.data && !recent.error
  // 받는 동안 빈 화면이면 파일이 없는 줄 알아요
  const loading = waiting || (!folders.data && !folders.error) || (!list.data && !list.error)
  const nothing = children?.length === 0 && list.data?.length === 0
  const title = root ? '파일' : path?.at(-1)?.name ?? '폴더'
  return <>
    <Header title={title} over={root && team.name} back={!root && (parent ? base + '?folder=' + parent.id : base)} />
    <main className="m-scroll" ref={main} onScroll={e => remember({ top: e.currentTarget.scrollTop })}>
      {path?.length > 1 && <p>{path.map(f => f.name).join(' / ')}</p>}
      <input className="m-search" type="search" value={search} placeholder="이름으로 찾기" aria-label="이름으로 찾기"
        onChange={e => {
          setSearch(e.target.value)
          remember({ search: e.target.value })
        }} />
      {loading && <p className="m-empty" role="status">불러오고 있어요…</p>}
      {!!newest.length && <section className="m-section"><h2>최근 파일</h2>{newest.map(row)}</section>}
      {!waiting && <section className="m-section">
        {!!newest.length && <h2>폴더와 파일</h2>}
        <Failure error={folders.error} retry={folders.reload} />
        {children?.map(f => <Link key={f.id} className="m-row" to={base + '?folder=' + f.id}>
          <FolderTypeIcon size={36} /><span className="m-grow m-cut">{f.name}</span><Icon name="chevron" />
        </Link>)}
        <Failure error={list.error} retry={list.reload} />
        {list.data?.map(row)}
        {nothing && <p className="m-empty">{q ? '찾는 파일이 없어요' : '아직 파일이 없어요'}</p>}
      </section>}
    </main>
    <div className="m-fab"><button aria-label="파일 올리기" disabled={!root && !path} onClick={() => open('attach')}>
      <Icon name="upload" size={20} />올리기
    </button></div>
    {sheet?.name === 'attach' && <Attach folder={folder} destination={root ? team.name + ' · 맨 위' : title}
      onUnavailable={unavailable} done={f => {
        setNotice(f.name + ' 파일을 올렸어요')
        list.reload()
        recent.reload()
        close()
      }} />}
  </>
}
