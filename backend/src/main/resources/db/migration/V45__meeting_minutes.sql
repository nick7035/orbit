-- ⑦ 회의실: AI 회의록 자동 작성 (비동기 대기열 + 플랜별 시간 제한)
-- V8 에서 만든 meeting_minutes 에 상태·요청자·오류·잘림 여부·적용 시간 제한 칸을 더해요.
-- Flyway 를 끈 공용 DB 에서 손으로 실행해도 되게, 여러 번 실행해도 괜찮아요.

alter table meeting_minutes
    add column if not exists status        varchar(20) not null default 'DONE',
    add column if not exists requested_by  bigint references users (id) on delete set null,
    add column if not exists attempts      int         not null default 0,
    add column if not exists error         varchar(300),
    add column if not exists claimed_at    timestamptz,
    add column if not exists truncated     boolean     not null default false,
    add column if not exists limit_minutes int,
    add column if not exists updated_at    timestamptz not null default now();

alter table meeting_minutes drop constraint if exists meeting_minutes_status_check;
alter table meeting_minutes add constraint meeting_minutes_status_check
    check (status in ('PENDING', 'RUNNING', 'DONE', 'FAILED'));

create index if not exists idx_meeting_minutes_status
    on meeting_minutes (status, claimed_at)
    where status in ('PENDING', 'RUNNING');

comment on table meeting_minutes is '회의 AI 회의록 (회의당 1건, 재생성 시 덮어씀)';
comment on column meeting_minutes.status is 'PENDING 대기, RUNNING 작성 중, DONE 완료, FAILED 실패';
comment on column meeting_minutes.requested_by is '회의록 작성을 요청한 회원 (users.id)';
comment on column meeting_minutes.attempts is '작성을 시도한 횟수';
comment on column meeting_minutes.error is '실패한 이유 (화면에 보여요)';
comment on column meeting_minutes.claimed_at is '작업을 시작한 시각';
comment on column meeting_minutes.truncated is '시간 제한이나 길이 상한으로 일부만 반영됐는지';
comment on column meeting_minutes.limit_minutes is '적용된 정리 최대 시간(분). 제한 없으면 null';
comment on column meeting_minutes.updated_at is '마지막으로 바뀐 시각';
