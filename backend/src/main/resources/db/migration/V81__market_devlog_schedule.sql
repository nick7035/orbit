-- 진행 일지 주기 약속 (12/17 의뢰인 기능 추천 6).
-- 의뢰인과 작업자가 "매주 무슨 요일에 일지를 공유할지" 정해 둬요. 비우면(null) 약속 없음.
-- 1 = 월요일 … 7 = 일요일 (ISO 요일). 그 요일이 지나도 그 주에 공유한 일지가 없으면 화면에 "이번 주 일지가 아직이에요" 가 떠요.
alter table market.contracts
    add column devlog_weekday    smallint check (devlog_weekday between 1 and 7),
    add column devlog_weekday_by varchar(10) check (devlog_weekday_by in ('CLIENT', 'WORKER')),
    add column devlog_weekday_at timestamptz;
