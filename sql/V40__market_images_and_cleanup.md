# V40 마켓: 사진 올리기 · 목록 정리

| 바뀐 것 | 하는 일 |
| --- | --- |
| `market_images` (새 테이블) | 마켓에 올린 사진. 주소는 `/api/market/images/{token}` 이고 로그인 없이 보여요 (마켓에 공개하는 사진이라서). PNG·JPG·GIF·WEBP 만, 5MB 까지 |
| `market_profiles.avatar_url` | 프로필 사진 |
| `client_requests.cover_url` | 의뢰 대표 사진 (없으면 분야 색 표지) |
| `market_thread_hidden` | 메시지 "대화방 삭제" = 내 목록에서만 숨기기. 상대에게는 그대로 보이고, 숨긴 뒤 새 메시지가 오면 다시 보여요 |
| `market_contract_hidden` | 내 외주에서 취소된 외주 "삭제" = 내 목록에서만 숨기기. 상대의 기록·인증 지표는 그대로 |

- 사진 주소 칸에는 우리 서버 주소(`/api/market/images/…`)만 넣을 수 있어요. 다른 사이트 사진 주소는 막아요 (방문자 추적 방지).
- 의뢰 삭제: 진행 중인 외주가 있으면 못 지워요. 보통은 실제로 지우고, 취소된 외주가 가리키는 의뢰만 `client_requests.deleted_at` 으로 숨겨요 (외주 기록이 의뢰를 꼭 가리켜야 해서).
- 번호: 처음엔 V37 이었는데 develop 에 V36~V38 이 먼저 생겨서 V40 으로 옮겼어요 (작업물은 V39).
