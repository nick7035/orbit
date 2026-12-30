package com.orbit.common.error;

import org.springframework.http.HttpStatus;

/**
 * 에러 목록. 새 에러가 필요하면 자기 영역 칸에 한 줄 추가하고
 * {@code throw new BusinessException(ErrorCode.XXX);} 로 던지세요.
 *
 * 메시지는 화면에 그대로 보여 줄 수 있게 사용자 말투로 써요.
 */
public enum ErrorCode {

    // ── 공통 ──────────────────────────────────────────────
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 다시 확인해 주세요"),
    INVALID_JSON(HttpStatus.BAD_REQUEST, "요청 내용을 읽을 수 없어요. JSON 형식을 확인해 주세요"),
    UPLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "파일이 너무 커서 올릴 수 없어요"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요해요"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없어요"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없어요"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식이에요"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버에 문제가 생겼어요. 잠시 후 다시 시도해 주세요"),

    // ── 주간 리포트 ───────────────────────────────────────
    REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "리포트를 찾을 수 없어요"),

    // ── 회원 (A) ─────────────────────────────────────────
    EMAIL_DUPLICATED(HttpStatus.CONFLICT, "이미 가입된 이메일이에요"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원을 찾을 수 없어요"),
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 맞지 않아요"),
    LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "로그인을 너무 많이 시도했어요. 10분 뒤 다시 해 주세요"),
    APP_LOGIN_EXPIRED(HttpStatus.BAD_REQUEST, "앱으로 로그인을 넘기지 못했어요. 앱에서 로그인해 주세요"),
    APP_LOGIN_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "앱을 너무 자주 열었어요. 잠시 뒤에 다시 해 주세요"),
    WRONG_PASSWORD(HttpStatus.BAD_REQUEST, "현재 비밀번호가 맞지 않아요"),
    SAME_PASSWORD(HttpStatus.BAD_REQUEST, "지금 쓰는 비밀번호와 다른 비밀번호를 입력해 주세요"),
    PASSWORD_CHANGE_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "비밀번호 바꾸기를 너무 많이 시도했어요. 10분 뒤에 다시 해 주세요"),
    ACCOUNT_LEAVE_BLOCKED(HttpStatus.CONFLICT, "아직 정리할 것이 남아 있어서 탈퇴할 수 없어요"),
    ACCOUNT_LEAVE_NOT_READY(HttpStatus.BAD_REQUEST, "회원 탈퇴는 아직 준비 중이에요"),
    ACCOUNT_LEAVE_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "탈퇴를 너무 많이 시도했어요. 10분 뒤에 다시 해 주세요"),
    EMAIL_VERIFICATION_NOT_READY(HttpStatus.BAD_REQUEST, "이메일 인증이 아직 준비되지 않았어요"),
    EMAIL_CODE_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "방금 코드를 보냈어요. 잠시 뒤에 다시 받아 주세요"),
    EMAIL_CODE_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "인증 메일을 너무 많이 요청했어요. 잠시 뒤에 다시 해 주세요"),
    EMAIL_CODE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "오늘 보낼 수 있는 인증 메일을 모두 썼어요. 내일 다시 해 주세요"),
    EMAIL_CODE_FORMAT(HttpStatus.BAD_REQUEST, "메일로 받은 인증 코드 6자리를 입력해 주세요"),
    EMAIL_CODE_EXPIRED(HttpStatus.BAD_REQUEST, "인증 코드가 만료됐어요. 코드를 다시 받아 주세요"),
    EMAIL_CODE_LOCKED(HttpStatus.BAD_REQUEST, "여러 번 틀려서 이 코드는 쓸 수 없어요. 코드를 다시 받아 주세요"),
    EMAIL_CODE_WRONG(HttpStatus.BAD_REQUEST, "인증 코드가 맞지 않아요"),
    MAIL_SEND_FAILED(HttpStatus.BAD_GATEWAY, "인증 메일을 보내지 못했어요. 1분 뒤에 다시 받아 주세요"),

    // ── 팀·템플릿 (B) ────────────────────────────────────
    TEAM_NOT_FOUND(HttpStatus.NOT_FOUND, "팀을 찾을 수 없어요"),
    NOT_TEAM_MEMBER(HttpStatus.FORBIDDEN, "이 팀의 팀원이 아니에요"),
    LEADER_ONLY(HttpStatus.FORBIDDEN, "팀장만 할 수 있어요"),
    TEMPLATE_NOT_FOUND(HttpStatus.BAD_REQUEST, "없는 템플릿이에요"),
    TEAM_HAS_MEMBERS(HttpStatus.CONFLICT, "다른 팀원이 있는 팀은 지울 수 없어요. 대신 보관하면 언제든 다시 꺼낼 수 있어요"),
    TEAM_SLUG_INVALID(HttpStatus.BAD_REQUEST, "팀 주소는 영어 소문자·숫자·하이픈으로 3~30자예요"),
    TEAM_SLUG_RESERVED(HttpStatus.BAD_REQUEST, "쓸 수 없는 주소예요"),
    TEAM_SLUG_TAKEN(HttpStatus.CONFLICT, "이미 다른 팀이 쓰는 주소예요"),

    // ── 팀원 관리 (C) ────────────────────────────────────
    TEAM_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "팀원을 찾을 수 없어요"),
    CANNOT_KICK(HttpStatus.FORBIDDEN, "이 팀원을 내보낼 권한이 없어요"),
    INVALID_ROLE(HttpStatus.BAD_REQUEST, "역할은 관리자(MANAGER) 또는 팀원(MEMBER) 중에서 골라 주세요"),
    CANNOT_CHANGE_OWN_ROLE(HttpStatus.BAD_REQUEST, "자기 역할은 바꿀 수 없어요. 팀장을 넘기려면 팀장 넘기기를 써 주세요"),
    LEADER_CANNOT_LEAVE(HttpStatus.BAD_REQUEST, "팀장은 관리자 중 한 명에게 팀장을 넘겨야 나갈 수 있어요"),
    NO_MANAGER_TO_HAND_OVER(HttpStatus.BAD_REQUEST, "팀장을 넘길 관리자가 없어요. 먼저 팀원 한 명을 관리자로 지정해 주세요"),
    NEW_LEADER_MUST_BE_MANAGER(HttpStatus.BAD_REQUEST, "나가기 전에는 관리자에게만 팀장을 넘길 수 있어요"),
    LEADER_CONFIRM_MISMATCH(HttpStatus.BAD_REQUEST, "확인용 이름이 맞지 않아요. 넘겨받을 팀원의 이름을 정확히 입력해 주세요"),

    // ── 가입 신청 (C) ────────────────────────────────────
    MANAGER_ONLY(HttpStatus.FORBIDDEN, "팀장 또는 관리자만 할 수 있어요"),
    ALREADY_TEAM_MEMBER(HttpStatus.CONFLICT, "이미 참여 중인 팀이에요"),
    JOIN_REQUEST_ALREADY_PENDING(HttpStatus.CONFLICT, "이미 가입 신청을 보냈어요. 수락을 기다려 주세요"),
    JOIN_REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "가입 신청을 찾을 수 없어요"),
    JOIN_REQUEST_ALREADY_REVIEWED(HttpStatus.CONFLICT, "이미 처리된 가입 신청이에요"),
    JOIN_QR_NOT_FOUND(HttpStatus.NOT_FOUND, "쓸 수 없는 QR 이에요"),
    JOIN_QR_EXPIRED(HttpStatus.GONE, "바로 가입할 수 없는 QR 이에요"),
    PHONE_PASS_WIFI_ONLY(HttpStatus.FORBIDDEN, "허용된 와이파이에서만 휴대폰을 등록할 수 있어요"),
    PHONE_PASS_FULL(HttpStatus.CONFLICT, "휴대폰은 3대까지 등록할 수 있어요. 안 쓰는 휴대폰을 끊어 주세요"),
    PUSH_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "너무 자주 했어요. 잠시 뒤에 다시 해 주세요"),
    PLACE_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "장소를 너무 많이 찾았어요. 잠시 뒤에 다시 해 주세요"),
    JOIN_QR_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "너무 자주 했어요. 잠시 뒤에 다시 해 주세요"),
    TEAM_ARCHIVED_NO_JOIN(HttpStatus.CONFLICT, "보관한 팀이라 새 팀원을 받지 않아요"),
    TEAM_ARCHIVED_NO_QR(HttpStatus.CONFLICT, "보관한 팀은 가입 QR 을 만들 수 없어요"),
    WORKSPACE_NO_QR(HttpStatus.CONFLICT, "외주 작업공간은 가입 QR 을 만들 수 없어요"),

    // ── 할 일 보드 (D) ───────────────────────────────────
    TASK_NOT_FOUND(HttpStatus.NOT_FOUND, "할 일 카드를 찾을 수 없어요"),
    TASK_COLUMN_NOT_FOUND(HttpStatus.NOT_FOUND, "보드 칸을 찾을 수 없어요"),
    ASSIGNEE_NOT_TEAM_MEMBER(HttpStatus.BAD_REQUEST, "담당자는 이 팀의 팀원 중에서 골라 주세요"),
    TASK_MANAGER_ONLY(HttpStatus.FORBIDDEN, "할 일 배정과 검토는 팀장·관리자만 할 수 있어요"),
    TASK_ASSIGNEE_ONLY(HttpStatus.FORBIDDEN, "이 할 일의 담당자만 할 수 있어요"),
    TASK_SELF_REVIEW(HttpStatus.FORBIDDEN, "내가 맡은 일은 다른 팀장·관리자가 검토해요"),
    TASK_WRONG_STAGE(HttpStatus.CONFLICT, "지금 단계에서는 할 수 없어요. 그 사이 바뀌었을 수 있으니 새로고침해 주세요"),
    TASK_CHANGED(HttpStatus.CONFLICT, "그 사이 다른 사람이 같은 칸을 고쳤어요. 바뀐 내용을 확인하고 다시 저장해 주세요"),
    TASK_SUBMISSION_CHANGED(HttpStatus.CONFLICT, "그 사이 담당자가 다시 제출했어요. 새로 낸 내용을 확인하고 다시 검토해 주세요"),
    TASK_BAD_FILE(HttpStatus.BAD_REQUEST, "첨부 파일을 찾을 수 없어요. 이 팀 클라우드에 올린 파일만 붙일 수 있어요"),
    TASK_BAD_DATES(HttpStatus.BAD_REQUEST, "시작일은 마감일보다 늦을 수 없어요"),
    TASK_CHECKLIST_FORBIDDEN(HttpStatus.FORBIDDEN, "체크리스트는 담당자와 팀장·관리자만 고칠 수 있어요"),
    TASK_CHECKLIST_NOT_FOUND(HttpStatus.NOT_FOUND, "체크리스트 항목을 찾을 수 없어요"),
    TASK_COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "댓글을 찾을 수 없어요"),
    TASK_COMMENT_FORBIDDEN(HttpStatus.FORBIDDEN, "내가 쓴 댓글만 고칠 수 있어요 (지우기는 팀장·관리자도 돼요)"),
    TASK_BAD_LINK(HttpStatus.BAD_REQUEST, "링크는 http:// · https:// 주소나 / 로 시작하는 Orbit 주소만 붙일 수 있어요"),

    CLOUD_ZIP_BUSY(HttpStatus.TOO_MANY_REQUESTS, "지금 다른 폴더를 묶고 있어요. 잠시 뒤에 다시 해 주세요."),

    // ── AI ───────────────────────────────────────────────
    AI_SERVER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI 서버가 꺼져 있어요. '6_AI 서버 실행.bat' 으로 켜 주세요"),
    AI_FAILED(HttpStatus.BAD_GATEWAY, "AI 요약에 실패했어요. 잠시 후 다시 시도해 주세요"),
    AI_NO_NEW_MESSAGES(HttpStatus.BAD_REQUEST, "지난 요약 이후 새 메시지가 없어요"),
    AI_SUGGESTION_NOT_FOUND(HttpStatus.NOT_FOUND, "할 일 제안을 찾을 수 없어요"),
    AI_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "AI 를 너무 자주 불렀어요. 잠시 후 다시 시도해 주세요"),
    AI_NOTHING_TO_READ(HttpStatus.BAD_REQUEST, "AI 에게 보여 줄 변경이 없어요"),
    AI_SUGGESTION_DECIDED(HttpStatus.CONFLICT, "이미 수락하거나 거절한 제안이에요"),
    AI_FILE_NOT_FOUND(HttpStatus.NOT_FOUND, "파일을 찾을 수 없어요"),
    AI_FILE_TRASHED(HttpStatus.BAD_REQUEST, "휴지통에 있는 파일은 요약할 수 없어요"),
    AI_FILE_SUMMARY_OFF(HttpStatus.FORBIDDEN, "팀 설정에서 자료 자동 요약이 꺼져 있어요"),
    AI_FILE_SUMMARY_BUSY(HttpStatus.CONFLICT, "지금 요약하고 있어요. 잠시만 기다려 주세요"),
    AI_FILE_SUMMARY_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "방금 요약했어요. 1분 뒤에 다시 시도해 주세요"),
    AI_FILE_SUMMARY_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE,
            "DB 에 자료 요약 칸이 아직 없어요. V21__file_ai_summary.sql 마이그레이션을 먼저 실행해 주세요"),

    // ── 실시간 코딩 ─────────────────────────────────────────
    CODE_FILE_NOT_FOUND(HttpStatus.NOT_FOUND, "코드 파일을 찾을 수 없어요"),
    CODE_PATH_INVALID(HttpStatus.BAD_REQUEST, "파일 경로가 올바르지 않아요. 예: src/App.jsx (.., 맨 앞 /, \\ 는 쓸 수 없어요)"),
    CODE_PATH_EXISTS(HttpStatus.CONFLICT, "같은 경로의 파일이 이미 있어요"),
    CODE_FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "파일이 너무 커요 (최대 1MB)"),
    LIVE_STALE(HttpStatus.CONFLICT, "다른 사람이 파일을 새로 불러왔어요. 최신 내용으로 다시 맞출게요"),
    // ── GitHub 연동 ────────────────────────────────────────
    GITHUB_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "GitHub 연결 설정이 아직 없어요. .env 에 GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET 을 넣어 주세요"),
    GITHUB_NOT_CONNECTED(HttpStatus.BAD_REQUEST, "먼저 내 정보에서 GitHub 계정을 연결해 주세요"),
    GITHUB_TOKEN_INVALID(HttpStatus.BAD_REQUEST, "GitHub 연결이 끊겼어요. 내 정보에서 GitHub 계정을 다시 연결해 주세요"),
    GITHUB_OAUTH_FAILED(HttpStatus.BAD_REQUEST, "GitHub 연결에 실패했어요. 다시 시도해 주세요"),
    GITHUB_FAILED(HttpStatus.BAD_GATEWAY, "GitHub 요청에 실패했어요. 잠시 후 다시 시도해 주세요"),
    GITHUB_REPO_NOT_FOUND(HttpStatus.NOT_FOUND, "GitHub 저장소를 찾을 수 없어요. 이름(소유자/저장소)과 내 계정의 접근 권한을 확인해 주세요"),
    REPO_NOT_FOUND(HttpStatus.NOT_FOUND, "팀에 연결된 저장소를 찾을 수 없어요"),
    REPO_ALREADY_CONNECTED(HttpStatus.CONFLICT, "이미 연결한 저장소예요"),
    GITHUB_NO_PUSH(HttpStatus.FORBIDDEN, "이 저장소에 올릴(push) 권한이 없어요. 팀 설정에서 협업자 초대를 확인해 주세요"),
    GITHUB_AHEAD(HttpStatus.CONFLICT, "GitHub 에 새 커밋이 있어요. 먼저 '불러오기'로 받은 뒤 다시 커밋해 주세요"),
    GITHUB_EMPTY_REPO(HttpStatus.CONFLICT, "빈 저장소예요. GitHub 에서 README 파일을 하나 만든 뒤 다시 시도해 주세요"),
    NOTHING_TO_COMMIT(HttpStatus.BAD_REQUEST, "커밋할 변경이 없어요"),
    BRANCH_PROTECTED(HttpStatus.FORBIDDEN, "보호 브랜치에는 직접 커밋·편집할 수 없어요. 새 브랜치를 만들어 작업한 뒤 PR 로 합쳐 주세요"),
    BRANCH_NAME_INVALID(HttpStatus.BAD_REQUEST, "브랜치 이름이 올바르지 않아요. 예: feature/login (영어 소문자·숫자·-·/)"),
    BRANCH_EXISTS(HttpStatus.CONFLICT, "같은 이름의 브랜치가 이미 있어요"),
    BRANCH_NOT_FOUND(HttpStatus.NOT_FOUND, "GitHub 에 그 브랜치가 없어요"),
    CODE_UNCOMMITTED(HttpStatus.CONFLICT, "커밋하지 않은 변경이 있어요. 먼저 커밋한 뒤 PR 을 만들어 주세요"),
    PR_NOT_FOUND(HttpStatus.NOT_FOUND, "PR 을 찾을 수 없어요"),
    PR_NOT_MERGEABLE(HttpStatus.CONFLICT, "지금은 합칠 수 없는 PR 이에요. 충돌이 있거나 GitHub 이 아직 확인 중이에요"),
    PR_CHANGED(HttpStatus.CONFLICT, "PR 을 보는 동안 새 커밋이 올라왔어요. 바뀐 내용을 다시 확인한 뒤 합쳐 주세요"),
    PR_EXISTS(HttpStatus.CONFLICT, "이 브랜치로 열린 PR 이 이미 있어요"),
    CODE_CHANGES_MOVED(HttpStatus.CONFLICT, "고르는 동안 바뀐 파일이 있어요. 목록을 다시 확인해 주세요"),
    CODE_NOT_SYNCED(HttpStatus.CONFLICT, "GitHub 의 최신 내용을 여기로 받지 못한 파일이 있어요"),
    CODE_CONFLICT_UNRESOLVED(HttpStatus.CONFLICT, "충돌 표시(<<<<<<<)가 남은 파일이 있어요. 정리한 뒤 커밋해 주세요"),
    // ── 알림 ─────────────────────────────────────────────
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "알림을 찾을 수 없어요"),
    INVALID_QUIET_HOURS(HttpStatus.BAD_REQUEST, "방해 금지 시간을 다시 확인해 주세요"),
    // ── 마켓 약관 ─────────────────────────────────────────
    MARKET_TERMS_REQUIRED(HttpStatus.FORBIDDEN, "마켓 약관에 동의한 뒤 쓸 수 있어요. 마켓에 들어가 약관을 확인해 주세요"),
    MARKET_TERMS_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "지금은 약관 동의를 저장할 수 없어요. 잠시 뒤 다시 시도해 주세요"),
    // ── 외주 진행·결제 (마켓 C) ───────────────────────────────
    MARKET_ADMIN_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "처리 기록을 남길 표가 아직 DB 에 없어서 지금은 보기만 할 수 있어요"),
    MARKET_REPORT_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "신고를 저장할 표가 아직 DB 에 없어서 지금은 접수할 수 없어요"),
    MARKET_REPORT_STATE(HttpStatus.CONFLICT, "이미 처리한 신고예요"),
    MARKET_INQUIRY_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "문의를 저장할 표가 아직 DB 에 없어서 지금은 접수할 수 없어요"),
    MARKET_INQUIRY_STATE(HttpStatus.CONFLICT, "이미 답변한 문의예요"),
    CONTRACT_NOT_FOUND(HttpStatus.NOT_FOUND, "외주 프로젝트를 찾을 수 없어요"),
    MARKET_PROFILE_NOT_FOUND(HttpStatus.NOT_FOUND, "마켓 프로필을 찾을 수 없어요"),
    // ── 의뢰·소통 (마켓 B) ────────────────────────────────
    NOT_PROFILE_MEMBER(HttpStatus.FORBIDDEN, "이 마켓 프로필로 활동할 권한이 없어요"),
    REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "의뢰를 찾을 수 없어요"),
    REQUEST_OWNER_ONLY(HttpStatus.FORBIDDEN, "의뢰를 올린 사람만 할 수 있어요"),
    REQUEST_NOT_OPEN(HttpStatus.CONFLICT, "견적이 마감된 의뢰예요"),
    REQUEST_RECRUIT_ENDED(HttpStatus.CONFLICT, "견적 기간이 끝난 의뢰예요. 의뢰인이 견적 마감일을 늘리면 다시 견적을 보낼 수 있어요"),
    REQUEST_ATTACHMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "첨부 파일을 찾을 수 없어요"),
    APPLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "견적을 찾을 수 없어요"),
    ALREADY_APPLIED(HttpStatus.CONFLICT, "이미 이 의뢰에 견적을 보냈어요"),
    APPLY_OWN_REQUEST(HttpStatus.BAD_REQUEST, "내 의뢰에는 견적을 보낼 수 없어요"),
    APPLY_VERIFIED_ONLY(HttpStatus.FORBIDDEN, "인증 이력이 있는 전문가만 견적을 보낼 수 있는 의뢰예요. 외주를 완료하거나 포트폴리오를 공개하면 견적을 보낼 수 있어요"),
    APPLY_INVITED_ONLY(HttpStatus.FORBIDDEN, "의뢰를 받은 전문가만 견적을 보낼 수 있어요"),
    PROFILE_NOT_AVAILABLE(HttpStatus.BAD_REQUEST, "이 프로필은 지금 '의뢰 받지 않음' 상태예요. 마켓 프로필에서 의뢰 가능으로 바꿔 주세요"),
    APPLICATION_DECIDED(HttpStatus.CONFLICT, "이미 결정됐거나 취소된 견적이에요"),
    MILESTONE_RATIO_INVALID(HttpStatus.BAD_REQUEST, "단계 비율을 모두 더하면 100 이 되어야 해요"),
    THREAD_NOT_FOUND(HttpStatus.NOT_FOUND, "대화방을 찾을 수 없어요"),
    THREAD_SELF(HttpStatus.BAD_REQUEST, "내 프로필에는 문의할 수 없어요"),
    QUOTE_NOT_FOUND(HttpStatus.NOT_FOUND, "견적을 찾을 수 없어요"),
    QUOTE_NOT_OPEN(HttpStatus.CONFLICT, "이미 처리됐거나 기한이 지난 견적이에요"),
    WORKER_ONLY(HttpStatus.FORBIDDEN, "전문가만 할 수 있어요"),
    CLIENT_ONLY(HttpStatus.FORBIDDEN, "의뢰인만 할 수 있어요"),
    INBOX_NOT_FOUND(HttpStatus.NOT_FOUND, "들어온 의뢰를 찾을 수 없어요"),
    CONTRACT_INVALID(HttpStatus.BAD_REQUEST, "외주 정보를 다시 확인해 주세요"),
    CONTRACT_SELF(HttpStatus.BAD_REQUEST, "내 프로필(우리 팀)에는 맡길 수 없어요"),
    MARKET_NOT_AVAILABLE(HttpStatus.CONFLICT, "지금은 의뢰를 받지 않는 전문가예요"),
    WITHDRAW_INVALID(HttpStatus.BAD_REQUEST, "출금 정보를 다시 확인해 주세요"),
    CONTRACT_STATE(HttpStatus.CONFLICT, "지금 상태에서는 할 수 없어요"),
    CONTRACT_CLIENT_ONLY(HttpStatus.FORBIDDEN, "의뢰인만 할 수 있어요"),
    CONTRACT_WORKER_ONLY(HttpStatus.FORBIDDEN, "전문가만 할 수 있어요"),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "결제 정보를 찾을 수 없어요"),
    MILESTONE_NOT_FOUND(HttpStatus.NOT_FOUND, "단계를 찾을 수 없어요"),
    MILESTONE_ORDER(HttpStatus.CONFLICT, "앞 단계가 확정된 뒤에 작업물을 보낼 수 있어요"),
    REVIEW_EXISTS(HttpStatus.CONFLICT, "이미 리뷰를 남겼어요"),
    REVIEW_NOT_YET(HttpStatus.CONFLICT, "외주가 끝난 뒤에 리뷰를 남길 수 있어요"),

    // 할 일 타임라인
    TIMELINE_MILESTONE_NOT_FOUND(HttpStatus.NOT_FOUND, "단계를 찾을 수 없어요"),
    TIMELINE_LINK_CYCLE(HttpStatus.CONFLICT, "선행 작업이 돌고 돌아 자기 자신에게 이어져요. 다른 할 일을 골라 주세요"),

    // 팀 캘린더
    CALENDAR_BAD_RANGE(HttpStatus.BAD_REQUEST, "캘린더 기간을 다시 확인해 주세요 (최대 100일)"),
    CALENDAR_BAD_TIME(HttpStatus.BAD_REQUEST, "끝 시각은 시작 시각보다 뒤여야 하고, 일정은 60일까지예요"),
    CALENDAR_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "일정을 찾을 수 없어요"),
    CALENDAR_EVENT_CHANGED(HttpStatus.CONFLICT, "그 사이 다른 사람이 이 일정을 고쳤어요. 바뀐 내용을 확인하고 다시 해 주세요"),
    CALENDAR_EVENT_FORBIDDEN(HttpStatus.FORBIDDEN, "일정은 만든 사람이나 팀장·관리자만 고칠 수 있어요"),

    // ── 1:1 대화 ──────────────────────────────────────────
    DM_SELF(HttpStatus.BAD_REQUEST, "나와는 대화할 수 없어요"),
    DM_NOT_TEAMMATE(HttpStatus.FORBIDDEN, "이 프로젝트의 팀원이 아니어서 보낼 수 없어요"),
    DM_TOO_MANY(HttpStatus.TOO_MANY_REQUESTS, "메시지를 너무 빨리 보내고 있어요. 잠시 후 다시 보내 주세요"),
    DM_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "1:1 대화는 아직 준비 중이에요"),

    // ── 커뮤니티 ──────────────────────────────────────────
    COMMUNITY_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "커뮤니티는 아직 준비 중이에요"),
    COMMUNITY_EDIT_CONFLICT(HttpStatus.CONFLICT, "다른 곳에서 먼저 고친 글이에요. 새로고침해서 확인해 주세요"),
    COMMUNITY_NICKNAME_REQUIRED(HttpStatus.CONFLICT, "먼저 닉네임을 정해 주세요"),
    COMMUNITY_NICKNAME_TAKEN(HttpStatus.CONFLICT, "이미 다른 사람이 쓰는 닉네임이에요"),
    COMMUNITY_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "너무 자주 했어요. 잠시 뒤에 다시 해 주세요"),
    COMMUNITY_SECRET_FOUND(HttpStatus.BAD_REQUEST, "비밀 키로 보이는 값이 있어서 올릴 수 없어요"),
    COMMUNITY_SECRET_UNSURE(HttpStatus.BAD_REQUEST, "비밀번호나 키, 개인정보일 수 있는 값이 있어요. 확인하고 체크해 주세요"),
    COMMUNITY_CONTEST_CLOSED(HttpStatus.CONFLICT, "지금은 낼 수 없는 콘테스트예요"),
    COMMUNITY_CONTEST_ENTERED(HttpStatus.CONFLICT, "이미 낸 참가작이 있어요"),
    ;

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
