# Orbit

채팅, 할 일, 화상 회의, 클라우드, 문서를 한곳에 모은 팀 협업 서비스입니다. 웹, 데스크톱(Electron), 안드로이드에서 씁니다.

> 7인 팀 프로젝트(2026.11.23 ~ 2026.12.30)의 **포트폴리오용 사본**입니다. 원본 저장소는 비공개이고, 커밋 이력과 배포 설정, 내부 문서는 뺐습니다.

## 구조

```mermaid
flowchart LR
    U["웹 · 데스크톱 · 안드로이드"] -->|REST · WebSocket| B["Spring Boot"]
    B --> D[("PostgreSQL")]
    B --> S["파일 저장소"]
    B --> A["AI 서버 (FastAPI)"]
    A --> C["Claude API"]
    B -->|웹 푸시| F["FCM"]
```

| 폴더 | 내용 |
| --- | --- |
| `backend/` | Java 25, Spring Boot 4.1, JPA · JdbcTemplate, Flyway |
| `frontend/` | React 19, Vite 8. PC 화면, `/m` 휴대폰 화면, 커뮤니티, 외주마켓 |
| `ai-server/` | Python 3.12, FastAPI, Claude API |
| `desktop/` | Electron 앱 |
| `android/` | `/m` 화면을 여는 TWA 앱 |
| `docs/erd/` | 표 설명과 ERD |

## 제가 맡은 부분 (nick7035)

| 기능 | 볼 곳 |
| --- | --- |
| 휴대폰 화면 | `frontend/mobile/` |
| 푸시 알림 | `backend/src/main/java/com/orbit/push/` |
| 등록한 휴대폰만 외부 접속 | `backend/src/main/java/com/orbit/phonepass/`, `Caddyfile` |
| 회의에 남은 참여자 정리 | `backend/src/main/java/com/orbit/meeting/MeetingPresence.java` |
| 커뮤니티 (올리기 전 AI 검사, 알림, 팔로우, 콘테스트) | `backend/src/main/java/com/orbit/community/`, `frontend/community/` |
| 1:1 대화 | `backend/src/main/java/com/orbit/dm/` |
| 문서 편집기 | `frontend/src/features/docs/` |
| AI 서버와 일정 비서 | `ai-server/app/`, `backend/src/main/java/com/orbit/assistant/` |

외주마켓은 다른 팀원들이 만들었고, 회의실과 실시간 코딩의 바탕도 팀원이 만든 것입니다. 코드는 Claude Code 등 AI 코딩 도구를 함께 써서 작성했습니다.

## 협업 방식

이 사본에는 커밋 이력이 없어서, 원본 저장소의 기록을 숫자로 남깁니다 (2026-12-30 기준, `develop` 브랜치).

| 항목 | 팀 전체 | nick7035 |
| --- | --- | --- |
| 커밋 (머지 제외) | 725개 | 216개 |
| `develop`에 합쳐진 PR | 57개 | 40개를 직접 합침 (팀원 PR 38개, 본인 PR 2개) |
| 직접 합친 본인 작업 브랜치 | | 110개 |

- 기능마다 `develop`에서 브랜치를 만들고, CI를 통과한 커밋만 `main`에 올려 배포했습니다.
- 팀원의 변경은 PR로 받아 합쳤습니다. 제 작업은 처음에는 PR로, 나중에는 브랜치를 직접 합치는 방식으로 진행했습니다.
- 합칠 때 생긴 충돌은 양쪽의 의도를 살려 풀었습니다. 예: 데스크톱 앱 메뉴를 두 브랜치가 함께 고쳤을 때, 문구는 `develop` 쪽을, 화면 크기 단계는 PR 쪽을 남겼습니다.

## 실행

Docker Desktop, JDK 25, Node.js 24가 필요합니다. `.env.example`을 `.env`로 복사한 뒤 차례로 실행합니다.

1. `1_DB 실행.bat`
2. `2_서버 실행.bat` (http://localhost:8081/api/health)
3. `3_화면 실행.bat` (http://localhost:5173)
4. `6_AI 서버 실행.bat` (선택. API 키가 없으면 가짜 응답으로 동작)

## 테스트

```
cd backend && mvnw.cmd test
cd frontend && npm test
cd desktop && npm test
```

DB 테스트는 `ORBIT_TEST_DB`에 `jdbc:postgresql://localhost`로 시작하는 주소를 넣어야 실행됩니다.
