/**
 * 처음 이용자 튜토리얼에 나오는 설명 (MarketTour.jsx). 위 탭 → 맡길래요 메뉴 → 일할래요 메뉴 순서예요.
 *   part   지금 어디를 설명하는지 (TOUR_PARTS)
 *   target 비출 곳 = 화면의 data-tour 이름 (layout.jsx 메뉴의 tour). 여러 개를 배열로 주면 한 번에 묶어 비춰요. 없으면 가운데에 카드만 보여요
 *   side   설명하는 동안 왼쪽에 보여 줄 메뉴: client 맡길래요 / worker 일할래요
 */
export const TOUR_PARTS = [
  { key: 'find', label: '찾기' },
  { key: 'client', label: '맡길래요' },
  { key: 'worker', label: '일할래요' },
]

export const TOUR_STEPS = [
  { part: 'find', icon: 'sparkles', title: '오르빗 마켓에 오신 걸 환영해요', text: '일을 맡기는 곳이자, 일을 받는 곳이에요. 위쪽 메뉴부터 짚어 드릴게요.' },
  { part: 'find', target: ['services', 'profiles', 's-requests'], title: '서비스 · 전문가 · 일거리 찾기', text: '맡길 때는 가격이 정해진 서비스를 고르거나, 작업 기록과 리뷰를 보고 전문가를 골라요. 일을 받고 싶으면 일거리 찾기에서 의뢰를 보고 견적을 보내요.' },

  { part: 'client', side: 'client', icon: 'grid', title: '이제 맡길래요를 볼까요?', text: '일을 맡기고 싶을 때 쓰는 메뉴예요.' },
  { part: 'client', side: 'client', target: 'new-request', title: '일 맡기기', text: '몇 가지 질문에 답하면 의뢰 글을 정리해 드려요. 올려 두면 전문가들이 견적을 보내요.' },
  { part: 'client', side: 'client', target: ['my-requests', 'mine'], title: '내가 올린 일 · 맡긴 일', text: '내가 올린 일에서 도착한 견적을 비교하고 전문가를 골라요. 고르고 나면 맡긴 일로 옮겨져서, 단계마다 어디까지 됐는지 볼 수 있어요.' },
  { part: 'client', side: 'client', target: 'messages', title: '채팅', text: '전문가와 나눈 대화예요. 안 읽은 메시지가 있으면 점이 붙어요.' },
  { part: 'client', side: 'client', target: 'inquiries', title: '문의 사항', text: '궁금하거나 불편한 점을 관리자에게 물어봐요.' },
  { part: 'client', side: 'client', target: 'my-profile', title: '내 프로필', text: '일을 맡길 때 전문가에게 보이는 내 사진과 이름을 바꿔요.' },

  { part: 'worker', side: 'worker', target: 'studio', title: '이번에는 일할래요예요', text: '일을 받고 싶을 때는 여기를 눌러요. 언제든 자유롭게 바꿀 수 있어요.' },
  { part: 'worker', side: 'worker', target: ['s-inbox', 's-working'], title: '일이 들어왔어요 · 진행 중인 일들', text: '나에게 온 의뢰와 주문은 "일이 들어왔어요"에 모여요. 일이 시작되면 진행 중인 일들에서 단계마다 작업물을 보내고 의뢰인의 확인을 받아요.' },
  { part: 'worker', side: 'worker', target: 's-earnings', title: '번 돈', text: '의뢰인이 단계를 확정하면 그만큼 쌓이고, 내 계좌로 출금할 수 있어요.' },
  { part: 'worker', side: 'worker', target: ['s-products', 's-portfolio', 's-profile'], title: '내 가게', text: '의뢰인에게 나를 보여 주는 곳이에요. 가격을 정한 서비스를 올리고, 자신 있는 작업을 포트폴리오에 담고, 프로필에 소개와 기술을 적어 두세요.' },
  { part: 'worker', icon: 'checkCircle', finish: true, title: '준비 끝!', text: '이제 편하게 둘러보세요. 내 프로필을 누르면 "튜토리얼 다시 보기"로 언제든 다시 볼 수 있어요.' },
]
