-- 웹에서 데스크톱 앱을 열 때 로그인을 넘겨주는 한 번짜리 코드 (12/28).
-- 코드 원본은 저장하지 않고 해시만 둬요. 1분이 지나거나 한 번 쓰면 못 써요.
create table orbit.app_login_codes (
    code_hash     varchar(64) primary key,
    user_id       bigint      not null references orbit.users (id) on delete cascade,
    token_version integer     not null,
    login_until   timestamptz not null,
    expires_at    timestamptz not null
);
create index app_login_codes_expires_idx on orbit.app_login_codes (expires_at);
comment on table orbit.app_login_codes is '데스크톱 앱 자동 로그인 코드 (한 번, 1분)';
comment on column orbit.app_login_codes.login_until is '웹 로그인이 끝나는 때. 앱 로그인도 이때 끝나요';
