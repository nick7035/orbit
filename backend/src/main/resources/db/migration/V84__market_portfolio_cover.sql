-- 포트폴리오(Orbit 팀 프로젝트) 표지 사진 (12/21).
-- 비우면 지금처럼 진행 기록으로 만든 자동 표지를 보여 줘요. 값은 마켓 사진 올리기(/api/market/images/…) 주소만 받아요.
alter table portfolios add column if not exists cover_url varchar(300);
