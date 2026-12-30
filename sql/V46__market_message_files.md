# V46 마켓: 대화방에서 사진·영상 보내기

| 바뀐 것 | 하는 일 |
| --- | --- |
| `market_messages.file_key` | 붙인 사진·영상의 저장 위치 (없으면 글만 있는 메시지) |
| `market_messages.file_name` · `file_mime` · `file_size` | 원래 이름 · 종류 · 크기 |
| `market_messages.file_kind` | `IMAGE`(사진) / `VIDEO`(영상) |

- 메시지 하나에 파일 하나. 사진은 PNG·JPG·GIF·WEBP 10MB, 영상은 MP4·WEBM·MOV 50MB 까지. 종류는 파일 이름이 아니라 앞부분(매직 넘버)으로 확인해요.
- 사진·영상만 보내면 `body` 는 빈 글이에요. 대화방 목록의 마지막 메시지에는 "📷 사진" / "🎬 영상" 으로 보여요.
- 보기 주소는 서명한 주소(`/api/market/message-files/{메시지 id}?token=…`, 6시간)라서 대화방 참여자 화면에서만 열려요.
- 번호: 처음엔 V44 였는데 다른 마켓 브랜치(market-ai·studio·team)가 V44·V45 를 먼저 써서 V46 으로 옮겼어요.
