package com.orbit.cloud;

/**
 * 문서 화면에서 글을 저장했다는 알림. 저장 트랜잭션 안에서 보내요.
 * 자동 저장이라 자주 와요. AI 자료 요약은 새로 요약하지 않고, 있던 요약을 예전 것으로만 표시해요.
 */
public record CloudFileEdited(long teamId, long fileId, long versionId) {
}
