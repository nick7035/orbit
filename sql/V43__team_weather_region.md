# V43 팀 날씨 지역

팀장·관리자가 고른 시·도(`teams.weather_region`)의 기상청 일별 예보(오늘~10일 뒤)를 보여 줘요. 비어 있으면 서울이에요.
지역 목록(코드·대표 도시·기상청 격자·중기예보 구역)은 서버 코드 `com.orbit.weather.WeatherRegion` 에 있어요.

- **실행하기 전**에도 서버는 켜지고 팀 날씨도 보여요 (모든 팀이 서울). 지역 바꾸기만 안내와 함께 막혀요.
- **실행하면** 1분 안에 지역을 바꿀 수 있어요 (서버를 다시 켜지 않아도 돼요).
- `if not exists` 라 여러 번 실행해도 괜찮아요. 공용 DB 는 Flyway 를 켜지 말고 이 SQL 만 실행해요.

## SQL

```sql
alter table teams add column if not exists weather_region varchar(20);

comment on column teams.weather_region is '날씨 지역 코드 (SEOUL, BUSAN, GANGWON_EAST …). null 이면 서울';
```
