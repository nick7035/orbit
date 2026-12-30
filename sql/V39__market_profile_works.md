# V39 마켓: 직접 등록 작업물

"나를 어필하기"에서 Orbit 밖에서 한 작업(노션·드라이브·GitHub 링크, PDF·이미지 파일)도 보여 주려고 더했어요.

| 테이블 | 하는 일 |
| --- | --- |
| `profile_works` | 작업물 한 건 (제목, 소개, 분야, 공개 여부, 순서) |
| `profile_work_links` | 작업물 링크. `kind` 는 주소를 보고 서버가 정해요 (NOTION / DRIVE / GITHUB / FIGMA / YOUTUBE / OTHER) |
| `profile_work_files` | 작업물 파일. 이미지·PDF 는 바로 보기, 나머지는 내려받기. 첫 이미지가 카드 표지 |

- `portfolios`(Orbit 팀 프로젝트)는 화면에서 **"✓ 인증"**, `profile_works` 는 **"직접 등록"** 으로 나눠 보여 줘요.
  직접 등록 작업물은 인증 지표(`market_profile_stats`)에 세지 않아요.
- 파일은 팀 클라우드와 같은 저장소(`StorageService`)에 저장해요.
- 번호가 V35 → V36 → V39 로 바뀌었어요 (develop 에 V35 채팅 삭제 알림, V36 할 일 타임라인, V37 마감 지남 알림, V38 이메일 인증이 먼저 생겨서). 예전 번호로 켠 개인 DB 는 새로 만들어 주세요.
