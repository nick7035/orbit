# V28 소셜 로그인: 카카오

원래 `V27__social_login_kakao.sql` 로 develop 에 들어왔는데, 마켓의 `V27__market_outsourcing.sql` 과 번호가 겹쳐서 **V28 로 옮겼어요.** 내용은 그대로예요.

SQL 은 여러 번 실행해도 결과가 같아요(제약을 지우고 다시 만들어요). 그래서 이미 손으로 실행한 DB 에 한 번 더 실행해도 괜찮아요.

## 이미 V27(카카오)로 적용된 DB 가 있다면

Flyway 를 켠 DB 에서 카카오가 `27` 로 기록돼 있으면, 시작할 때 V27 체크섬이 안 맞는다고 멈춰요. 그 DB 에서 아래를 실행한 뒤 다시 켜면 마켓 V27 과 카카오 V28 이 차례로 들어가요.

```sql
delete from flyway_schema_history where version = '27' and description = 'social login kakao';
```

## SQL

```sql
-- 소셜 로그인: 카카오 추가 (GitHub 로그인은 기존 GITHUB 행을 그대로 써요)
alter table user_oauth_accounts drop constraint if exists user_oauth_accounts_provider_check;
alter table user_oauth_accounts
    add constraint user_oauth_accounts_provider_check check (provider in ('GOOGLE', 'GITHUB', 'KAKAO'));

comment on column user_oauth_accounts.provider is '로그인 제공자: GOOGLE, GITHUB, KAKAO';
comment on column user_oauth_accounts.login is 'GitHub 아이디 또는 카카오 닉네임';
```
