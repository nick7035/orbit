-- 많이 찾는 검색어 (12/28). 누가 찾았는지는 남기지 않고 날짜와 말별로 횟수만 세요.
create table market.market_search_terms (
    searched_on date        not null,
    term        varchar(20) not null,
    hits        integer     not null default 1 check (hits > 0),
    primary key (searched_on, term)
);
comment on table market.market_search_terms is '마켓 검색어 하루 횟수 (누가 찾았는지는 없어요)';

-- 처음 이용자 튜토리얼을 보았거나 "이용해봤습니다" 를 고른 계정. 있으면 다시 묻지 않아요.
create table market.market_tour_answers (
    user_id    bigint      primary key references orbit.users (id) on delete cascade,
    answer     varchar(10) not null check (answer in ('SEEN', 'SKIPPED')),
    created_at timestamptz not null default now()
);
comment on table market.market_tour_answers is '마켓 튜토리얼: SEEN 봤어요 / SKIPPED 이용해봐서 안 봐요';
