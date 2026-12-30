-- 이메일 인증: 회원의 인증 시각과, 메일로 보낸 6자리 코드 (코드는 서명값만 저장해요)
alter table users add column if not exists email_verified_at timestamptz;

create table if not exists email_verifications (
    id          bigserial primary key,
    email       varchar(255) not null,
    purpose     varchar(20)  not null,              -- SIGNUP | VERIFY
    user_id     bigint references users(id) on delete cascade,
    code_hash   varchar(100) not null,              -- sign(purpose|email|code)
    attempts    int          not null default 0,
    expires_at  timestamptz  not null,
    consumed_at timestamptz,
    created_at  timestamptz  not null default now()
);
create index if not exists email_verifications_lookup on email_verifications (email, purpose, created_at desc, id desc);
create index if not exists email_verifications_created on email_verifications (created_at);

-- 소셜로 만든 회원(비밀번호 없음) 중 제공자가 인증한 실제 이메일은 인증된 것으로
update users set email_verified_at = created_at
 where email_verified_at is null and password_hash is null
   and email not like '%@users.noreply.github.com' and email not like '%@kakao.orbit.local';
