# V53 외주 의뢰 AI 요약

의뢰 상세의 "AI 요약" 결과를 의뢰마다 저장해 두고, 보는 사람 모두가 같이 써요 (부를 때마다 돈이 들어서).
의뢰 제목·설명·예산 등이 바뀌면 지문(`hash`)이 달라져서 다음에 누를 때 다시 만들어요.

같이 들어간 마켓 AI:

| 기능 | 누가 | API | 저장 |
| --- | --- | --- | --- |
| 의뢰 AI 요약 | 의뢰를 볼 수 있는 사람 | `GET·POST /api/market/requests/{id}/ai-summary` | `client_requests.ai_summary` (이번) |
| 받은 의뢰 분석 (요약·기능 설계·할 일·견적 초안) | 의뢰함 주인 프로필 멤버 | `GET·POST /api/market/studio/inbox/{id}/ai-analysis` | `studio_inbox.ai_analysis` (V27 칸) |
| 의뢰 올리기 점검 (예상 기간·빠진 요구사항) | 로그인한 사람 | `POST /api/market/requests/ai-check` | 저장 안 함 |

## SQL

```sql
-- 외주 의뢰 AI 요약: 의뢰마다 한 번 만들어 두고 모두가 같이 봐요 (의뢰 내용이 바뀌면 다시 만들어요)
--   {"hash": 의뢰 내용 지문, "result": {oneLine, requirements, deliverables, questions, model}, "at": 만든 시각}
alter table client_requests add column ai_summary jsonb;

comment on column client_requests.ai_summary is 'AI 요약 (참고용 초안). hash 가 지금 의뢰 내용과 다르면 다시 만들어요';
```

- 번호: develop 에 V44(대시보드)·V45(회의록)·V47(클라우드 즐겨찾기)가 먼저 들어가서 V48~V50 으로 옮겼다가, 다시 V52~V57 로 옮겼어요 (원래 V45).
