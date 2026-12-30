package com.orbit.github;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * GitHub API 가 실패했을 때. HTTP 상태(status)를 같이 들고 있어서 "없음(404)"·"권한 없음(403)" 같은 경우를 골라 처리할 수 있어요.
 * 따로 잡지 않으면 GlobalExceptionHandler 가 다른 BusinessException 처럼 실패 응답으로 바꿔요.
 */
public class GitHubException extends BusinessException {

    private final int status;

    public GitHubException(int status, String message) {
        super(status == 401 ? ErrorCode.GITHUB_TOKEN_INVALID : ErrorCode.GITHUB_FAILED,
                status == 401 ? ErrorCode.GITHUB_TOKEN_INVALID.message() : message);
        this.status = status;
    }

    /** GitHub 응답 상태. 연결 자체가 안 됐으면 0 */
    public int status() {
        return status;
    }

    public boolean notFound() {
        return status == 404;
    }
}
