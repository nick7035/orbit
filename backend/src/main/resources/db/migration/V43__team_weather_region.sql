-- 팀 날씨 지역: 팀장·관리자가 시·도를 고르면 그 지역의 기상청 일별 예보를 보여 줘요. 비어 있으면 서울
-- 지역 목록은 서버 코드(WeatherRegion)에 있어요. 여러 번 실행해도 괜찮아요 (if not exists)
alter table teams add column if not exists weather_region varchar(20);

comment on column teams.weather_region is '날씨 지역 코드 (SEOUL, BUSAN, GANGWON_EAST …). null 이면 서울';
