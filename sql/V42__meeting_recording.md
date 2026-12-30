# V42 회의 녹음

회의 녹음 켜짐·꺼짐(`meeting_recording_sessions`)과, V8 에 만들어 둔 `meeting_recordings` 에 말한 사람·변환 상태·변환한 글 칸을 더해요. 기존 칸과 행은 그대로예요.

- **실행하기 전**에도 서버는 켜져요. 녹음 버튼만 보이지 않아요.
- **실행하면** 1분 안에 켜져요 (재시작하지 않아도 돼요).
- 음성 파일은 변환에 성공하면 바로, 실패하면 7일 뒤에 지워요 (`audio_deleted_at`).

## SQL

`backend/src/main/resources/db/migration/V42__meeting_recording.sql` 을 그대로 실행해요. 여러 번 실행해도 괜찮아요.
