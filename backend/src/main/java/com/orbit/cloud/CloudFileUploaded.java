package com.orbit.cloud;

/**
 * 파일(또는 새 버전)이 올라갔다는 알림. 업로드 트랜잭션 안에서 보내요.
 * AI 자료 요약(com.orbit.ai.FileAiService)이 받아서 요약 대기열에 넣어요.
 * 클라우드는 AI 를 몰라도 되게 이벤트로만 알려요.
 */
public record CloudFileUploaded(long teamId, long fileId, long versionId, String fileName, long sizeBytes) {
}
