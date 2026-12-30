-- 등록한 휴대폰. 허용된 와이파이에서 등록한 휴대폰은 밖(데이터)에서도 사이트를 열 수 있어요.
-- 쿠키 원문은 저장하지 않고 SHA-256 만 둬요. token_version 이 회원의 지금 값과 다르면(비밀번호를 바꾸면) 풀린 등록이에요.
create table orbit.phone_passes (
    id            bigint generated always as identity primary key,
    user_id       bigint      not null references orbit.users (id) on delete cascade,
    token_hash    varchar(64) not null unique check (token_hash ~ '^[0-9a-f]{64}$'),
    name          varchar(40) not null,
    token_version int         not null,
    created_at    timestamptz not null default now(),
    last_seen_at  timestamptz not null default now(),
    expires_at    timestamptz not null
);
create index idx_phone_passes_user on orbit.phone_passes (user_id);

comment on table orbit.phone_passes is '밖에서도 열 수 있게 등록한 휴대폰';
comment on column orbit.phone_passes.user_id is '등록한 회원';
comment on column orbit.phone_passes.token_hash is '휴대폰 쿠키의 SHA-256 (원문은 저장하지 않아요)';
comment on column orbit.phone_passes.name is '휴대폰 기종 이름';
comment on column orbit.phone_passes.token_version is '등록할 때의 로그인 버전';
comment on column orbit.phone_passes.created_at is '등록한 시각';
comment on column orbit.phone_passes.last_seen_at is '이 휴대폰에서 마지막으로 앱을 연 시각';
comment on column orbit.phone_passes.expires_at is '끝나는 시각 (허용된 와이파이에서 열면 30일 뒤로 늘어요)';
