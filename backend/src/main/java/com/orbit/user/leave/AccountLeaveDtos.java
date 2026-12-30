package com.orbit.user.leave;

import java.util.List;

import com.orbit.common.validation.MaxUtf8Bytes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 회원 탈퇴 요청 · 응답 */
public final class AccountLeaveDtos {

    private AccountLeaveDtos() {
    }

    /** 탈퇴 사유. DB 의 검사(V97)와 화면(LeaveAccount.jsx)도 같이 맞춰요 */
    public enum Reason {
        RARELY_USED, HARD_TO_USE, MISSING_FEATURE, ERRORS, OTHER_SERVICE, PRIVACY, REJOIN, OTHER
    }

    /** 탈퇴를 막는 이유의 종류 */
    public enum BlockKind {
        /** 외주 결제 · 송금을 기다리는 중 */
        PAYMENT_WAITING,
        /** 진행 중이거나 분쟁 중인 외주 */
        CONTRACT_LIVE,
        /** 출금하지 않은 수익금 */
        EARNINGS,
        /** 다른 팀원이 있는 팀의 팀장 */
        TEAM_LEADER
    }

    /**
     * @param link        해결하러 갈 화면 주소 (TEAM_LEADER 만 Orbit, 나머지는 마켓)
     * @param withdrawAll true 면 탈퇴 창에서 바로 전액 출금할 수 있어요 (POST /api/users/me/leave/withdraw)
     */
    public record Blocker(BlockKind kind, String title, String message, String link, boolean withdrawAll) {

        Blocker(BlockKind kind, String title, String message, String link) {
            this(kind, title, message, link, false);
        }
    }

    /**
     * @param blockers      비어 있어야 탈퇴할 수 있어요
     * @param needsPassword true 면 비밀번호, false 면 확인 문구로 본인 확인
     * @param deletedTeams  혼자 쓰고 있어서 탈퇴하면 같이 지워지는 팀 이름
     * @param deletedTeamIds 그 팀들의 번호. 탈퇴할 때 그대로 돌려보내면, 그사이 지울 팀이 늘었을 때 멈춰요
     */
    public record Check(List<Blocker> blockers, boolean needsPassword, List<String> deletedTeams,
                        List<Long> deletedTeamIds) {
    }

    public record Request(

            @Schema(description = "탈퇴 사유", example = "RARELY_USED")
            @NotNull(message = "탈퇴 사유를 골라 주세요")
            Reason reason,

            @Schema(description = "자세한 사유. OTHER 면 꼭 적어요")
            @Size(max = 500, message = "사유는 500자까지 적을 수 있어요")
            String detail,

            @Schema(description = "지금 비밀번호 (비밀번호가 있는 회원)")
            @Size(max = 72, message = "비밀번호는 72자까지 쓸 수 있어요")
            @MaxUtf8Bytes(value = 72, message = "비밀번호가 너무 길어요 (한글은 24자까지)")
            String password,

            @Schema(description = "확인 문구 \"탈퇴합니다\" (소셜 로그인만 쓰는 회원)")
            @Size(max = 20, message = "확인 문구가 맞지 않아요")
            String confirm,

            @Schema(description = "확인 화면에서 본, 같이 지워지는 팀 번호(deletedTeamIds). 여기 없는 팀이 지워지게 되면 409")
            @Size(max = 1000, message = "팀이 너무 많아요")
            List<Long> deletedTeamIds) {
    }
}
