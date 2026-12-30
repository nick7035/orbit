-- 외주 의뢰 AI 요약: 의뢰마다 한 번 만들어 두고 모두가 같이 봐요 (의뢰 내용이 바뀌면 다시 만들어요)
--   {"hash": 의뢰 내용 지문, "result": {oneLine, requirements, deliverables, questions, model}, "at": 만든 시각}
alter table client_requests add column ai_summary jsonb;

comment on column client_requests.ai_summary is 'AI 요약 (참고용 초안). hash 가 지금 의뢰 내용과 다르면 다시 만들어요';
