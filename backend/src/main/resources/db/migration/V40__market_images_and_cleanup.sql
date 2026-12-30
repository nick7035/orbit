-- ⑩ 마켓: 사진 올리기 · 대화방/외주 목록 정리
--
-- 1) 사진: 프로필 사진(market_profiles.avatar_url), 의뢰 대표 사진(client_requests.cover_url),
--    서비스 썸네일(services.thumbnail_url, 이미 있음)에 직접 올린 사진을 쓸 수 있게 해요.
--    사진은 market_images 에 저장하고, 주소는 /api/market/images/{token} (마켓 공개용 사진이라 로그인 없이 보여요).
-- 2) 메시지 "대화방 삭제": 내 목록에서만 숨겨요 (상대 화면에는 그대로). 그 뒤 새 메시지가 오면 다시 보여요.
-- 3) 내 외주 "삭제": 취소된 외주를 내 목록에서만 숨겨요 (상대의 기록·인증 지표는 그대로).
-- 4) 의뢰 삭제: 외주(계약)가 가리키는 의뢰는 지울 수 없어서(contracts_source_ref_check) deleted_at 으로 숨겨요.

create table market_images (
    token       varchar(40)  primary key,                      -- 주소에 쓰는 무작위 값 (번호를 짐작할 수 없게)
    uploaded_by bigint       references users (id) on delete set null,
    storage_key varchar(500) not null,
    mime_type   varchar(100) not null check (mime_type in ('image/png', 'image/jpeg', 'image/gif', 'image/webp')),
    size_bytes  bigint       not null default 0,
    created_at  timestamptz  not null default now()
);

alter table market_profiles add column avatar_url varchar(500);   -- 프로필 사진 (/api/market/images/…)
alter table client_requests add column cover_url varchar(500);    -- 의뢰 대표 사진
alter table client_requests add column deleted_at timestamptz;     -- 지운 의뢰 (취소된 외주가 가리키는 것만, 나머지는 실제로 지워요)

create table market_thread_hidden (
    thread_id bigint      not null references market_threads (id) on delete cascade,
    user_id   bigint      not null references users (id) on delete cascade,
    hidden_at timestamptz not null default now(),             -- 이보다 늦은 메시지가 오면 다시 보여요
    primary key (thread_id, user_id)
);

create table market_contract_hidden (
    contract_id bigint      not null references contracts (id) on delete cascade,
    user_id     bigint      not null references users (id) on delete cascade,
    hidden_at   timestamptz not null default now(),
    primary key (contract_id, user_id)
);

comment on table market_images is '마켓 사진 (프로필·의뢰·서비스). /api/market/images/{token}';
comment on column market_profiles.avatar_url is '프로필 사진 주소';
comment on column client_requests.cover_url is '의뢰 대표 사진 주소';
comment on column client_requests.deleted_at is '지운 의뢰 (외주 기록 때문에 남겨 둔 것). 목록·상세에 안 보여요';
comment on table market_thread_hidden is '대화방 삭제(내 목록에서 숨기기). 숨긴 뒤 새 메시지가 오면 다시 보여요';
comment on table market_contract_hidden is '취소된 외주 삭제(내 목록에서 숨기기)';
