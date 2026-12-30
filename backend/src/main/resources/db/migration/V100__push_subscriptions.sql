create table orbit.push_subscriptions (
    id              bigint generated always as identity primary key,
    user_id         bigint        not null references orbit.users (id) on delete cascade,
    endpoint        varchar(1000) not null unique,
    p256dh          varchar(100)  not null,
    auth            varchar(40)   not null,
    server_key      varchar(100)  not null,
    token_version   int           not null,
    expires_at      timestamptz   not null,
    updated_at      timestamptz   not null default now(),
    last_success_at timestamptz
);
create index idx_push_subscriptions_user on orbit.push_subscriptions (user_id);

comment on table orbit.push_subscriptions is '휴대폰 웹 푸시 구독';
comment on column orbit.push_subscriptions.id is '구독 번호';
comment on column orbit.push_subscriptions.user_id is '마지막으로 켠 회원';
comment on column orbit.push_subscriptions.endpoint is '푸시를 받는 주소';
comment on column orbit.push_subscriptions.p256dh is '기기의 P-256 공개 열쇠';
comment on column orbit.push_subscriptions.auth is '기기의 인증 비밀값';
comment on column orbit.push_subscriptions.server_key is '등록 당시 서버 공개 열쇠';
comment on column orbit.push_subscriptions.token_version is '등록에 쓴 로그인 버전';
comment on column orbit.push_subscriptions.expires_at is '등록에 쓴 로그인 만료 시각';
comment on column orbit.push_subscriptions.updated_at is '마지막 등록 시각';
comment on column orbit.push_subscriptions.last_success_at is '마지막 전송 성공 시각';
