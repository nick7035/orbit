package com.orbit.team;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 팀 만들기·내 팀 목록·팀 정보 수정 API 에서 주고받는 데이터 모양 (B 담당) */
public final class TeamDto {

    private TeamDto() {
    }

    /** POST /api/teams 요청. 만든 사람(로그인한 사람)이 자동으로 리더가 돼요 */
    public record CreateRequest(
            @NotBlank(message = "팀 이름을 입력해 주세요") @Size(max = 100, message = "팀 이름은 100자까지예요") String name,
            @Size(max = 100, message = "프로젝트 이름은 100자까지예요") String projectName,
            @NotBlank(message = "템플릿을 골라 주세요") String template,
            LocalDate finalDeadline,
            @Size(max = 200, message = "한 줄 소개는 200자까지예요") String intro,
            List<String> menus, // 켤 사이드바 메뉴 키. 안 보내면 템플릿 기본값
            String slug) { // 가입 주소. 안 보내면 서버가 만들어요

        /** 한 줄 소개 없이 만들 때 (TeamServiceTest 에서 써요) */
        public CreateRequest(String name, String projectName, String template, LocalDate finalDeadline) {
            this(name, projectName, template, finalDeadline, null);
        }

        /** 메뉴를 고르지 않고 만들 때 */
        public CreateRequest(String name, String projectName, String template, LocalDate finalDeadline,
                             String intro) {
            this(name, projectName, template, finalDeadline, intro, null, null);
        }
    }

    /** PATCH /api/teams/{id} 요청 (리더만). 보낸 값으로 전부 바꿔요 */
    public record UpdateRequest(
            @NotBlank(message = "팀 이름을 입력해 주세요") @Size(max = 100, message = "팀 이름은 100자까지예요") String name,
            @Size(max = 100, message = "프로젝트 이름은 100자까지예요") String projectName,
            @Size(max = 200, message = "한 줄 소개는 200자까지예요") String intro,
            LocalDate finalDeadline) {
    }

    /** 내 팀 목록 한 줄 */
    public record MyTeam(
            Long id,
            String name,
            String projectName,
            String intro,
            String template,
            String templateName,
            LocalDate finalDeadline,
            String myRole,
            int memberCount,
            int columnCount,
            OffsetDateTime createdAt,
            List<TeamMenus.Menu> menus,
            List<String> hiddenMenus,
            String slug,
            String imageUrl,
            /** 보관한 시각 (null = 사용 중) */
            OffsetDateTime archivedAt,
            /** 외주 팀 공간이면 그 외주 id */
            Long contractId,
            /** 개인 공간(발사로 생기거나 직접 만든, 나만 쓰는 팀)이면 true. 초대 · 보관을 할 수 없어요 */
            boolean personal) {

        /** 개인 공간 칸 없이 만들 때 */
        public MyTeam(Long id, String name, String projectName, String intro, String template, String templateName,
                      LocalDate finalDeadline, String myRole, int memberCount, int columnCount,
                      OffsetDateTime createdAt, List<TeamMenus.Menu> menus, List<String> hiddenMenus, String slug,
                      String imageUrl, OffsetDateTime archivedAt, Long contractId) {
            this(id, name, projectName, intro, template, templateName, finalDeadline, myRole, memberCount,
                    columnCount, createdAt, menus, hiddenMenus, slug, imageUrl, archivedAt, contractId, false);
        }
    }

    /** 팀 하나: DB 에 들어간 행들 (teams + team_members + task_columns) + 그 팀에서 내 역할 */
    public record Detail(
            TeamRow team,
            List<MemberRow> members,
            List<ColumnRow> columns,
            String myRole) {
    }

    /** GET /api/teams/slug-check 응답. 쓸 수 없으면 message 에 이유 */
    public record SlugCheck(boolean available, String message) {
    }

    /** PATCH /api/teams/{id}/slug 요청 */
    public record SlugRequest(String slug) {
    }

    /** PATCH /api/teams/{id}/slug 응답 */
    public record SlugResponse(String slug) {
    }

    /** teams 테이블 한 행 */
    public record TeamRow(
            Long id,
            String name,
            String projectName,
            String intro,
            String template,
            String templateName,
            LocalDate finalDeadline,
            int sprintLengthDays,
            int nextTaskNumber,
            Long createdBy,
            OffsetDateTime createdAt,
            String slug,
            /** 개인 공간이면 true */
            boolean personal) {

        /** 개인 공간 칸 없이 만들 때 */
        public TeamRow(Long id, String name, String projectName, String intro, String template, String templateName,
                       LocalDate finalDeadline, int sprintLengthDays, int nextTaskNumber, Long createdBy,
                       OffsetDateTime createdAt, String slug) {
            this(id, name, projectName, intro, template, templateName, finalDeadline, sprintLengthDays,
                    nextTaskNumber, createdBy, createdAt, slug, false);
        }

        /** 한 줄 소개·템플릿 이름 없이 만들 때 (TeamServiceTest 에서 써요) */
        public TeamRow(Long id, String name, String projectName, String template, LocalDate finalDeadline,
                       int sprintLengthDays, int nextTaskNumber, Long createdBy, OffsetDateTime createdAt) {
            this(id, name, projectName, null, template, null, finalDeadline,
                    sprintLengthDays, nextTaskNumber, createdBy, createdAt, null);
        }
    }

    /** team_members 테이블 한 행 (+ users 의 이름) */
    public record MemberRow(
            Long teamId,
            Long userId,
            String userName,
            String role,
            OffsetDateTime joinedAt) {
    }

    /** task_columns 테이블 한 행 */
    public record ColumnRow(
            Long id,
            Long teamId,
            String name,
            int position,
            boolean isDone) {
    }
}
