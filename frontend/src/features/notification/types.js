/** 알림 종류마다의 아이콘(Icon.jsx)과 이름. PC 의 종과 휴대폰 알림 목록이 같이 써요 */
export const TYPE = {
  MENTION: { icon: 'at', label: '멘션' },
  TASK: { icon: 'check', label: '할 일' },
  DEADLINE: { icon: 'clock', label: '마감' },
  COMMIT: { icon: 'commit', label: '커밋' },
  FILE: { icon: 'file', label: '파일' },
  MEETING: { icon: 'video', label: '회의' },
  TEAM: { icon: 'users', label: '팀' },
  VOTE: { icon: 'vote', label: '투표' },
  MARKET: { icon: 'flag', label: '외주' },
  MARKET_REQUEST: { icon: 'search', label: '새 의뢰' },
  MARKET_QUOTE: { icon: 'file', label: '견적' },
  MARKET_DEVLOG: { icon: 'clock', label: '진행 상황' },
}
