-- 소셜 로그인: 카카오 추가 (GitHub 로그인은 기존 GITHUB 행을 그대로 써요)
alter table user_oauth_accounts drop constraint if exists user_oauth_accounts_provider_check;
alter table user_oauth_accounts
    add constraint user_oauth_accounts_provider_check check (provider in ('GOOGLE', 'GITHUB', 'KAKAO'));

comment on column user_oauth_accounts.provider is '로그인 제공자: GOOGLE, GITHUB, KAKAO';
comment on column user_oauth_accounts.login is 'GitHub 아이디 또는 카카오 닉네임';
