-- 마켓 약관 동의 기록 (12/23). Orbit 가입과 따로, 마켓을 처음 쓸 때 한 번 받아요.
--   version     동의한 약관 버전 (MarketTermsService.VERSION). 약관이 바뀌면 새 버전으로 다시 받아요
--   agreed_at   필수 약관 4개(만 14세 · 이용약관 · 거래·환불 · 개인정보)에 모두 동의한 시각
--   marketing   선택 동의(혜택·소식 받기). 언제든 바꿀 수 있어서 바꾼 시각을 따로 남겨요
create table market.market_terms_agreements (
    user_id      bigint      not null references orbit.users (id) on delete cascade,
    version      varchar(20) not null,
    agreed_at    timestamptz not null default now(),
    marketing    boolean     not null default false,
    marketing_at timestamptz not null default now(),
    primary key (user_id, version)
);
comment on table market.market_terms_agreements is '마켓 약관 동의 기록 (회원 · 약관 버전마다 한 줄)';
