-- 팀 가입 QR. 팀장 · 관리자가 만든 10분짜리 QR 로 들어오면 수락 없이 바로 팀원이 돼요.
-- 토큰 원문은 저장하지 않고 SHA-256 만 둬요. last_log_id 는 QR 을 만들 때의 team_member_logs 마지막 번호라,
-- "QR 이 만들어진 뒤 내보내졌는지" 를 서버 시계가 달라도 알 수 있어요.
create table orbit.team_join_qrs (
    id          bigint generated always as identity primary key,
    team_id     bigint      not null references orbit.teams (id) on delete cascade,
    created_by  bigint      not null references orbit.users (id) on delete cascade,
    token_hash  varchar(64) not null unique check (token_hash ~ '^[0-9a-f]{64}$'),
    last_log_id bigint      not null,
    created_at  timestamptz not null,
    expires_at  timestamptz not null check (expires_at > created_at),
    revoked_at  timestamptz
);
-- 한 사람이 한 팀에 켜 둔 QR 은 하나 (시간이 끝난 것도 새로 만들 때 revoked_at 을 채워요)
create unique index uq_team_join_qrs_live on orbit.team_join_qrs (team_id, created_by) where revoked_at is null;
create index idx_team_join_qrs_owner on orbit.team_join_qrs (team_id, created_by);

comment on table orbit.team_join_qrs is '팀 가입 QR (10분 동안 수락 없이 바로 가입)';
comment on column orbit.team_join_qrs.team_id is '들어올 팀';
comment on column orbit.team_join_qrs.created_by is 'QR 을 만든 팀장 · 관리자';
comment on column orbit.team_join_qrs.token_hash is '토큰의 SHA-256 (원문은 저장하지 않아요)';
comment on column orbit.team_join_qrs.last_log_id is '만들 때 그 팀 변동 기록의 마지막 번호 (없으면 0)';
comment on column orbit.team_join_qrs.expires_at is '끝나는 시각';
comment on column orbit.team_join_qrs.revoked_at is '끄거나 새 QR 로 바꾼 시각 (비어 있으면 켜 둔 것)';
