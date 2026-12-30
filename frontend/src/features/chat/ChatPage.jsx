import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { del, get, patch, post, put, upload } from '../../api.js'
import { onStatus, subscribe } from '../../realtime.js'
import { afterReconnect } from '../../reconnect.js'
import { sendOnce } from '../../sendOnce.js'
import { formatDay, formatTime, sameDay } from '../../format.js'
import { useWorkspace } from '../../components/AppShell.jsx'
import Icon from '../../components/Icon.jsx'
import { useAsk } from '../../components/AskDialog.jsx'
import { useUploadConfirm } from '../../components/UploadConfirm.jsx'
import MessageItem from './MessageItem.jsx'
import Composer from './Composer.jsx'
import ChatNotifyBanner from './ChatNotifyBanner.jsx'
import CreateRoomDialog from './CreateRoomDialog.jsx'
import ChatLibrary from './ChatLibrary.jsx'
import RoomMembersDialog from './RoomMembersDialog.jsx'
import CreateVoteDialog from '../vote/CreateVoteDialog.jsx'
import AiSummaryDialog from '../ai/AiSummaryDialog.jsx'
import FilePreview from '../cloud/FilePreview.jsx'
import useNotices from '../notice/useNotices.jsx'
import { notifyChatRead, setActiveChatRoom } from './chatUnread.js'
import { canDeleteMessage } from './chatRules.js'
import { withNewer, withQuote } from './messageChanges.js'
import { leaderText } from '../../pages/team/roles.js'
import TypingIndicator from './TypingIndicator.jsx'
import MessageSkeleton, { fadeIn } from '../../components/MessageSkeleton.jsx'
import { useTypingUsers } from './typing.js'
import ContextMenu from '../../components/ContextMenu.jsx'
import Modal from '../../components/Modal.jsx'
import { josa } from '../../josa.js'
import './chat.css'

const PAGE = 30

// 나에게서만 지운 메시지: 사람마다 이 브라우저에 저장해요 (다른 사람 화면에는 그대로)
const HIDDEN_KEY = (meId) => `orbit.chat.hidden.${meId ?? 'me'}`
const HIDDEN_MAX = 2000
function loadHidden(meId) {
  try {
    const v = JSON.parse(localStorage.getItem(HIDDEN_KEY(meId)) || '[]')
    return new Set(Array.isArray(v) ? v : [])
  } catch {
    return new Set()
  }
}
function saveHidden(meId, set) {
  try { localStorage.setItem(HIDDEN_KEY(meId), JSON.stringify([...set].slice(-HIDDEN_MAX))) } catch { /* 저장이 막혀도 이번 화면에서는 숨겨요 */ }
}

/** 투표 방송에는 내 선택(myOptionIds)이 없어서, 내가 가진 값을 지켜요 */
function mergeVote(prev, incoming) {
  if (!prev) return incoming
  return { ...incoming, myOptionIds: incoming.myOptionIds ?? prev.myOptionIds }
}

/**
 * 실시간 팀 채팅.
 * @param teamId  팀 id
 * @param me      { id, name }
 * @param role    내 팀 역할 LEADER·MANAGER·MEMBER. 팀장은 관리자·팀원 글, 관리자는 팀원 글도 지울 수 있어요 (chatRules.js)
 * @param onOpenFile(file) 파일을 팀 클라우드에서 볼 때 (미리보기의 "팀 클라우드에서 보기"). 파일 카드를 누르면 채팅 안에서 미리보기가 떠요
 */
export default function ChatPage({ teamId, me, role, onOpenFile, onUnreadChange }) {
  // 다른 화면에서 사람 우클릭 → "팀 대화에서 @부르기": ?mention=이름 을 입력창에 넣고 주소에서 지워요
  const [searchParams, setSearchParams] = useSearchParams()
  const [mention, setMention] = useState(null) // { name, key }
  const mentionParam = searchParams.get('mention')
  const roomParam = searchParams.get('room')
  const messageParam = searchParams.get('message') // 멘션 알림: 그 메시지로 바로 가요
  const pendingJump = useRef(null) // { room, id } 방을 연 뒤 갈 메시지
  const jumpRef = useRef(null)
  const [drafts, setDrafts] = useState({}) // 방마다 쓰던 글
  const dialog = useAsk()
  const confirmUpload = useUploadConfirm() // 올리기 전 미리보기·확인 창
  // 여행 팀은 '팀장' 을 '리더' 라고 불러요
  const { teams } = useWorkspace()
  const travel = teams?.find((t) => String(t.id) === String(teamId))?.template === 'TRAVEL'
  const notices = useNotices(teamId, { travel })
  const [rooms, setRooms] = useState([])
  const [uploads, setUploads] = useState([]) // 채팅방에 올리는 중인 파일 [{ key, name, size, progress, error, abort }]
  const [dropping, setDropping] = useState(false)
  const [viewFile, setViewFile] = useState(null) // 채팅 안에서 미리보기 중인 파일 { id, name }
  // 팀이 자료 AI 요약을 껐으면 미리보기에서 요약 버튼을 숨겨요 (클라우드 화면과 같은 설정)
  const [fileAi, setFileAi] = useState(true)
  useEffect(() => {
    let alive = true
    get(`/api/teams/${teamId}/ai-settings`).then((s) => { if (alive) setFileAi(!!s.fileSummary) }).catch(() => {})
    return () => { alive = false }
  }, [teamId])
  const [roomId, setRoomId] = useState(null)
  const roomIdRef = useRef(roomId)
  roomIdRef.current = roomId
  const [messages, setMessages] = useState([])
  const messagesRef = useRef(messages)
  messagesRef.current = messages
  // 메시지를 다 불러온 방. 이 방이 아니면 "불러오는 중"이라 "아직 메시지가 없어요"를 보이지 않아요
  const [loadedRoom, setLoadedRoom] = useState(null)
  // 방 목록을 처음 불러왔는지. 그전에는 제목·팀원 수·안내 문구 대신 뼈대를 보여요
  const [roomsLoaded, setRoomsLoaded] = useState(false)
  const [hasMore, setHasMore] = useState(false)
  const [members, setMembers] = useState([])
  const [error, setError] = useState('')
  const [status, setStatus] = useState('idle')
  const [voteOpen, setVoteOpen] = useState(false)
  const [aiOpen, setAiOpen] = useState(false)
  // 투표 만들기·AI 요약 창은 연 방에 묶여 있어요. 열려 있는 동안 방이 바뀌면(방 삭제·내보내기 등으로 다른 방이 열림) 닫아요.
  // 그대로 두면 비공개 방에서 쓰던 투표가 새로 열린 방(예: 팀 전체 대화)에 올라가요
  const roomDialogs = useRef({ vote: false, ai: false })
  roomDialogs.current = { vote: voteOpen, ai: aiOpen }
  const [createOpen, setCreateOpen] = useState(false)
  const [membersRoomId, setMembersRoomId] = useState(null)
  const initialRoomParam = useRef(null) // 방 목록을 받으면 열 방 (?room=)
  const [search, setSearch] = useState('')
  const [results, setResults] = useState(null)
  const listRef = useRef(null)
  const stickToBottom = useRef(true)
  const keepScroll = useRef(null)
  const [atBottom, setAtBottom] = useState(true)
  const [newBelow, setNewBelow] = useState(0) // 위로 올려 읽는 동안 아래에 온 새 메시지 수
  const roomGen = useRef(0) // 방을 바꿀 때마다 올려서, 늦게 온 이전 방의 응답을 버려요
  const olderBusy = useRef(null) // 이전 메시지를 불러오는 중인 방의 번호표 (roomGen)
  const [loadingOlder, setLoadingOlder] = useState(false)
  // 검색 결과에서 건너가면 최신 메시지까지 다 불러온 게 아니에요 (아래로 내리면 이어서 불러와요)
  const [hasNewer, setHasNewer] = useState(false)
  const hasNewerRef = useRef(false)
  hasNewerRef.current = hasNewer
  const newerBusy = useRef(false)
  const [libraryOpen, setLibraryOpen] = useState(false) // 모아보기
  const [reads, setReads] = useState({}) // 지금 방의 사람마다 읽은 위치 { [userId]: messageId }
  const [readsRoom, setReadsRoom] = useState(null) // 읽은 위치를 다 불러온 방 (그전에는 숫자를 안 보여 줘요)
  const [highlightId, setHighlightId] = useState(null)
  const [replies, setReplies] = useState({}) // 방마다 답장 중인 메시지 { [roomId]: message }
  const [hiddenIds, setHiddenIds] = useState(() => loadHidden(me?.id)) // 나에게서만 지운 메시지
  const scrollToId = useRef(null)
  const [lastSearch, setLastSearch] = useState(null) // { q, results } 검색 결과로 돌아가기
  const [copied, setCopied] = useState(false) // 잠깐 띄울 알림 글 (false 면 없음)
  const [selection, setSelection] = useState(null) // 여러 개 고르기 중이면 고른 메시지 id 들 (Set)
  const lastPicked = useRef(null)
  const [selBusy, setSelBusy] = useState(false)
  const [roomMenu, setRoomMenu] = useState(null) // 채팅방 우클릭 { room, x, y }
  const [abandoned, setAbandoned] = useState([]) // 참여자가 모두 나간 지정 멤버 방 [{ id, name }] (팀장·관리자만)
  const [cleanupOpen, setCleanupOpen] = useState(false)
  const canCleanup = role === 'LEADER' || role === 'MANAGER'

  const room = rooms.find((r) => r.id === roomId)
  const dialogRoomId = useRef(roomId)
  useEffect(() => {
    if (dialogRoomId.current === roomId) return
    dialogRoomId.current = roomId
    const { vote, ai } = roomDialogs.current
    if (!vote && !ai) return
    setVoteOpen(false)
    setAiOpen(false)
    setError(vote ? '투표를 만들던 채팅방을 더 볼 수 없어서 창을 닫았어요.' : 'AI 요약을 보던 채팅방을 더 볼 수 없어서 창을 닫았어요.')
  }, [roomId])
  const loadingRoom = !roomsLoaded || (roomId != null && loadedRoom !== roomId)
  const membersRoom = membersRoomId != null ? rooms.find((r) => r.id === membersRoomId) ?? null : null

  // ---------------------------------------------------------- 방 목록
  const roomsSeq = useRef(0)
  const roomsShown = useRef(0) // 지금 보이는 목록을 몇 번째로 물어봤는지
  const loadRooms = useCallback(async () => {
    const mine = ++roomsSeq.current
    const list = await get(`/api/teams/${teamId}/rooms`)
    if (mine < roomsShown.current) return list // 더 늦게 물어본 답을 이미 보여 줬어요. 옛 목록으로 되돌리지 않아요
    roomsShown.current = mine
    setRooms(list)
    setRoomsLoaded(true)
    const wanted = initialRoomParam.current
    if (wanted && list.some((r) => r.id === wanted)) {
      initialRoomParam.current = null
      setRoomId(wanted)
    } else {
      // 다른 화면에 갔다 와도 마지막에 보던 방을 열어요. 그 방이 없어졌거나 나갔으면 기본 방
      const has = (id) => id != null && list.some((r) => r.id === id)
      const last = loadLastRoom(me.id, teamId)
      setRoomId((cur) => (has(cur) ? cur : has(last) ? last : list[0]?.id ?? null))
    }
    return list
  }, [teamId, me.id])

  useEffect(() => {
    loadRooms().catch((e) => {
      setError(e.message)
      setRoomsLoaded(true)
    })
  }, [loadRooms])

  // 빈 방은 방 목록에 없어서 따로 불러요
  const loadAbandoned = useCallback(async () => {
    setAbandoned(canCleanup ? await get(`/api/teams/${teamId}/rooms/abandoned`) : [])
  }, [teamId, canCleanup])

  useEffect(() => {
    loadAbandoned().catch(() => {}) // 못 불러와도 채팅은 그대로 써요
  }, [loadAbandoned])

  // 주소의 ?room= · ?mention= 은 한 번 쓰고 지워요 (대화 화면에 있을 때 알림을 눌러도 그 방이 열리게)
  const roomsRef = useRef(rooms)
  roomsRef.current = rooms
  useEffect(() => {
    if (!mentionParam && !roomParam && !messageParam) return
    if (mentionParam) setMention({ name: mentionParam, key: Date.now() })
    const wanted = Number(roomParam)
    const messageId = Number(messageParam)
    if (wanted) {
      if (messageId) pendingJump.current = { room: wanted, id: messageId }
      if (wanted === roomIdRef.current && messageId) {
        // 이미 그 방을 보고 있으면 바로 그 메시지로 가요
        pendingJump.current = null
        jumpRef.current?.({ id: messageId })
      } else if (roomsRef.current.some((r) => r.id === wanted)) setRoomId(wanted)
      else {
        initialRoomParam.current = wanted
        loadRooms().catch((e) => setError(e.message))
      }
    }
    setSearchParams((sp) => {
      const next = new URLSearchParams(sp)
      next.delete('mention')
      next.delete('room')
      next.delete('message')
      return next
    }, { replace: true })
  }, [mentionParam, roomParam, messageParam, setSearchParams, loadRooms])

  useEffect(() => onStatus(setStatus), [])

  // 다른 팀원이 채팅방을 만들거나 지우면 목록을 다시 불러요
  useEffect(() => subscribe(`/topic/teams/${teamId}/chat`, () => {
    loadRooms().catch(() => {})
    loadAbandoned().catch(() => {})
  }), [teamId, loadRooms, loadAbandoned])

  // 지금 보는 방을 기억해요 (목록에 있는 이 팀의 방일 때만)
  const inThisTeam = String(room?.teamId) === String(teamId)
  useEffect(() => {
    if (!inThisTeam) return
    try { localStorage.setItem(lastRoomKey(me.id, teamId), String(roomId)) } catch { /* 저장이 막히면 기본 방부터 열려요 */ }
  }, [inThisTeam, roomId, teamId, me.id])

  // 왼쪽 메뉴의 안 읽은 수가 지금 보는 방은 세지 않게 알려 둬요
  useEffect(() => {
    setActiveChatRoom(roomId)
    return () => setActiveChatRoom(null)
  }, [roomId])

  // 채팅방이 지워지면 (내가 지웠든 다른 팀원이 지웠든) 목록에서 빼고, 보고 있던 방이면 첫 방으로 옮겨요
  const dropRoom = useCallback((rid) => {
    setRooms((list) => {
      const next = list.filter((x) => x.id !== rid)
      setRoomId((cur) => (cur === rid ? next[0]?.id ?? null : cur))
      return next
    })
  }, [])


  useEffect(() => {
    onUnreadChange?.(rooms.reduce((s, r) => s + (r.id === roomId ? 0 : r.unreadCount), 0))
  }, [rooms, roomId, onUnreadChange])

  // 다른 방의 새 메시지는 안 읽은 수만 올려요
  useEffect(() => {
    const offs = rooms.filter((r) => r.id !== roomId).map((r) =>
      subscribe(`/topic/rooms/${r.id}`, (e) => {
        if (e.event === 'ROOM_DELETED') { dropRoom(r.id); return }
        if (e.event !== 'MESSAGE_CREATED' || !e.message) return
        // 마지막 메시지 id 는 내가 보낸 것이어도 맞춰요 ("읽음으로 표시" 가 이 값까지 읽음 처리해요)
        if (String(e.message.sender?.id) === String(me.id)) {
          setRooms((list) => list.map((x) => (x.id === r.id ? { ...x, lastMessageId: Math.max(x.lastMessageId ?? 0, e.message.id ?? 0) || null } : x)))
          return
        }
        const mentioned = e.message.mentions?.some((u) => String(u.id) === String(me.id))
        setRooms((list) => list.map((x) => (x.id === r.id
          ? {
            ...x,
            unreadCount: x.unreadCount + 1,
            mentionCount: x.mentionCount + (mentioned ? 1 : 0),
            lastMessageId: Math.max(x.lastMessageId ?? 0, e.message.id ?? 0) || null,
          } : x)))
      }, { onDenied: () => loadRooms().catch(() => {}) }))
    return () => offs.forEach((off) => off())
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rooms.map((r) => r.id).join(','), roomId, me.id])

  // ---------------------------------------------------------- 현재 방
  const sentRead = useRef(new Map()) // 방 → 서버에 읽었다고 알린 마지막 메시지 id
  const markRead = useCallback((rid, lastId) => {
    // 화면을 안 보고 있으면 알리지 않아요. 돌아왔을 때 아래 onVisible 이 알려요
    if (!lastId || document.visibilityState !== 'visible') return
    if ((sentRead.current.get(rid) ?? 0) < lastId) {
      sentRead.current.set(rid, lastId)
      put(`/api/rooms/${rid}/read`, { messageId: lastId }).catch(() => {
        if (sentRead.current.get(rid) === lastId) sentRead.current.delete(rid) // 다음에 다시 알려요
      })
    }
    setRooms((list) => (list.some((x) => x.id === rid && (x.unreadCount || x.mentionCount))
      ? list.map((x) => (x.id === rid ? { ...x, unreadCount: 0, mentionCount: 0 } : x)) : list))
    notifyChatRead(rid)
  }, [])

  /** 읽은 위치는 앞으로만 가요 (늦게 온 응답이 방금 온 알림을 되돌리지 않게) */
  const addReads = useCallback((list) => setReads((cur) => {
    const next = { ...cur }
    list.forEach((x) => { next[x.userId] = Math.max(next[x.userId] ?? 0, x.messageId) })
    return next
  }), [])

  // 화면을 연 뒤에 연결되면(처음이든 다시든), 그 사이 놓친 메시지와 방별 안 읽은 수를 다시 불러와요
  useEffect(() => onStatus(afterReconnect(() => {
    loadRooms().catch(() => {})
    if (!roomId) return
    get(`/api/rooms/${roomId}/reads`).then((list) => { if (roomIdRef.current === roomId) addReads(list) }).catch(() => {})
    // 검색 결과로 옛 대화를 보는 중이면 최신 메시지를 붙이지 않아요 (사이가 비어요). 맨 아래로 가면 최신부터 다시 받아요
    if (hasNewerRef.current) return
    const gen = roomGen.current
    const lastId = messagesRef.current.at(-1)?.id ?? 0 // 받는 동안 새로 온 것 말고, 끊기기 전까지 본 곳
    get(`/api/rooms/${roomId}/messages?size=${PAGE}`)
      .then((latest) => {
        if (roomGen.current !== gen || hasNewerRef.current) return // 그사이 다른 방으로 옮겼거나 검색으로 건너갔어요
        let replaced = false
        setMessages((list) => {
          // 끊긴 사이 한 번에 받는 양(PAGE)보다 많이 왔으면 가운데가 비어요: 최신 쪽으로 바꾸고, 위로 올리면 이어 불러와요
          if (latest.length === PAGE && latest[0].id > lastId) {
            replaced = true
            return withNewer(latest, list)
          }
          const byId = new Map(list.map((m) => [m.id, m]))
          latest.forEach((m) => byId.set(m.id, m))
          return [...byId.values()].sort((a, b) => a.id - b.id)
        })
        if (replaced) setHasMore(true)
        markRead(roomId, latest.at(-1)?.id)
      })
      .catch(() => {})
  })), [roomId, loadRooms, markRead, addReads])

  useEffect(() => {
    if (!roomId) return
    let cancelled = false
    roomGen.current += 1
    setLoadingOlder(false)
    setError('') // 앞 방에서 난 오류는 지워요
    setMessages([])
    setReads({})
    setReadsRoom(null)
    setLoadedRoom(null)
    setHasMore(false)
    setResults(null)
    setSearch('')
    setLastSearch(null)
    setSelection(null)
    setHasNewer(false)
    setHighlightId(null)
    stickToBottom.current = true
    setAtBottom(true)
    setNewBelow(0)
    Promise.all([get(`/api/rooms/${roomId}/messages?size=${PAGE}`), get(`/api/rooms/${roomId}/members`)])
      .then(([list, mem]) => {
        if (cancelled) return
        setMessages((cur) => withNewer(list, cur)) // 받는 동안 실시간으로 온 메시지를 지우지 않게
        setHasMore(list.length === PAGE)
        setMembers(mem)
        setLoadedRoom(roomId)
        markRead(roomId, list.at(-1)?.id)
        // 멘션 알림으로 들어왔으면 그 메시지로 가요
        const jump = pendingJump.current
        if (jump?.room === roomId) {
          pendingJump.current = null
          jumpRef.current?.({ id: jump.id })
        }
      })
      .catch((e) => {
        if (cancelled) return
        setError(e.message)
        setLoadedRoom(roomId) // 뼈대가 계속 돌지 않게
      })

    // 안 읽은 사람 수를 못 불러와도 대화는 그대로 써요
    get(`/api/rooms/${roomId}/reads`).then((list) => { if (!cancelled) { addReads(list); setReadsRoom(roomId) } }).catch(() => {})

    const off = subscribe(`/topic/rooms/${roomId}`, (e) => {
      if (e.event === 'ROOM_DELETED') {
        dropRoom(roomId)
      } else if (e.event === 'ROOM_READ') {
        addReads([e])
      } else if (e.event === 'MESSAGE_CREATED') {
        // 검색 결과에서 건너가 옛 대화를 보는 중이면 사이가 비니까 붙이지 않고, "새 메시지 N개"만 알려요
        if (hasNewerRef.current) {
          if (String(e.message?.sender?.id) !== String(me.id)) setNewBelow((n) => n + 1)
          return
        }
        setMessages((list) => (list.some((x) => x.id === e.message.id) ? list : [...list, e.message]))
        if (!stickToBottom.current && String(e.message?.sender?.id) !== String(me.id)) setNewBelow((n) => n + 1)
        markRead(roomId, e.message.id)
      } else if (e.event === 'MESSAGE_UPDATED' || e.event === 'MESSAGE_DELETED') {
        const changed = e.event === 'MESSAGE_DELETED' ? { ...e.message, deleted: true } : e.message
        setMessages((list) => list.map((x) => (x.id === changed.id ? { ...changed, vote: mergeVote(x.vote, changed.vote ?? x.vote) } : withQuote(x, changed))))
        changeReplies([changed])
      } else if (e.event === 'VOTE_UPDATED') {
        setMessages((list) => list.map((x) => (x.vote?.id === e.vote.id ? { ...x, vote: mergeVote(x.vote, e.vote) } : x)))
      } else if (e.event === 'ROOM_MEMBERS_UPDATED') {
        get(`/api/rooms/${roomId}/members`).then((mem) => {
          if (!cancelled) setMembers(mem)
        }).catch(() => {})
        loadRooms().catch(() => {})
      }
      // 이 방에서 빠졌어요 (끊긴 사이라 소식을 못 받았을 때). 목록을 다시 받으면 다른 방으로 옮겨 가요
    }, { onDenied: () => { if (!cancelled) loadRooms().catch(() => {}) } })
    return () => {
      cancelled = true
      off()
    }
  }, [roomId, markRead, dropRoom, loadRooms, addReads, me.id])

  /** 답장을 쓰는 중인 원글이 지워지면 답장을 풀고, 고쳐지면 고친 글로 보여 줘요 */
  function changeReplies(list) {
    setReplies((all) => {
      const byId = new Map(list.map((m) => [m.id, m]))
      const next = Object.entries(all).filter(([, m]) => !byId.get(m.id)?.deleted)
        .map(([rid, m]) => [rid, byId.has(m.id) ? { ...m, content: byId.get(m.id).content ?? m.content } : m])
      return next.length === Object.keys(all).length && !next.some(([rid, m]) => m !== all[rid]) ? all : Object.fromEntries(next)
    })
  }

  /** 지운 메시지들을 화면에 바로 보여요 (인용한 답장까지). roleOf: 누가 지웠는지 (내 것이면 null) */
  const showDeleted = (ids, roleOf) => {
    setMessages((list) => list.map((x) => {
      if (ids.has(x.id)) return { ...x, deleted: true, content: null, vote: null, deletedByRole: roleOf(x) }
      return ids.has(x.reply?.id) ? withQuote(x, { id: x.reply.id, deleted: true }) : x
    }))
    changeReplies([...ids].map((id) => ({ id, deleted: true })))
  }

  // 이 방에서 지금 입력 중인 사람 (먼저 시작한 순서)
  const typers = useTypingUsers(roomId, me.id)
  // 입력 중 말풍선이 생기거나 없어질 때도 맨 아래를 보고 있었다면 맨 아래에 붙어 있어요
  useLayoutEffect(() => {
    const el = listRef.current
    if (el && stickToBottom.current && keepScroll.current == null) el.scrollTop = el.scrollHeight
  }, [typers.length])

  // ---------------------------------------------------------- 스크롤
  /** 지금 맨 아래를 보고 있는지 재요 (최신 메시지까지 다 불러온 상태에서만) */
  const syncBottom = (el) => {
    const gap = el.scrollHeight - el.scrollTop - el.clientHeight
    const bottom = gap < 80
    stickToBottom.current = bottom
    // "맨 아래로" 버튼은 채팅 화면 두 페이지(보이는 높이 두 배)만큼 넘게 올라갔을 때만 보여요
    setAtBottom(bottom || gap < el.clientHeight * 2)
    if (bottom) setNewBelow(0)
  }

  useLayoutEffect(() => {
    const el = listRef.current
    if (!el) return
    if (scrollToId.current != null) {
      // 검색 결과에서 건너온 메시지를 가운데로
      const target = el.querySelector(`#msg-${scrollToId.current}`)
      scrollToId.current = null
      if (target) el.scrollTop = target.offsetTop - el.clientHeight / 2 + target.offsetHeight / 2
      // 대화가 짧으면 스크롤이 안 생겨 onScroll 이 안 불려요. 여기서 직접 재야 "맨 아래로" 버튼이 남지 않아요
      if (!hasNewerRef.current) syncBottom(el)
    } else if (keepScroll.current != null) {
      el.scrollTop = el.scrollHeight - keepScroll.current
      keepScroll.current = null
    } else if (stickToBottom.current) {
      el.scrollTop = el.scrollHeight
    }
  }, [messages])

  // 이미지·투표 카드가 늦게 그려져 높이가 바뀌어도, 맨 아래를 보고 있었다면 맨 아래에 붙어 있어요
  useEffect(() => {
    const el = listRef.current
    if (!el || typeof ResizeObserver === 'undefined') return undefined
    const ro = new ResizeObserver(() => {
      if (stickToBottom.current && keepScroll.current == null) el.scrollTop = el.scrollHeight
    })
    Array.from(el.children).forEach((c) => ro.observe(c))
    ro.observe(el)
    return () => ro.disconnect()
  }, [messages.length, results])

  const onScroll = () => {
    const el = listRef.current
    if (hasNewerRef.current) {
      const gap = el.scrollHeight - el.scrollTop - el.clientHeight
      // 옛 대화를 보는 중: 맨 아래 근처면 이어서 불러와요
      stickToBottom.current = false
      setAtBottom(false)
      if (gap < 200) loadNewer()
      return
    }
    syncBottom(el)
  }

  // 방의 대화를 다 불러오면 목록이 살짝 나타나요 (툭 바뀌지 않게)
  useEffect(() => {
    if (loadedRoom != null) fadeIn(listRef.current)
  }, [loadedRoom])

  /** 최신 메시지로 돌아오기 (검색 결과에서 건너간 뒤 "맨 아래로") */
  const loadLatest = async (rid = roomId) => {
    const gen = ++roomGen.current // 먼저 보낸 '이어 불러오기' 응답은 버려요
    setLoadingOlder(false)
    try {
      const list = await get(`/api/rooms/${rid}/messages?size=${PAGE}`)
      if (roomGen.current !== gen) return
      stickToBottom.current = true
      setHasNewer(false)
      setHasMore(list.length === PAGE)
      setNewBelow(0)
      setAtBottom(true)
      setMessages(list)
      markRead(rid, list.at(-1)?.id)
    } catch (e) {
      setError(e.message)
    }
  }

  /** 내가 방금 올린 메시지를 화면에: 그사이 방을 옮겼으면 두고, 옛 대화를 보던 중이면 최신으로 돌아가요 */
  const showSent = (rid, m) => {
    if (rid !== roomIdRef.current) return
    if (hasNewerRef.current) {
      loadLatest(rid)
      return
    }
    stickToBottom.current = true
    setMessages((list) => (list.some((x) => x.id === m.id) ? list.map((x) => (x.id === m.id ? m : x)) : [...list, m]))
  }

  /** 옛 대화를 보다가 아래로: 그다음 메시지를 이어서 */
  const loadNewer = async () => {
    const last = messages.at(-1)
    const gen = roomGen.current
    // 방(세대)마다 따로 봐요. 앞 방에서 받던 중이어도 새 방은 바로 받을 수 있게
    if (!last || newerBusy.current === gen) return
    newerBusy.current = gen
    try {
      const newer = await get(`/api/rooms/${roomId}/messages?afterId=${last.id}&size=${PAGE}`)
      if (roomGen.current !== gen) return
      if (newer.length < PAGE) {
        setHasNewer(false) // 최신까지 다 왔어요
        setNewBelow(0)
        markRead(roomId, newer.at(-1)?.id ?? last.id)
      }
      setMessages((list) => {
        const have = new Set(list.map((m) => m.id))
        return [...list, ...newer.filter((m) => !have.has(m.id))]
      })
    } catch (e) {
      if (roomGen.current === gen) setError(e.message)
    } finally {
      if (newerBusy.current === gen) newerBusy.current = false
    }
  }

  const scrollToBottom = () => {
    if (hasNewerRef.current) {
      loadLatest()
      return
    }
    const el = listRef.current
    if (!el) return
    stickToBottom.current = true
    setNewBelow(0)
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  }

  // 다른 탭에 있는 동안 온 메시지는 이 탭으로 돌아오면 읽음으로 해요
  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState !== 'visible' || !roomIdRef.current || hasNewerRef.current) return
      markRead(roomIdRef.current, messagesRef.current.at(-1)?.id)
    }
    document.addEventListener('visibilitychange', onVisible)
    window.addEventListener('focus', onVisible)
    return () => {
      document.removeEventListener('visibilitychange', onVisible)
      window.removeEventListener('focus', onVisible)
    }
  }, [markRead])

  /** 검색 결과를 누르면: 그 메시지를 가운데에 두고 앞뒤 대화를 불러와 잠깐 노랗게 */
  const AROUND = 40
  const jumpTo = async (m) => {
    const gen = ++roomGen.current
    setError('')
    try {
      const list = await get(`/api/rooms/${roomId}/messages?aroundId=${m.id}&size=${AROUND}`)
      if (roomGen.current !== gen) return
      const at = list.findIndex((x) => x.id === m.id)
      const before = at < 0 ? list.length : at + 1
      setLastSearch(results ? { q: search, results } : lastSearch)
      setResults(null)
      setHasMore(before >= AROUND / 2)
      setHasNewer(list.length - before >= AROUND / 2)
      stickToBottom.current = false
      setAtBottom(false)
      setNewBelow(0)
      scrollToId.current = m.id
      setMessages(list)
      setHighlightId(null)
      requestAnimationFrame(() => setHighlightId(m.id))
    } catch (e) {
      setError(e.message)
    }
  }
  jumpRef.current = jumpTo

  const loadOlder = async () => {
    const first = messages[0]
    const gen = roomGen.current
    if (!first || olderBusy.current === gen) return
    olderBusy.current = gen
    setLoadingOlder(true)
    setError('')
    try {
      const older = await get(`/api/rooms/${roomId}/messages?beforeId=${first.id}&size=${PAGE}`)
      if (roomGen.current !== gen) return // 그사이 다른 방으로 옮겼어요
      const el = listRef.current // 검색 결과를 보는 중이면 목록이 없어요
      if (el) keepScroll.current = el.scrollHeight - el.scrollTop
      setHasMore(older.length === PAGE)
      setMessages((list) => {
        const have = new Set(list.map((m) => m.id))
        return [...older.filter((m) => !have.has(m.id)), ...list]
      })
    } catch (e) {
      if (roomGen.current === gen) setError(e.message)
    } finally {
      if (olderBusy.current === gen) olderBusy.current = null
      if (roomGen.current === gen) setLoadingOlder(false)
    }
  }

  // ---------------------------------------------------------- 동작
  const send = async (body) => {
    const rid = roomId
    const replyTo = replies[rid]
    setError('')
    try {
      showSent(rid, await sendOnce(`room:${rid}`, replyTo ? { ...body, replyToId: replyTo.id } : body,
        (b) => post(`/api/rooms/${rid}/messages`, b)))
      if (replyTo) setReplies((r) => { const n = { ...r }; delete n[rid]; return n })
    } catch (e) {
      setError(e.message)
      throw e
    }
  }

  /**
   * 파일 첨부: 팀 클라우드(폴더 밖)에 올린 뒤, 지금 채팅방에 파일 메시지로 남겨요.
   * fromChat: 내용이 같은 파일이 클라우드에 있으면 또 올리지 않고, 제목만 같으면 '이름 (2)' 로 따로 올려요.
   * 실패하면 이유를 칩에 남기고(저절로 사라지지 않아요) "다시"·"닫기"를 보여 줘요.
   * 클라우드까지 올라갔는데 채팅방에 못 남긴 것(uploaded)은 "다시" 를 눌러도 파일을 또 올리지 않아요.
   */
  const startUpload = (file, targetRoom, key, uploaded = null) => {
    const setOne = (changes) => setUploads((all) => all.map((u) => (u.key === key ? { ...u, ...changes } : u)))
    const fail = (reason, retryable = true) => setOne({ error: reason, progress: 0, abort: null, retryable })
    const problem = uploadProblem(file)
    if (problem) {
      fail(problem, false) // 다시 해도 같아서 "다시" 버튼은 안 보여요
      return
    }
    let step = 'cloud'
    const { promise, abort } = uploaded ? { promise: Promise.resolve(uploaded), abort: null }
      : upload(`/api/teams/${teamId}/files`, file, { fromChat: true }, (p) => setOne({ progress: p }))
    setOne({ progress: uploaded ? 1 : 0, error: '', abort })
    promise
      .then((res) => {
        step = 'chat'
        setOne({ uploaded: res })
        return post(`/api/rooms/${targetRoom}/files`, { fileId: res.file.id, newVersion: !!res.newVersion })
      })
      .then((m) => {
        setUploads((all) => all.filter((u) => u.key !== key))
        showSent(targetRoom, m)
      })
      .catch((e) => {
        if (/취소/.test(e.message ?? '')) return // 내가 취소했어요
        const reason = uploadErrorText(e, step)
        fail(reason)
        setError(`${josa(`'${file.name}'`, '을', '를')} 올리지 못했어요: ${reason}`)
      })
  }

  /** 파일 버튼·붙여넣기·끌어다 놓기 모두: 어떤 파일인지 미리 보여 주고 확인을 받은 뒤 올려요 */
  const attachFiles = async (fileList) => {
    const picked = [...(fileList ?? [])] // 이벤트가 끝나면 목록이 비어서 먼저 옮겨 둬요
    if (!picked.length) return
    if (!roomId) {
      setError('채팅방을 불러온 뒤에 파일을 올릴 수 있어요. 잠시 뒤 다시 해 보세요.')
      return
    }
    const targetRoom = roomId // 확인하는 사이 방을 옮겨도 고른 방에 올려요
    const list = await confirmUpload.ask(picked, { where: room?.name ?? '이 채팅방', note: '팀 클라우드에도 저장돼요' })
    if (!list?.length) return
    setError('')
    for (const file of list) {
      const key = `${Date.now()}-${Math.random().toString(36).slice(2)}`
      setUploads((all) => [...all, { key, file, room: targetRoom, name: file.name, size: file.size, progress: 0, error: '', abort: null }])
      startUpload(file, targetRoom, key)
    }
  }
  const retryUpload = (u) => {
    setError('')
    startUpload(u.file, u.room, u.key, u.uploaded)
  }
  const cancelUpload = (u) => {
    u.abort?.()
    setUploads((all) => all.filter((x) => x.key !== u.key))
  }
  const edit = async (m, content) => {
    try {
      const updated = await patch(`/api/messages/${m.id}`, { content })
      setMessages((list) => list.map((x) => (x.id === m.id ? updated : withQuote(x, updated))))
      changeReplies([updated])
    } catch (e) {
      setError(e.message)
      throw e // 편집창을 열어 둬서 고쳐 쓴 글이 남게
    }
  }

  // ---------------------------------------------------------- 여러 개 고르기 (우클릭 → 선택)
  const flash = (text) => {
    setCopied(text)
    window.setTimeout(() => setCopied(false), 1600)
  }
  const startSelect = (m) => {
    lastPicked.current = m.id
    setSelection(new Set([m.id]))
  }
  const toggleSelect = (m, shift) => {
    // 상태 계산 함수 밖에서 정해요 (React 가 계산을 두 번 돌려도 결과가 같게)
    const anchor = lastPicked.current
    lastPicked.current = m.id
    const ids = messages.filter((x) => !x.deleted && x.refType !== 'REPORT').map((x) => x.id)
    setSelection((cur) => {
      const next = new Set(cur ?? [])
      if (shift && anchor != null) {
        // Shift: 마지막에 누른 것부터 여기까지 모두
        const a = ids.indexOf(anchor)
        const b = ids.indexOf(m.id)
        if (a >= 0 && b >= 0) ids.slice(Math.min(a, b), Math.max(a, b) + 1).forEach((id) => next.add(id))
      } else if (next.has(m.id)) next.delete(m.id)
      else next.add(m.id)
      return next
    })
  }
  const endSelect = () => {
    setSelection(null)
    lastPicked.current = null
  }
  useEffect(() => {
    if (!selection) return undefined
    const onKey = (e) => {
      if (e.key === 'Escape' && !document.querySelector('.modal-backdrop')) endSelect()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [selection])

  const picked = selection ? messages.filter((x) => selection.has(x.id)) : []
  const deletable = picked.filter((x) => !x.deleted && canDeleteMessage(x, me.id, role))

  const copySelected = async () => {
    const lines = picked.map((x) => {
      const body = x.type === 'FILE' ? `[파일] ${x.file?.name ?? x.content ?? ''}`
        : x.type === 'VOTE' ? `[투표] ${x.vote?.title ?? x.content ?? ''}` : (x.content ?? '')
      return `[${formatDay(x.createdAt)} ${formatTime(x.createdAt)}] ${x.sender?.name ?? '알림'}: ${body}`
    })
    try {
      await navigator.clipboard.writeText(lines.join('\n'))
      flash(`${picked.length}개를 복사했어요`)
    } catch {
      setError('복사하지 못했어요. 브라우저의 클립보드 권한을 확인해 주세요.')
    }
  }

  const deleteSelected = async () => {
    if (!deletable.length) return
    const others = deletable.filter((x) => String(x.sender?.id) !== String(me.id)).length
    const skipped = picked.length - deletable.length
    const ok = await dialog.confirm({
      title: `메시지 ${deletable.length}개를 지울까요?`,
      description: [
        others ? `남의 메시지 ${others}개는 지운 자리에 "${role === 'LEADER' ? leaderText('팀장이', travel) : '관리자가'} 지운 메시지예요"라고 남아요.` : null,
        skipped ? `지울 권한이 없는 ${skipped}개는 그대로 둬요.` : null,
        '지운 메시지는 되돌릴 수 없어요.',
      ].filter(Boolean).join(' '),
      confirmText: `${deletable.length}개 삭제`,
      danger: true,
    })
    if (!ok) return
    const gen = roomGen.current
    setSelBusy(true)
    setError('')
    const done = new Set()
    let failed = 0
    // 한꺼번에 너무 많이 보내지 않게 4개씩
    for (let i = 0; i < deletable.length; i += 4) {
      if (roomGen.current !== gen) break // 다른 방으로 옮겼으면 남은 것은 지우지 않아요
      const chunk = deletable.slice(i, i + 4)
      const res = await Promise.allSettled(chunk.map((x) => del(`/api/messages/${x.id}`)))
      res.forEach((r, j) => {
        if (r.status === 'fulfilled') done.add(chunk[j].id)
        else failed += 1
      })
    }
    // 옮긴 방의 선택·오류 표시는 건드리지 않아요
    if (roomGen.current !== gen) {
      setSelBusy(false)
      return
    }
    showDeleted(done, (x) => (String(x.sender?.id) === String(me.id) ? null : role))
    setSelBusy(false)
    if (failed) setError(`${failed}개는 삭제하지 못했어요. 다시 해 보세요.`)
    else flash(`${done.size}개를 삭제했어요`)
    endSelect()
  }

  // ---------------------------------------------------------- 채팅방 우클릭 메뉴 (열기 · 읽음 · 멤버 · 나가기 · 지우기)
  const roomItems = (r) => {
    const out = []
    if (r.id !== roomId) out.push({ key: 'open', label: '이 방 열기', icon: 'chat', onSelect: () => setRoomId(r.id) })
    if (r.unreadCount > 0 && r.lastMessageId) {
      out.push({ key: 'read', label: '읽음으로 표시', icon: 'check', onSelect: () => markRead(r.id, r.lastMessageId) })
    }
    // 이름 바꾸기: 방을 만든 사람·팀장·관리자 (서버가 canRename 으로 알려 줘요)
    if (r.canRename) {
      out.push({ key: 'rename', label: '이름 바꾸기', icon: 'edit', onSelect: () => renameRoom(r) })
    }
    out.push({
      key: 'members',
      label: r.canManageMembers ? '멤버 관리' : '참여 멤버 보기',
      icon: 'users',
      onSelect: () => setMembersRoomId(r.id),
    })
    if (r.privateRoom && r.memberCount > 1) {
      out.push({ key: 'leave', label: '채팅방 나가기', icon: 'leave', danger: true, onSelect: () => leaveRoom(r) })
    }
    if (r.canDelete) out.push({ key: 'delete', label: '채팅방 삭제', icon: 'trash', danger: true, onSelect: () => deleteRoom(r) })
    return out
  }

  const remove = async (m) => {
    const mine = String(m.sender?.id) === String(me.id)
    const ok = await dialog.confirm(mine
      ? { title: '이 메시지를 삭제할까요?', description: '삭제한 메시지는 되돌릴 수 없어요.', confirmText: '삭제', danger: true }
      : {
          title: `${m.sender?.name ?? '알림'} 메시지를 지울까요?`,
          description: `지운 자리에 "${role === 'LEADER' ? leaderText('팀장이', travel) : '관리자가'} 지운 메시지예요"라고 남고, 되돌릴 수 없어요.`,
          confirmText: '삭제',
          danger: true,
        })
    if (!ok) return
    try {
      await del(`/api/messages/${m.id}`)
      showDeleted(new Set([m.id]), () => (mine ? null : role))
    } catch (e) {
      setError(e.message)
    }
  }

  /** 나에게서만 삭제: 내 화면(이 브라우저)에서만 숨기고 다른 사람에게는 그대로 보여요 */
  const hideForMe = async (m) => {
    const ok = await dialog.confirm({
      title: '나에게서 삭제할까요?',
      description: '내 화면에서만 사라지고, 다른 사람에게는 그대로 보여요.',
      confirmText: '삭제',
      danger: true,
    })
    if (!ok) return
    setHiddenIds((prev) => {
      const next = new Set(prev)
      next.add(m.id)
      saveHidden(me?.id, next)
      return next
    })
  }
  const startReply = (m) => {
    setReplies((r) => ({ ...r, [roomId]: m }))
    requestAnimationFrame(() => document.getElementById('chat-input')?.focus())
  }
  /** 답장 위의 원래 메시지를 누르면: 화면에 있으면 그리로, 없으면 그 근처 대화를 불러와요 */
  const showOriginal = (id) => {
    const el = document.getElementById(`msg-${id}`)
    if (el) {
      el.scrollIntoView({ block: 'center', behavior: 'smooth' })
      setHighlightId(null)
      requestAnimationFrame(() => setHighlightId(id))
      return
    }
    jumpTo({ id })
  }

  // 채팅 메시지 → 공지로 올리기 (팀장·관리자): 첫 줄을 제목으로, 글 전체를 내용으로
  const makeNotice = (m) => {
    const text = (m.content ?? '').trim()
    const first = text.split('\n')[0]
    notices.compose({ title: first.length > 40 ? `${first.slice(0, 40)}…` : first, body: text, sourceMessageId: m.id })
  }

  const voteUpdated = (messageId, vote) =>
    setMessages((list) => list.map((x) => (x.id === messageId ? { ...x, vote } : x)))

  const leaveRoom = async (r) => {
    const ok = await dialog.confirm({
      title: `'${r.name}' 채팅방에서 나갈까요?`,
      description: '나가면 이 방의 대화를 볼 수 없고, 다시 들어오려면 방 멤버가 초대해 줘야 해요.',
      confirmText: '나가기',
      danger: true,
    })
    if (!ok) return
    try {
      await del(`/api/rooms/${r.id}/members/me`)
      dropRoom(r.id)
    } catch (e) {
      setError(e.message)
    }
  }

  const renameRoom = async (r) => {
    const name = await dialog.ask({ title: '채팅방 이름 바꾸기', label: '채팅방 이름', defaultValue: r.name, maxLength: 100, confirmText: '바꾸기' })
    if (!name) return
    try {
      await patch(`/api/rooms/${r.id}`, { name })
      setRooms((list) => list.map((x) => (x.id === r.id ? { ...x, name } : x)))
    } catch (e) {
      setError(e.message)
    }
  }

  const deleteRoom = async (r) => {
    if (!(await dialog.confirm({ title: `'${r.name}' 채팅방을 삭제할까요?`, description: '방의 메시지와 투표도 모두 지워지고 되돌릴 수 없어요.', confirmText: '삭제', danger: true }))) return
    try {
      await del(`/api/rooms/${r.id}`)
      dropRoom(r.id)
    } catch (e) {
      setError(e.message)
    }
    loadAbandoned().catch(() => {})
  }

  const runSearch = async (e) => {
    e.preventDefault()
    if (!search.trim()) { setResults(null); return }
    const rid = roomId
    try {
      const found = await get(`/api/rooms/${rid}/messages/search?q=${encodeURIComponent(search.trim())}`)
      if (rid === roomIdRef.current) setResults(found) // 그사이 방을 옮겼으면 버려요
    } catch (err) {
      setError(err.message)
    }
  }

  // ---------------------------------------------------------- 화면
  // 카카오톡처럼 메시지마다 아직 안 읽은 사람 (보낸 사람과 지금 보고 있는 나는 빼요)
  const others = members.filter((u) => String(u.id) !== String(me.id))
  const unreadBy = (m) => (readsRoom === roomId && loadedRoom === roomId
    ? others.filter((u) => String(u.id) !== String(m.sender?.id) && !(reads[u.id] >= m.id)) : [])
  const shown = hiddenIds.size ? messages.filter((m) => !hiddenIds.has(m.id)) : messages

  return (
    <div className="chat">
      {dialog.node}
      {confirmUpload.node}
      {libraryOpen && room && (
        <ChatLibrary key={room.id} teamId={teamId} room={room} onClose={() => setLibraryOpen(false)} onOpenFile={setViewFile}
          onShowInCloud={onOpenFile ? () => onOpenFile() : undefined}
          onJump={(rid, mid) => {
            setLibraryOpen(false)
            setSearchParams((sp) => {
              const next = new URLSearchParams(sp)
              next.set('room', rid)
              next.set('message', mid)
              return next
            }, { replace: true })
          }} />
      )}
      {viewFile && (
        <FilePreview fileId={viewFile.id} aiEnabled={fileAi} onClose={() => setViewFile(null)}
          onShowInCloud={onOpenFile ? () => onOpenFile(viewFile) : undefined}
          onTag={onOpenFile ? () => onOpenFile(viewFile) : undefined} />
      )}
      <nav className="chat-rail" aria-label="채팅방">
        <strong className="room-directory">채팅방 <span>{rooms.length}</span></strong>
        {rooms.map((r, i) => {
          const on = r.id === roomId
          return (
            <div key={r.id} className="chat-rail-item">
              <button type="button" className={`chat-rail-btn${on ? ' on' : ''}${roomMenu?.room.id === r.id ? ' is-menu' : ''}`}
                aria-current={on ? 'page' : undefined} aria-haspopup="menu"
                title={`${r.name}${r.privateRoom ? ` · 지정 멤버 ${r.memberCount}명` : ''} (우클릭: 메뉴)`} onClick={() => setRoomId(r.id)}
                onContextMenu={(e) => {
                  e.preventDefault()
                  if (!roomItems(r).length) return
                  const rect = e.currentTarget.getBoundingClientRect()
                  setRoomMenu({ room: r, x: e.clientX || rect.right, y: e.clientY || rect.top })
                }}>
                <span className="chat-rail-circle">
                  {i === 0 ? <Icon name="chat" size={19} /> : <span className="chat-rail-initial">{roomInitial(r.name)}</span>}
                  {r.privateRoom && (
                    <span className="chat-rail-lock" aria-hidden="true">
                      <Icon name="lock" size={10} filled />
                    </span>
                  )}
                  {!on && r.mentionCount > 0 && <span className="chat-rail-badge is-mention num" title="나를 부른 메시지">@{r.mentionCount}</span>}
                  {!on && !r.mentionCount && r.unreadCount > 0 && <span className="chat-rail-badge num">{r.unreadCount > 99 ? '99+' : r.unreadCount}</span>}
                </span>
                <span className="chat-rail-label">{r.name}</span>
              </button>
            </div>
          )
        })}
        <button type="button" className="chat-rail-btn is-add" onClick={() => setCreateOpen(true)} title="새 채팅방 만들기">
          <span className="chat-rail-circle"><Icon name="plus" size={18} /></span>
          <span className="chat-rail-label">방 추가</span>
        </button>
        {canCleanup && abandoned.length > 0 && (
          <button type="button" className="chat-rail-btn is-add" onClick={() => setCleanupOpen(true)}
            title={`참여자가 없는 채팅방 ${abandoned.length}개`}>
            <span className="chat-rail-circle"><Icon name="trash" size={18} /></span>
            <span className="chat-rail-label">빈 방 정리</span>
          </button>
        )}
      </nav>

      <section className={`chat-main${dropping ? ' is-dropping' : ''}`} aria-label={room ? `${room.name} 채팅` : '채팅'}
        onDragOver={(e) => { if (roomId && e.dataTransfer.types?.includes('Files')) { e.preventDefault(); setDropping(true) } }}
        onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setDropping(false) }}
        onDrop={(e) => { if (!e.dataTransfer.files?.length) return; e.preventDefault(); setDropping(false); attachFiles(e.dataTransfer.files) }}>
        {dropping && (
          <div className="chat-drop" aria-hidden="true">
            <span className="chat-drop-icon"><Icon name="upload" size={26} /></span>
            <b>여기에 놓으면 {room?.name ?? '이 채팅방'}에 올려요</b>
            <small>팀 클라우드에도 함께 저장돼요</small>
          </div>
        )}
        <header className="panel-head">
          <div className="chat-head-main">
            <div className="chat-head-title">
              <h1>{room?.name ?? (roomsLoaded ? '채팅' : <span className="chat-title-skeleton" aria-label="불러오는 중" />)}</h1>
              {room?.privateRoom && (
                <span className="chat-private-tag" title="지정한 멤버만 참여하는 방이에요">
                  <Icon name="lock" size={11} /> 지정 멤버
                </span>
              )}
            </div>
            <div className="chat-head-meta muted">
              <span className="chat-head-status">
                <span className="status-dot" style={{ background: status === 'connected' ? 'var(--good)' : 'var(--warn)' }} />
                <span className="chat-head-status-text">{status === 'connected' ? '실시간 연결됨' : '연결 중…'}</span>
              </span>
              <span className="chat-head-sep" aria-hidden="true" style={loadingRoom ? { visibility: 'hidden' } : undefined}>·</span>
              <button
                type="button"
                style={loadingRoom ? { visibility: 'hidden' } : undefined}
                className="chat-members-btn"
                disabled={!room}
                onClick={() => room && setMembersRoomId(room.id)}
                title={room?.canManageMembers ? '참여 멤버 보기·관리' : '참여 멤버 보기'}
              >
                <Icon name="users" size={13} />
                <span>{room?.privateRoom ? '참여 멤버' : '팀원'} <span className="num">{members.length}</span>명</span>
                {room?.canManageMembers && <span className="chat-members-manage">관리</span>}
              </button>
            </div>
          </div>
          {notices.button}
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => setLibraryOpen(true)} disabled={!room}
            title="이 방에 올라온 사진·동영상, 파일, 링크를 모아 봐요">
            <Icon name="grid" size={14} /> <span className="chat-head-label">모아보기</span>
          </button>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => setAiOpen(true)} disabled={!roomId}
            title="지난 요약 이후 대화를 AI 가 정리하고 할 일을 찾아 줘요">
            <Icon name="checklist" size={14} /> <span className="chat-head-label">AI 요약</span>
          </button>
          <form className="chat-search" role="search" onSubmit={runSearch}>
            <Icon name="search" size={15} />
            <label htmlFor="chat-search" className="sr-only">메시지 검색</label>
            <input id="chat-search" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="이 방에서 검색" />
            {results && <button type="button" className="icon-btn" aria-label="검색 닫기" onClick={() => { setResults(null); setSearch('') }}><Icon name="close" size={14} /></button>}
          </form>
        </header>
        <ChatNotifyBanner />

        {notices.bar}
        {error && <p className="error-banner" style={{ margin: '10px 20px 0' }} role="alert">{error}</p>}

        {results ? (
          <div className="chat-results">
            <p className="muted">'{search}' 검색 결과 {results.length}개{results.length > 0 && ' · 누르면 그 대화로 가요'}</p>
            {results.map((m) => (
              <button key={m.id} type="button" className="result-item" onClick={() => jumpTo(m)}
                aria-label={`${m.sender?.name ?? '알림'} ${formatDay(m.createdAt)} ${formatTime(m.createdAt)} 메시지로 가기`}>
                <span className="result-head">
                  <b>{m.sender?.name ?? '알림'}</b> <time className="muted">{formatDay(m.createdAt)} {formatTime(m.createdAt)}</time>
                  <Icon name="arrowRight" size={14} className="result-go" />
                </span>
                <span className="result-text">{markTerm(m.content ?? '', search)}</span>
              </button>
            ))}
          </div>
        ) : (
          <div className="chat-list-wrap">
          {lastSearch && (
            <div className="chat-back-bar">
              <button type="button" className="link-button small" onClick={() => { setSearch(lastSearch.q); setResults(lastSearch.results) }}>
                <Icon name="chevronLeft" size={14} /> '{lastSearch.q}' 검색 결과 {lastSearch.results.length}개로 돌아가기
              </button>
              <button type="button" className="icon-btn" aria-label="검색 결과 닫기" onClick={() => setLastSearch(null)}>
                <Icon name="close" size={13} />
              </button>
            </div>
          )}
          <div className="chat-list" ref={listRef} onScroll={onScroll} aria-live="polite">
            {hasMore && (
              <button type="button" className="btn btn-ghost load-older" onClick={loadOlder} disabled={loadingOlder}>
                {loadingOlder ? '불러오는 중…' : '이전 메시지 더 보기'}
              </button>
            )}
            {loadingRoom
              ? <MessageSkeleton />
              : !shown.length && <p className="empty">아직 메시지가 없어요. 첫 메시지를 보내 보세요.</p>}
            {shown.map((m, i) => {
              const prev = shown[i - 1]
              const newDay = !prev || !sameDay(prev.createdAt, m.createdAt)
              const compact = follows(prev, m)
              // 시간은 이어 보낸 묶음의 마지막 메시지에만 (나머지는 마우스를 올리면 보여요)
              const last = !follows(m, shown[i + 1])
              return (
                <div key={m.id}>
                  {newDay && <div className="day-sep"><span>{formatDay(m.createdAt)}</span></div>}
                  <MessageItem message={m} meId={me.id} myRole={role} travel={travel} compact={compact} last={last}
                    unread={unreadBy(m)} highlight={m.id === highlightId}
                    selecting={!!selection} selected={!!selection?.has(m.id)} onSelectStart={startSelect} onToggleSelect={toggleSelect}
                    onEdit={edit} onDelete={remove} onHide={hideForMe} onReply={selection ? undefined : startReply} onShowOriginal={showOriginal} onMakeNotice={makeNotice} onVoteUpdated={voteUpdated} onOpenFile={setViewFile} onShowInCloud={onOpenFile}
                    onCopied={() => flash('복사했어요')} />
                </div>
              )
            })}
            {!hasNewer && <TypingIndicator userIds={typers} members={members} />}
          </div>
          {(!atBottom || hasNewer || newBelow > 0) && (
            <button type="button" className={`chat-jump${newBelow > 0 ? ' has-new' : ''}`} onClick={scrollToBottom}>
              <Icon name="chevronDown" size={15} />
              {newBelow > 0 ? `새 메시지 ${newBelow}개` : hasNewer ? '최신 메시지로' : '맨 아래로'}
            </button>
          )}
          {copied && <div className="chat-toast" role="status">{copied}</div>}
          </div>
        )}

        {selection ? (
          <div className="chat-select-bar" role="toolbar" aria-label="선택한 메시지">
            <span className="chat-select-count"><b className="num">{picked.length}</b>개 선택</span>
            <span className="muted small chat-select-hint">메시지를 눌러 더 선택 · Shift 로 사이 모두 · Esc 로 끝내기</span>
            <button type="button" className="btn btn-secondary btn-sm" onClick={copySelected} disabled={!picked.length || selBusy}>
              <Icon name="copy" size={14} /> 복사
            </button>
            <button type="button" className="btn btn-danger btn-sm" onClick={deleteSelected} disabled={!deletable.length || selBusy}
              title={picked.length && !deletable.length ? '선택한 메시지 중 삭제할 수 있는 게 없어요' : undefined}>
              <Icon name="trash" size={14} /> {selBusy ? '삭제하는 중…' : deletable.length && deletable.length !== picked.length ? `${deletable.length}개 삭제` : '삭제'}
            </button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={endSelect} disabled={selBusy}>취소</button>
          </div>
        ) : (
          <Composer roomId={roomId} drafts={drafts} setDrafts={setDrafts} members={members} meId={me.id} disabled={!roomId} roomName={room?.name} privateRoom={!!room?.privateRoom} mention={mention}
            onSend={send} onCreateVote={() => setVoteOpen(true)}
            replyTo={replies[roomId] ?? null} onCancelReply={() => setReplies((r) => { const n = { ...r }; delete n[roomId]; return n })}
            uploads={uploads.filter((u) => u.room === roomId)} onAttach={attachFiles} onCancelUpload={cancelUpload} onRetryUpload={retryUpload} />
        )}
        {roomMenu && (
          <ContextMenu x={roomMenu.x} y={roomMenu.y} label={`${roomMenu.room.name} 채팅방 메뉴`}
            items={roomItems(roomMenu.room)} onClose={() => setRoomMenu(null)} />
        )}
      </section>

      {notices.dialog}

      {aiOpen && roomId && (
        <AiSummaryDialog teamId={teamId} roomId={roomId} roomName={room?.name} meName={me.name}
          onClose={() => setAiOpen(false)} />
      )}

      {voteOpen && (
        <CreateVoteDialog roomId={roomId} travel={travel} onClose={() => setVoteOpen(false)}
          onCreated={(m) => showSent(roomId, m)} />
      )}

      {createOpen && (
        <CreateRoomDialog
          teamId={teamId}
          travel={travel}
          me={me}
          onClose={() => setCreateOpen(false)}
          onCreated={async (r) => {
            await loadRooms()
            setRoomId(r.id)
          }}
        />
      )}

      {cleanupOpen && (
        <Modal title="빈 방 정리" width={440} onClose={() => setCleanupOpen(false)}
          footer={<button type="button" className="btn btn-secondary" onClick={() => setCleanupOpen(false)}>닫기</button>}>
          <div className="room-form">
            <p className="muted small">참여자가 모두 나간 지정 멤버 방이에요. 대화 내용은 볼 수 없고 지울 수만 있어요.</p>
            {error && <p className="error-banner" role="alert">{error}</p>}
            {abandoned.length === 0 ? <p className="muted small">정리할 방이 없어요.</p> : (
              <ul className="room-member-list is-readonly">
                {abandoned.map((r) => (
                  <li key={r.id} className="room-member-row is-readonly">
                    <span className="room-member-name">{r.name}</span>
                    <button type="button" className="btn btn-danger" onClick={() => deleteRoom(r)}
                      aria-label={`${r.name} 채팅방 삭제`}>삭제</button>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </Modal>
      )}

      {membersRoom && (
        <RoomMembersDialog
          room={membersRoom}
          teamId={teamId}
          travel={travel}
          me={me}
          initialMembers={membersRoom.id === roomId ? members : null}
          onClose={() => setMembersRoomId(null)}
          onUpdated={async (rid, updated) => {
            if (rid === roomId) setMembers(updated)
            await loadRooms()
          }}
          onRequestLeave={(r) => {
            setMembersRoomId(null)
            leaveRoom(r)
          }}
        />
      )}
    </div>
  )
}

/** next 가 prev 에 이어 보낸 메시지인지: 같은 날, 같은 사람, 5분 안 (이름·시간을 한 번만 보여 줘요) */
function follows(prev, next) {
  return !!prev && !!next && sameDay(prev.createdAt, next.createdAt)
    && ['TEXT', 'FILE'].includes(prev.type) && ['TEXT', 'FILE'].includes(next.type) && !prev.deleted
    && prev.sender?.id === next.sender?.id && new Date(next.createdAt) - new Date(prev.createdAt) < 5 * 60 * 1000
}

const MAX_UPLOAD = 2 * 1024 * 1024 * 1024 // 서버 한도 2GB

/** 올리기 전에 막을 것: 폴더(크기 0·종류 없음), 빈 파일, 너무 큰 파일 */
function uploadProblem(file) {
  if (file.size === 0 && !file.type) return '폴더는 올릴 수 없어요. 파일을 골라 주세요'
  if (file.size === 0) return '빈 파일이에요'
  if (file.size > MAX_UPLOAD) return '파일이 너무 커요 (최대 2GB)'
  return null
}

/** 실패 이유를 사람이 알 수 있게 */
function uploadErrorText(e, step) {
  const status = e?.status
  if (status === 413) return '파일이 너무 커요 (최대 2GB)'
  if (status === 401) return '로그인 시간이 지났어요. 다시 로그인해 주세요'
  if (status === 403) return '이 팀에 올릴 권한이 없어요'
  if (status === 404 && step === 'chat') return '채팅방이 없어졌어요 (파일은 팀 클라우드에 있어요)'
  if (/네트워크/.test(e?.message ?? '')) return '네트워크가 끊겼어요. 연결을 확인하고 다시 해 보세요'
  const base = e?.message || '올리지 못했어요'
  return step === 'chat' ? `${base} (파일은 팀 클라우드에 올라갔어요)` : base
}

/** 팀마다 마지막에 보던 채팅방 (이 기기, 계정마다 따로) */
const lastRoomKey = (meId, teamId) => `orbit.chat.lastRoom.${meId}.${teamId}`
function loadLastRoom(meId, teamId) {
  try { return Number(localStorage.getItem(lastRoomKey(meId, teamId))) || null } catch { return null }
}

/** 검색어를 노랗게 (대소문자 상관없이) */
function markTerm(text, term) {
  const t = term.trim()
  if (!t) return text
  const lower = text.toLowerCase()
  const needle = t.toLowerCase()
  const out = []
  let from = 0
  let at = lower.indexOf(needle)
  while (at >= 0 && out.length < 40) {
    out.push(text.slice(from, at), <mark key={at}>{text.slice(at, at + t.length)}</mark>)
    from = at + t.length
    at = lower.indexOf(needle, from)
  }
  out.push(text.slice(from))
  return out
}

/** 채팅방 글자: 이름 첫 글자 (영문은 대문자) */
function roomInitial(name) {
  const ch = [...(name ?? '').trim()][0] ?? '?'
  return ch.toUpperCase()
}
