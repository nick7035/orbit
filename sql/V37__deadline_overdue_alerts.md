# V37 마감 지남 알림

원본: `backend/src/main/resources/db/migration/V37__deadline_overdue_alerts.sql` · 설계: `docs/마감지남알림.md`

바뀐 테이블: `deadline_alerts_sent` (`kind` 에 `OD1`·`OD2`… 추가, 새 테이블 없음)

```sql
-- 마감이 지난 할 일 알림: 하루 지날 때마다 담당자에게 "마감일이 N일 지났어요" (설계: docs/마감지남알림.md)
-- 보낸 기록(deadline_alerts_sent)의 종류에 OD1, OD2, ... (N일 지남) 을 더해요. 같은 날 같은 알림은 한 번만 가요

alter table deadline_alerts_sent drop constraint deadline_alerts_sent_kind_check;
alter table deadline_alerts_sent add constraint deadline_alerts_sent_kind_check
    check (kind in ('D1', 'DDAY') or kind ~ '^OD[0-9]{1,3}$');

comment on column deadline_alerts_sent.kind is 'D1: 하루 전, DDAY: 당일, OD1·OD2…: 마감이 N일 지남 (하루에 하나씩)';
```
