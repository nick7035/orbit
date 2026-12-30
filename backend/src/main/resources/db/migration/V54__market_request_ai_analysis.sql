-- 지원 전 AI 분석: 의뢰 상세에서 "AI 분석" 을 누르면 내 프로필(팀) 기준으로 기능 설계·기술 스택·할 일·견적 초안을 만들어요.
-- 아직 지원 전이라 의뢰함(studio_inbox) 항목이 없어서 따로 둬요. 지원하면 의뢰함에서 같은 분석이 보여요.
create table request_ai_analyses (
    request_id bigint      not null references client_requests (id) on delete cascade,
    profile_id bigint      not null references market_profiles (id) on delete cascade,
    result     jsonb       not null,
    created_by bigint      references users (id) on delete set null,
    updated_at timestamptz not null default now(),
    primary key (request_id, profile_id)
);

comment on table request_ai_analyses is '지원 전 AI 의뢰 분석 (의뢰 × 내 프로필). 참고용 초안';
