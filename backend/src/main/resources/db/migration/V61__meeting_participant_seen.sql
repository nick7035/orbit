-- ⑦ 회의실: 회의 화면이 살아 있는지 확인
-- 회의 화면이 보낸 신호를 받은 마지막 시각이에요. 오래 끊긴 사람을 어느 서버든 내보낼 수 있어요.
-- Flyway 를 끈 공용 DB 에서 손으로 실행해도 되게, 여러 번 실행해도 괜찮아요.

alter table meeting_participants add column if not exists last_seen_at timestamptz;

comment on column meeting_participants.last_seen_at is '회의 화면의 신호를 마지막으로 받은 시각. 비어 있으면 신호를 받은 적이 없어요';
