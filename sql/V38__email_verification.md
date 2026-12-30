# V38 이메일 인증

회원의 이메일 인증 시각(`users.email_verified_at`)과 메일로 보낸 6자리 코드(`email_verifications`)를 더해요.
번호 V35~V37 은 다른 브랜치가 쓰고 있어서 V38 이에요.

- **실행하기 전**에도 서버는 켜져요. 이메일 인증만 쉬고, 가입·소셜 로그인은 지금처럼 동작해요.
- **실행하면** 1분 안에 켜져요 (재시작하지 않아도 돼요). 이메일 가입에 인증 코드가 필요해져요.
- 비밀번호로 가입한 기존 회원은 미인증이에요. 로그인·사용은 그대로이고, 같은 이메일의 GitHub·카카오 로그인 연결만 내 정보에서 인증한 뒤에 돼요.
- 메일 계정(`MAIL_USERNAME`, `MAIL_PASSWORD`)이 없으면 코드는 서버 로그에만 남아요.

## SQL

`backend/src/main/resources/db/migration/V38__email_verification.sql` 을 그대로 실행해요. 여러 번 실행해도 괜찮아요.
