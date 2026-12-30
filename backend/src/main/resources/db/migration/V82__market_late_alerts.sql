-- 늦으면 알림 (12/17): 같은 알림을 두 번 보내지 않게 기록해요. 외주 정기 검사(AutoApproveScheduler, 10분마다)가 써요.
--   milestones.late_notified_at          단계 마감일이 지났는데 납품이 없어서 양쪽에 알린 때 (단계마다 한 번)
--   contracts.devlog_late_notified_for    일지 약속(V77) 요일이 지났는데 일지가 없어서 알린 그 약속 날짜 (주마다 한 번)
alter table market.milestones add column late_notified_at timestamptz;
alter table market.contracts  add column devlog_late_notified_for date;
