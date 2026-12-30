-- 의뢰를 맡길 때 질문에 답한 것 (12/29). 긴 설명에 섞지 않고 따로 둬서 전문가가 표로 한눈에 봐요.
--   brief   [{"key": "screens", "label": "화면 수", "value": "4~10개"}, …] 물어본 순서대로. 질문은 화면(requestChat.js)이 정해요
--   skills  꼭 써야 하거나 지금 쓰고 있는 기술. 전문가 프로필의 기술과 견줘요
alter table market.client_requests
    add column brief  jsonb         not null default '[]'::jsonb,
    add column skills varchar(50)[] not null default '{}';
alter table market.client_requests
    add constraint client_requests_brief_array check (jsonb_typeof(brief) = 'array');
comment on column market.client_requests.brief is '질문에 답한 것 [{key, label, value}]. 물어본 순서대로';
comment on column market.client_requests.skills is '꼭 써야 하거나 지금 쓰고 있는 기술 (전문가 프로필의 skills 와 견줘요)';
