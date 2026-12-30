-- 회원 탈퇴 기록. 탈퇴해도 users 행은 남아요 (외주 거래 기록 · 팀에 쓴 글이 가리켜요). 이름 · 이메일 같은 개인 정보만 지워요.
-- 이 표에 행이 있으면 탈퇴한 회원이에요. 사유는 서비스를 고치는 데만 쓰고, 누구였는지 알 수 있는 값은 적지 않아요.
create table orbit.account_withdrawals (
    user_id      bigint      primary key references orbit.users (id) on delete cascade,
    reason       varchar(20) not null
                 check (reason in ('RARELY_USED', 'HARD_TO_USE', 'MISSING_FEATURE', 'ERRORS', 'OTHER_SERVICE',
                                   'PRIVACY', 'REJOIN', 'OTHER')),
    detail       varchar(500),
    withdrawn_at timestamptz not null default now()
);
create index idx_account_withdrawals_at on orbit.account_withdrawals (withdrawn_at desc);

comment on table orbit.account_withdrawals is '회원 탈퇴 기록 (사유 · 탈퇴한 때). 행이 있으면 탈퇴한 회원';
comment on column orbit.account_withdrawals.detail is '직접 적은 사유 (기타를 고르면 꼭 적어요)';
