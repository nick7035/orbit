-- ⑦ 회의실: 회의 녹음과 음성 → 글
-- 녹음은 참가자마다 자기 마이크만 해요. meeting_recordings 한 줄이 한 사람의 녹음 한 조각(5분 안팎)이에요.
-- Flyway 를 끈 공용 DB 에서 손으로 실행해도 되게, 여러 번 실행해도 괜찮아요.

create table if not exists meeting_recording_sessions (
    id         bigint generated always as identity primary key,
    meeting_id bigint      not null references meetings (id) on delete cascade,
    started_by bigint      references users (id) on delete set null,
    started_at timestamptz not null default now(),
    ended_by   bigint      references users (id) on delete set null,
    ended_at   timestamptz                                  -- 비어 있으면 녹음 중
);
-- 회의 하나에 녹음 중은 하나만
create unique index if not exists uq_recording_sessions_active on meeting_recording_sessions (meeting_id) where ended_at is null;
create index if not exists idx_recording_sessions_meeting on meeting_recording_sessions (meeting_id);

alter table meeting_recordings
    add column if not exists session_id       bigint references meeting_recording_sessions (id) on delete cascade,
    add column if not exists user_id          bigint references users (id) on delete cascade,
    add column if not exists client_key       varchar(64),
    add column if not exists offset_ms        bigint,
    add column if not exists mime_type        varchar(100),
    add column if not exists status           varchar(20),
    add column if not exists attempts         int not null default 0,
    add column if not exists error            varchar(300),
    add column if not exists claimed_at       timestamptz,
    add column if not exists segments         jsonb,
    add column if not exists model            varchar(100),
    add column if not exists audio_deleted_at timestamptz,
    add column if not exists updated_at       timestamptz not null default now();
alter table meeting_recordings drop constraint if exists meeting_recordings_status_check;
alter table meeting_recordings add constraint meeting_recordings_status_check
    check (status in ('PENDING', 'RUNNING', 'DONE', 'EMPTY', 'FAILED'));
-- 같은 조각을 다시 보내도 한 번만 저장해요
create unique index if not exists uq_recordings_client_key on meeting_recordings (session_id, user_id, client_key);
create index if not exists idx_recordings_status on meeting_recordings (status, claimed_at) where status in ('PENDING', 'RUNNING', 'FAILED');

comment on table meeting_recording_sessions is '회의 녹음 한 번 (시작부터 중지까지)';
comment on column meeting_recording_sessions.id is '기본 키 (자동 증가)';
comment on column meeting_recording_sessions.meeting_id is '회의 (meetings.id)';
comment on column meeting_recording_sessions.started_by is '녹음을 시작한 회원 (users.id)';
comment on column meeting_recording_sessions.started_at is '시작한 시각';
comment on column meeting_recording_sessions.ended_by is '녹음을 멈춘 회원 (users.id). 회의가 끝나서 멈췄으면 비어 있어요';
comment on column meeting_recording_sessions.ended_at is '멈춘 시각. 비어 있으면 녹음 중';
comment on column meeting_recordings.session_id is '어느 녹음인지 (meeting_recording_sessions.id)';
comment on column meeting_recordings.user_id is '말한 사람 (users.id)';
comment on column meeting_recordings.client_key is '화면이 붙인 조각 이름 (다시 보내도 한 번만 저장)';
comment on column meeting_recordings.offset_ms is '녹음 시작부터 이 조각까지 (밀리초)';
comment on column meeting_recordings.mime_type is '음성 형식';
comment on column meeting_recordings.status is 'PENDING 변환 대기, RUNNING 변환 중, DONE 끝, EMPTY 말소리 없음, FAILED 실패';
comment on column meeting_recordings.attempts is '변환을 시도한 횟수';
comment on column meeting_recordings.error is '실패한 이유 (화면에 보여요)';
comment on column meeting_recordings.claimed_at is '변환을 시작한 시각';
comment on column meeting_recordings.segments is '변환한 글: [{startMs, endMs, text}] (조각 시작 기준)';
comment on column meeting_recordings.model is '변환에 쓴 음성 인식 모델';
comment on column meeting_recordings.audio_deleted_at is '음성 파일을 지운 시각';
comment on column meeting_recordings.updated_at is '마지막으로 바뀐 시각';
