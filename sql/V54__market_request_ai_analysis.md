# V54 지원 전 AI 의뢰 분석

의뢰 상세(작업자)에서 지원하기 전에 "AI 분석"을 눌러, 내 프로필(팀) 기준 요약 · 기능 설계 · 기술 스택 · 할 일 · 견적 초안을 봐요.
"이 초안으로 지원서 채우기"를 누르면 지원 폼에 금액·기간·단계·질문이 채워져요.

- 아직 지원 전이라 의뢰함(`studio_inbox`) 항목이 없어서 `request_ai_analyses` 에 (의뢰, 프로필) 하나씩 저장해요
- 지원한 뒤 의뢰함에서도 같은 분석이 보여요 (의뢰함에 따로 만든 분석이 있으면 그쪽이 먼저)
- 계약되어 외주 팀 공간을 만들 때도 이 분석을 참고해요
- API: `GET·POST /api/market/requests/{id}/ai-analysis?profileId=`

## SQL

```sql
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
```

- 번호: develop 에 V44(대시보드)·V45(회의록)·V47(클라우드 즐겨찾기)가 먼저 들어가서 V48~V50 으로 옮겼다가, 다시 V52~V57 로 옮겼어요 (원래 V47).
