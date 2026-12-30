# V12 테이블·컬럼 주석

원본: `backend/src/main/resources/db/migration/V12__comments.sql`

테이블 54개와 모든 컬럼에 한글 설명을 달아요. 설명 원본은 `docs/erd/comments.txt` 예요.

```sql
-- 테이블·컬럼 주석 (DBeaver 등에서 컬럼 설명으로 보여요)
-- docs/erd/comments.txt 에서 자동으로 만든 파일이에요. 이 파일은 고치지 말고,
-- 설명을 바꾸려면 comments.txt 를 고친 뒤 바뀐 부분만 새 V 파일로 추가하세요.

comment on table users is '회원';
comment on column users.id is '기본 키 (자동 증가)';
comment on column users.email is '로그인 이메일 (중복 불가)';
comment on column users.password_hash is '비밀번호 해시 (BCrypt 등). 소셜 로그인만 쓰면 null';
comment on column users.name is '이름 (화면에 보이는 이름)';
comment on column users.avatar_url is '프로필 사진 주소';
comment on column users.dnd_start is '방해 금지 시작 시각';
comment on column users.dnd_end is '방해 금지 끝 시각';
comment on column users.dnd_allow_mention is '방해 금지 중에도 멘션 알림은 받을지';
comment on column users.created_at is '만든 시각';
comment on column users.updated_at is '마지막으로 고친 시각';

comment on table user_oauth_accounts is '소셜 로그인 연결 (구글·GitHub)';
comment on column user_oauth_accounts.id is '기본 키 (자동 증가)';
comment on column user_oauth_accounts.user_id is '회원 (users.id)';
comment on column user_oauth_accounts.provider is '로그인 제공자: GOOGLE, GITHUB';
comment on column user_oauth_accounts.provider_user_id is '제공자 쪽 회원 번호 (provider 와 묶어 중복 불가)';
comment on column user_oauth_accounts.access_token_enc is '제공자 접근 토큰 (암호화해서 저장, GitHub 연동용)';
comment on column user_oauth_accounts.created_at is '만든 시각';

comment on table teams is '팀 (프로젝트 하나 = 팀 하나)';
comment on column teams.id is '기본 키 (자동 증가)';
comment on column teams.name is '팀 이름';
comment on column teams.project_name is '프로젝트 이름';
comment on column teams.intro is '한 줄 소개';
comment on column teams.template is '시작 템플릿: STUDY(조별 과제), DEV(개발 프로젝트), CONTEST(공모전), BLANK(빈 템플릿)';
comment on column teams.final_deadline is '최종 마감일';
comment on column teams.sprint_length_days is '스프린트 길이 (일, 기본 7)';
comment on column teams.features is '켜진 기능 목록 (JSON, 템플릿 기본값에서 시작)';
comment on column teams.next_task_number is '다음 할 일 카드 번호 (#번호 발급용)';
comment on column teams.created_by is '팀을 만든 사람 = 처음 리더 (users.id)';
comment on column teams.created_at is '만든 시각';

comment on table team_members is '팀원 (누가 어느 팀에 속하는지)';
comment on column team_members.team_id is '팀 (teams.id)';
comment on column team_members.user_id is '회원 (users.id)';
comment on column team_members.role is '역할: LEADER(리더), MEMBER(팀원)';
comment on column team_members.hidden_menus is '나에게만 숨긴 사이드바 메뉴 (JSON 배열)';
comment on column team_members.joined_at is '팀에 들어온 시각';

comment on table team_invites is '팀 초대 링크';
comment on column team_invites.id is '기본 키 (자동 증가)';
comment on column team_invites.team_id is '팀 (teams.id)';
comment on column team_invites.token is '초대 코드 (링크에 들어가는 랜덤 문자열, 중복 불가)';
comment on column team_invites.created_by is '초대 링크를 만든 사람 (users.id)';
comment on column team_invites.expires_at is '만료 시각';
comment on column team_invites.created_at is '만든 시각';

comment on table sprints is '스프린트 (주차)';
comment on column sprints.id is '기본 키 (자동 증가)';
comment on column sprints.team_id is '팀 (teams.id)';
comment on column sprints.number is '몇 주차인지 (1주차 = 1, 팀 안에서 중복 불가)';
comment on column sprints.start_date is '시작일';
comment on column sprints.end_date is '종료일';

comment on table task_columns is '할 일 보드의 칸 (할 일·진행 중·완료 등)';
comment on column task_columns.id is '기본 키 (자동 증가)';
comment on column task_columns.team_id is '팀 (teams.id)';
comment on column task_columns.name is '칸 이름 (템플릿마다 다름)';
comment on column task_columns.position is '화면 표시 순서 (작을수록 위)';
comment on column task_columns.is_done is '완료 칸인지 (이 칸으로 옮기면 완료 처리)';

comment on table tasks is '할 일 카드';
comment on column tasks.id is '기본 키 (자동 증가)';
comment on column tasks.team_id is '팀 (teams.id)';
comment on column tasks.number is '카드 번호 #1, #2 (팀 안에서 중복 불가)';
comment on column tasks.sprint_id is '속한 스프린트 (sprints.id, 없으면 null)';
comment on column tasks.column_id is '지금 있는 보드 칸 (task_columns.id)';
comment on column tasks.title is '제목';
comment on column tasks.description is '내용';
comment on column tasks.tag is '분야 태그 (기획, 디자인, 백엔드 등)';
comment on column tasks.assignee_id is '담당자 (users.id)';
comment on column tasks.due_at is '마감 시각';
comment on column tasks.position is '칸 안에서의 순서';
comment on column tasks.review_requested is '리뷰 요청 여부';
comment on column tasks.reviewer_id is '리뷰어 (users.id)';
comment on column tasks.created_by is '만든 사람 (users.id)';
comment on column tasks.completed_at is '완료한 시각 (null 이면 미완료)';
comment on column tasks.created_at is '만든 시각';
comment on column tasks.updated_at is '마지막으로 고친 시각';

comment on table chat_rooms is '채팅방';
comment on column chat_rooms.id is '기본 키 (자동 증가)';
comment on column chat_rooms.team_id is '팀 (teams.id)';
comment on column chat_rooms.type is '방 종류: TEAM(팀 채팅), MEETING(회의 중 채팅), CODE(편집기 옆 채팅)';
comment on column chat_rooms.name is '방 이름';
comment on column chat_rooms.created_at is '만든 시각';

comment on table chat_messages is '채팅 메시지';
comment on column chat_messages.id is '기본 키 (자동 증가)';
comment on column chat_messages.room_id is '채팅방 (chat_rooms.id)';
comment on column chat_messages.sender_id is '보낸 사람 (users.id). 시스템 메시지는 null';
comment on column chat_messages.type is '메시지 종류: TEXT, SYSTEM, FILE, VOTE, COMMIT, AI';
comment on column chat_messages.content is '메시지 내용';
comment on column chat_messages.ref_type is '연결된 대상 종류 (FILE, VOTE, COMMIT 등)';
comment on column chat_messages.ref_id is '연결된 대상의 id';
comment on column chat_messages.created_at is '만든 시각';
comment on column chat_messages.edited_at is '수정한 시각';
comment on column chat_messages.deleted_at is '삭제한 시각 (null 이면 삭제 안 됨)';

comment on table message_mentions is '메시지 멘션 (@이름)';
comment on column message_mentions.message_id is '메시지 (chat_messages.id)';
comment on column message_mentions.user_id is '멘션된 회원 (users.id)';

comment on table chat_read_status is '채팅방별로 어디까지 읽었는지';
comment on column chat_read_status.room_id is '채팅방 (chat_rooms.id)';
comment on column chat_read_status.user_id is '회원 (users.id)';
comment on column chat_read_status.last_read_message_id is '마지막으로 읽은 메시지 (chat_messages.id)';
comment on column chat_read_status.updated_at is '마지막으로 읽은 시각';

comment on table votes is '투표 (채팅 안에서 만듦)';
comment on column votes.id is '기본 키 (자동 증가)';
comment on column votes.message_id is '투표 카드가 담긴 메시지 (chat_messages.id, 중복 불가)';
comment on column votes.title is '투표 제목';
comment on column votes.multiple is '복수 선택 가능 여부';
comment on column votes.anonymous is '익명 투표 여부';
comment on column votes.closes_at is '마감 시각 (null 이면 마감 없음)';
comment on column votes.created_by is '만든 사람 (users.id)';
comment on column votes.created_at is '만든 시각';

comment on table vote_options is '투표 선택지';
comment on column vote_options.id is '기본 키 (자동 증가)';
comment on column vote_options.vote_id is '투표 (votes.id)';
comment on column vote_options.label is '선택지 내용';
comment on column vote_options.position is '화면 표시 순서 (작을수록 위)';

comment on table vote_responses is '투표 응답 (누가 무엇을 골랐는지)';
comment on column vote_responses.option_id is '고른 선택지 (vote_options.id)';
comment on column vote_responses.user_id is '투표한 회원 (users.id)';
comment on column vote_responses.vote_id is '투표 (votes.id, 집계·단일 선택 확인용)';
comment on column vote_responses.voted_at is '투표한 시각';

comment on table folders is '팀 클라우드 폴더';
comment on column folders.id is '기본 키 (자동 증가)';
comment on column folders.team_id is '팀 (teams.id)';
comment on column folders.parent_id is '상위 폴더 (folders.id, null 이면 최상위)';
comment on column folders.name is '폴더 이름';
comment on column folders.created_by is '만든 사람 (users.id)';
comment on column folders.created_at is '만든 시각';

comment on table files is '팀 클라우드 파일';
comment on column files.id is '기본 키 (자동 증가)';
comment on column files.team_id is '팀 (teams.id)';
comment on column files.folder_id is '들어 있는 폴더 (folders.id, null 이면 최상위)';
comment on column files.name is '파일 이름';
comment on column files.current_version_id is '지금 버전 (file_versions.id)';
comment on column files.ai_summary is 'AI 세 줄 요약';
comment on column files.ai_tags is 'AI 가 붙인 태그 (JSON 배열)';
comment on column files.uploaded_by is '처음 올린 사람 (users.id)';
comment on column files.created_at is '만든 시각';
comment on column files.deleted_at is '휴지통에 넣은 시각 (30일 뒤 완전 삭제)';

comment on table file_versions is '파일 버전 기록';
comment on column file_versions.id is '기본 키 (자동 증가)';
comment on column file_versions.file_id is '파일 (files.id)';
comment on column file_versions.version_no is '버전 번호 (1부터, 파일 안에서 중복 불가)';
comment on column file_versions.storage_key is '저장 위치 (S3 키)';
comment on column file_versions.size_bytes is '파일 크기 (바이트, 팀 사용 용량 계산)';
comment on column file_versions.mime_type is '파일 종류 (image/png 등)';
comment on column file_versions.uploaded_by is '이 버전을 올린 사람 (users.id)';
comment on column file_versions.created_at is '만든 시각';

comment on table file_comments is '파일 댓글';
comment on column file_comments.id is '기본 키 (자동 증가)';
comment on column file_comments.file_id is '파일 (files.id)';
comment on column file_comments.user_id is '댓글 쓴 사람 (users.id)';
comment on column file_comments.content is '댓글 내용';
comment on column file_comments.created_at is '만든 시각';
comment on column file_comments.deleted_at is '삭제한 시각 (null 이면 삭제 안 됨)';

comment on table task_files is '할 일 카드와 파일 연결';
comment on column task_files.task_id is '할 일 카드 (tasks.id)';
comment on column task_files.file_id is '파일 (files.id)';

comment on table notifications is '알림 (알림 센터)';
comment on column notifications.id is '기본 키 (자동 증가)';
comment on column notifications.user_id is '알림 받는 회원 (users.id)';
comment on column notifications.team_id is '팀 (teams.id)';
comment on column notifications.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING';
comment on column notifications.title is '알림 제목';
comment on column notifications.body is '알림 내용';
comment on column notifications.link_url is '누르면 이동할 화면 주소';
comment on column notifications.read_at is '읽은 시각 (null 이면 안 읽음)';
comment on column notifications.created_at is '만든 시각';

comment on table notification_settings is '알림 종류별 받을 채널 (행이 없으면 기본값)';
comment on column notification_settings.user_id is '회원 (users.id)';
comment on column notification_settings.type is '알림 종류: MENTION, TASK, COMMIT, FILE, DEADLINE, MEETING';
comment on column notification_settings.site is '사이트 알림 받기';
comment on column notification_settings.email is '이메일 알림 받기';
comment on column notification_settings.push is '휴대폰 푸시 받기';

comment on table push_tokens is '휴대폰 푸시 토큰 (기기마다 하나)';
comment on column push_tokens.id is '기본 키 (자동 증가)';
comment on column push_tokens.user_id is '회원 (users.id)';
comment on column push_tokens.token is '기기 푸시 토큰 (중복 불가)';
comment on column push_tokens.platform is '기기 종류: ANDROID, IOS';
comment on column push_tokens.created_at is '만든 시각';
comment on column push_tokens.last_used_at is '마지막으로 푸시를 보낸 시각';

comment on table deadline_alerts_sent is '마감 알림 보낸 기록 (같은 알림 두 번 방지)';
comment on column deadline_alerts_sent.task_id is '할 일 카드 (tasks.id)';
comment on column deadline_alerts_sent.user_id is '알림 받은 회원 (users.id)';
comment on column deadline_alerts_sent.kind is '알림 시점: D1(하루 전), DDAY(당일)';
comment on column deadline_alerts_sent.sent_at is '보낸 시각';

comment on table github_repos is '팀에 연결된 GitHub 저장소 (팀당 1개)';
comment on column github_repos.id is '기본 키 (자동 증가)';
comment on column github_repos.team_id is '팀 (teams.id, 중복 불가)';
comment on column github_repos.owner is '저장소 주인 (GitHub 계정·조직 이름)';
comment on column github_repos.name is '저장소 이름';
comment on column github_repos.default_branch is '기본 브랜치';
comment on column github_repos.connected_by is '연결한 사람 = 리더 (users.id)';
comment on column github_repos.last_synced_at is '마지막으로 커밋을 불러온 시각';
comment on column github_repos.created_at is '만든 시각';

comment on table github_commits is 'GitHub 커밋';
comment on column github_commits.id is '기본 키 (자동 증가)';
comment on column github_commits.repo_id is '저장소 (github_repos.id)';
comment on column github_commits.sha is '커밋 해시 (저장소 안에서 중복 불가)';
comment on column github_commits.message is '커밋 메시지';
comment on column github_commits.author_user_id is '작성자 (users.id, Orbit 회원과 매칭될 때만)';
comment on column github_commits.author_name is 'GitHub 작성자 이름';
comment on column github_commits.branch is '브랜치';
comment on column github_commits.committed_at is '커밋한 시각';

comment on table commit_coauthors is '커밋 공동 작성자 (함께 편집한 팀원)';
comment on column commit_coauthors.commit_id is '커밋 (github_commits.id)';
comment on column commit_coauthors.user_id is '공동 작성자 (users.id)';
comment on column commit_coauthors.edited_lines is '편집한 줄 수';

comment on table commit_tasks is '커밋과 할 일 카드 연결 (커밋 메시지의 #번호)';
comment on column commit_tasks.commit_id is '커밋 (github_commits.id)';
comment on column commit_tasks.task_id is '할 일 카드 (tasks.id)';
comment on column commit_tasks.action is '연결 방식: REF(언급), CLOSE(카드 완료 처리)';

comment on table code_documents is '실시간 공동 편집 중인 코드 파일';
comment on column code_documents.id is '기본 키 (자동 증가)';
comment on column code_documents.team_id is '팀 (teams.id)';
comment on column code_documents.path is '파일 경로 (팀 안에서 중복 불가)';
comment on column code_documents.yjs_state is '동시 편집 상태 (Yjs 바이너리)';
comment on column code_documents.updated_by is '마지막으로 고친 사람 (users.id)';
comment on column code_documents.updated_at is '마지막으로 고친 시각';

comment on table code_edit_stats is '팀원별 하루 코드 편집량 (기여도용)';
comment on column code_edit_stats.document_id is '코드 파일 (code_documents.id)';
comment on column code_edit_stats.user_id is '편집한 회원 (users.id)';
comment on column code_edit_stats.day is '날짜';
comment on column code_edit_stats.lines_edited is '편집한 줄 수';

comment on table meetings is '회의';
comment on column meetings.id is '기본 키 (자동 증가)';
comment on column meetings.team_id is '팀 (teams.id)';
comment on column meetings.room_id is '회의 중 채팅방 (chat_rooms.id)';
comment on column meetings.title is '회의 제목';
comment on column meetings.scheduled_at is '예정 시각 (10분 전 알림)';
comment on column meetings.started_at is '실제 시작 시각';
comment on column meetings.ended_at is '끝난 시각';
comment on column meetings.created_by is '만든 사람 (users.id)';

comment on table meeting_participants is '회의 참가 기록 (들어오고 나간 시각)';
comment on column meeting_participants.id is '기본 키 (자동 증가)';
comment on column meeting_participants.meeting_id is '회의 (meetings.id)';
comment on column meeting_participants.user_id is '참가자 (users.id)';
comment on column meeting_participants.joined_at is '들어온 시각';
comment on column meeting_participants.left_at is '나간 시각';

comment on table meeting_recordings is '회의 녹음 파일';
comment on column meeting_recordings.id is '기본 키 (자동 증가)';
comment on column meeting_recordings.meeting_id is '회의 (meetings.id)';
comment on column meeting_recordings.storage_key is '저장 위치 (S3 키)';
comment on column meeting_recordings.duration_sec is '녹음 길이 (초)';
comment on column meeting_recordings.created_at is '만든 시각';

comment on table meeting_minutes is 'AI 회의록';
comment on column meeting_minutes.id is '기본 키 (자동 증가)';
comment on column meeting_minutes.meeting_id is '회의 (meetings.id, 중복 불가)';
comment on column meeting_minutes.transcript is '음성 인식 결과 전체';
comment on column meeting_minutes.summary is '정리한 결과: 결정 사항, 할 일 (JSON)';
comment on column meeting_minutes.model is '결과를 만든 AI 모델 이름';
comment on column meeting_minutes.created_at is '만든 시각';

comment on table ai_summaries is 'AI 대화 요약 (같은 구간은 다시 만들지 않고 재사용)';
comment on column ai_summaries.id is '기본 키 (자동 증가)';
comment on column ai_summaries.room_id is '채팅방 (chat_rooms.id)';
comment on column ai_summaries.user_id is '요약을 요청한 회원 (users.id)';
comment on column ai_summaries.from_message_id is '요약 시작 메시지 (chat_messages.id)';
comment on column ai_summaries.to_message_id is '요약 끝 메시지 (chat_messages.id)';
comment on column ai_summaries.format is '요약 형식 (템플릿별로 다름)';
comment on column ai_summaries.content is '요약 결과: 결정된 것, 논의 중인 것, 나에게 요청된 것 (JSON)';
comment on column ai_summaries.model is '결과를 만든 AI 모델 이름';
comment on column ai_summaries.created_at is '만든 시각';

comment on table ai_task_suggestions is 'AI 가 대화에서 뽑은 할 일 제안';
comment on column ai_task_suggestions.id is '기본 키 (자동 증가)';
comment on column ai_task_suggestions.team_id is '팀 (teams.id)';
comment on column ai_task_suggestions.source_message_id is '근거 메시지 (chat_messages.id)';
comment on column ai_task_suggestions.payload is '제안 내용: 제목, 담당자, 마감 (JSON)';
comment on column ai_task_suggestions.status is '상태: PENDING(대기), ACCEPTED(수락), REJECTED(거절)';
comment on column ai_task_suggestions.task_id is '수락해서 만든 카드 (tasks.id)';
comment on column ai_task_suggestions.decided_by is '수락·거절한 사람 (users.id)';
comment on column ai_task_suggestions.created_at is '만든 시각';

comment on table document_chunks is '자료 Q&A(RAG)용 문서 조각과 벡터';
comment on column document_chunks.id is '기본 키 (자동 증가)';
comment on column document_chunks.team_id is '팀 (teams.id, 검색은 항상 팀 안에서만)';
comment on column document_chunks.file_version_id is '원본 파일 버전 (file_versions.id)';
comment on column document_chunks.chunk_index is '파일 안 조각 순서 (0부터)';
comment on column document_chunks.content is '조각 내용 (텍스트)';
comment on column document_chunks.embedding is '임베딩 벡터 (1024차원, bge-m3)';
comment on column document_chunks.created_at is '만든 시각';

comment on table ai_qa_logs is '자료 Q&A 질문·답변 기록';
comment on column ai_qa_logs.id is '기본 키 (자동 증가)';
comment on column ai_qa_logs.team_id is '팀 (teams.id)';
comment on column ai_qa_logs.user_id is '질문한 회원 (users.id)';
comment on column ai_qa_logs.question is '질문';
comment on column ai_qa_logs.answer is '답변';
comment on column ai_qa_logs.sources is '답변 근거 파일 목록 (JSON)';
comment on column ai_qa_logs.model is '결과를 만든 AI 모델 이름';
comment on column ai_qa_logs.created_at is '만든 시각';

comment on table weekly_reports is '주간 진행 리포트';
comment on column weekly_reports.id is '기본 키 (자동 증가)';
comment on column weekly_reports.team_id is '팀 (teams.id)';
comment on column weekly_reports.week_start is '주 시작일 (팀 안에서 중복 불가)';
comment on column weekly_reports.content is '리포트 내용: 완료한 일, 밀린 일, 다음 마감 (JSON)';
comment on column weekly_reports.message_id is '팀 채팅에 올린 메시지 (chat_messages.id)';
comment on column weekly_reports.created_at is '만든 시각';

comment on table activity_logs is '활동 기록 (기여도 그래프의 재료)';
comment on column activity_logs.id is '기본 키 (자동 증가)';
comment on column activity_logs.team_id is '팀 (teams.id)';
comment on column activity_logs.user_id is '활동한 회원 (users.id)';
comment on column activity_logs.type is '활동 종류: CHAT, UPLOAD, TASK_DONE, VOTE, COMMIT, REVIEW, CODE_EDIT';
comment on column activity_logs.ref_type is '활동 대상 종류';
comment on column activity_logs.ref_id is '활동 대상의 id';
comment on column activity_logs.weight is '기여도 가중치 (할 일 완료·자료 기여가 더 큼)';
comment on column activity_logs.created_at is '만든 시각';

comment on table calendar_events is '직접 만든 일정 (마감·회의는 각 테이블에서 가져옴)';
comment on column calendar_events.id is '기본 키 (자동 증가)';
comment on column calendar_events.team_id is '팀 (teams.id)';
comment on column calendar_events.title is '일정 제목';
comment on column calendar_events.type is '일정 종류: MEETING, DEADLINE, GROUP_PLAN(MT 등 단체 일정), ETC';
comment on column calendar_events.starts_at is '시작 시각';
comment on column calendar_events.ends_at is '끝 시각';
comment on column calendar_events.all_day is '하루 종일 일정 여부';
comment on column calendar_events.location is '장소';
comment on column calendar_events.description is '설명';
comment on column calendar_events.created_by is '만든 사람 (users.id)';
comment on column calendar_events.created_at is '만든 시각';

comment on table calendar_event_attendees is '일정 참석 여부';
comment on column calendar_event_attendees.event_id is '일정 (calendar_events.id)';
comment on column calendar_event_attendees.user_id is '회원 (users.id)';
comment on column calendar_event_attendees.rsvp is '참석 응답: YES, NO, MAYBE (null 이면 아직 응답 안 함)';

comment on table market_profiles is '마켓 프로필 (개인 또는 팀)';
comment on column market_profiles.id is '기본 키 (자동 증가)';
comment on column market_profiles.owner_type is '프로필 주인 종류: USER(개인), TEAM(팀)';
comment on column market_profiles.user_id is '개인 프로필의 주인 (users.id)';
comment on column market_profiles.team_id is '팀 프로필의 팀 (teams.id, 팀당 1개)';
comment on column market_profiles.headline is '한 줄 소개';
comment on column market_profiles.bio is '자기소개';
comment on column market_profiles.is_public is '마켓에 공개 여부';
comment on column market_profiles.created_at is '만든 시각';

comment on table portfolios is '포트폴리오로 공개한 프로젝트';
comment on column portfolios.id is '기본 키 (자동 증가)';
comment on column portfolios.profile_id is '마켓 프로필 (market_profiles.id)';
comment on column portfolios.team_id is '공개한 프로젝트 = 팀 (teams.id)';
comment on column portfolios.visibility is '공개 범위: RESULT(결과물만), PROCESS(과정까지)';
comment on column portfolios.consent_at is '팀원·교수 공개 동의를 받은 시각';
comment on column portfolios.created_at is '만든 시각';

comment on table services is '판매하는 서비스';
comment on column services.id is '기본 키 (자동 증가)';
comment on column services.profile_id is '판매자 프로필 (market_profiles.id)';
comment on column services.title is '서비스 이름';
comment on column services.category is '분야';
comment on column services.description is '설명';
comment on column services.created_at is '만든 시각';

comment on table service_packages is '서비스 가격 패키지 (3단)';
comment on column service_packages.id is '기본 키 (자동 증가)';
comment on column service_packages.service_id is '서비스 (services.id)';
comment on column service_packages.tier is '등급: BASIC, STANDARD, PREMIUM';
comment on column service_packages.price is '가격 (원)';
comment on column service_packages.days is '작업 기간 (일)';
comment on column service_packages.revisions is '무료 수정 횟수';
comment on column service_packages.description is '패키지 설명';

comment on table client_requests is '의뢰인이 올린 공개 의뢰';
comment on column client_requests.id is '기본 키 (자동 증가)';
comment on column client_requests.client_id is '의뢰인 (users.id)';
comment on column client_requests.title is '의뢰 제목';
comment on column client_requests.description is '의뢰 내용';
comment on column client_requests.category is '분야';
comment on column client_requests.budget_type is '예산 방식: FIXED(금액 고정), RANGE(범위), QUOTE(견적 받기)';
comment on column client_requests.budget_min is '최소 예산 (원)';
comment on column client_requests.budget_max is '최대 예산 (원)';
comment on column client_requests.scope is '지원 범위: ALL(누구나), VERIFIED_ONLY(인증 팀만)';
comment on column client_requests.ai_review is 'AI 의뢰 점검 결과: 예상 기간, 빠진 요구사항 (JSON)';
comment on column client_requests.status is '상태: OPEN(모집 중), CLOSED(마감), AWARDED(팀 결정됨)';
comment on column client_requests.created_at is '만든 시각';

comment on table request_applications is '의뢰에 지원한 기록';
comment on column request_applications.id is '기본 키 (자동 증가)';
comment on column request_applications.request_id is '의뢰 (client_requests.id)';
comment on column request_applications.profile_id is '지원한 프로필 (market_profiles.id)';
comment on column request_applications.price is '제안 금액 (원)';
comment on column request_applications.days is '제안 기간 (일)';
comment on column request_applications.revisions is '무료 수정 횟수';
comment on column request_applications.message is '지원 메시지';
comment on column request_applications.status is '상태: PENDING, ACCEPTED, REJECTED, WITHDRAWN(지원 취소)';
comment on column request_applications.created_at is '만든 시각';

comment on table contracts is '외주 계약 = 외주 진행 프로젝트';
comment on column contracts.id is '기본 키 (자동 증가)';
comment on column contracts.client_id is '의뢰인 (users.id)';
comment on column contracts.profile_id is '작업자 프로필 (market_profiles.id)';
comment on column contracts.team_id is '외주를 진행하는 팀 (teams.id)';
comment on column contracts.source is '시작 경로: PACKAGE(서비스 구매), REQUEST(공개 의뢰), EXTERNAL(외부 사이트)';
comment on column contracts.request_id is '공개 의뢰에서 시작했으면 그 의뢰 (client_requests.id)';
comment on column contracts.package_id is '서비스 구매로 시작했으면 그 패키지 (service_packages.id)';
comment on column contracts.total_amount is '총 계약 금액 (원)';
comment on column contracts.status is '상태: PENDING_PAYMENT(결제 대기), IN_PROGRESS, COMPLETED, CANCELLED, DISPUTED(분쟁)';
comment on column contracts.created_at is '만든 시각';

comment on table milestones is '계약 단계 (단계마다 납품·승인·정산)';
comment on column milestones.id is '기본 키 (자동 증가)';
comment on column milestones.contract_id is '계약 (contracts.id)';
comment on column milestones.title is '단계 이름';
comment on column milestones.ratio_pct is '정산 비율 (%)';
comment on column milestones.due_date is '납품 기한';
comment on column milestones.status is '상태: WAITING(진행 중), SUBMITTED(납품함), APPROVED(승인), REVISION(수정 요청)';
comment on column milestones.submitted_at is '납품한 시각';
comment on column milestones.approved_at is '의뢰인이 승인한 시각';

comment on table payments is '안전결제 기록';
comment on column payments.id is '기본 키 (자동 증가)';
comment on column payments.contract_id is '계약 (contracts.id)';
comment on column payments.amount is '결제 금액 (원)';
comment on column payments.pg_tid is 'PG사 거래 번호';
comment on column payments.status is '상태: READY, PAID, REFUNDED, FAILED';
comment on column payments.paid_at is '결제한 시각';

comment on table settlements is '단계별 정산 (승인된 단계 비율만큼)';
comment on column settlements.id is '기본 키 (자동 증가)';
comment on column settlements.milestone_id is '정산한 단계 (milestones.id, 중복 불가)';
comment on column settlements.amount is '정산 금액 (원)';
comment on column settlements.settled_at is '정산한 시각';

comment on table revenue_shares is '정산금 팀원 분배';
comment on column revenue_shares.settlement_id is '정산 (settlements.id)';
comment on column revenue_shares.user_id is '받는 팀원 (users.id)';
comment on column revenue_shares.amount is '받는 금액 (원)';

comment on table reviews is '의뢰인 후기 (계약당 1개, 승인 후에만 작성)';
comment on column reviews.id is '기본 키 (자동 증가)';
comment on column reviews.contract_id is '계약 (contracts.id, 중복 불가)';
comment on column reviews.client_id is '후기를 쓴 의뢰인 (users.id)';
comment on column reviews.rating is '별점 (1~5)';
comment on column reviews.content is '후기 내용';
comment on column reviews.created_at is '만든 시각';
```
