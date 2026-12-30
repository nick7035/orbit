package com.orbit.community;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 요청·응답 모양 (화면의 client.js 와 같아요).
 * 응답에는 회원 번호·실명·이메일을 담지 않아요. DB 에서 읽은 줄은 저장소의 record 를 따로 써요.
 */
public final class CommunityDtos {

    private CommunityDtos() {
    }

    // ── 요청 (빠진 칸은 null 로 받아요) ──

    public record RecipeForm(String title, String category, String siteUrl, String repoUrl, List<String> tools, List<String> models,
                             List<String> stacks, String effort, String plan, String costNote, String durationNote,
                             Integer promptCount, String experience, String workflow, String deployNote,
                             String envNames, String stuckNote, String stuckBad, String stuckFixed,
                             List<PromptForm> prompts, List<SetupForm> setups, List<RoleForm> roles,
                             List<String> imageTokens, List<String> confirmedWarnings, Instant baseUpdatedAt) {

        /** 역할 줄만 바꾼 새 form */
        RecipeForm withRoles(List<RoleForm> newRoles) {
            return new RecipeForm(title, category, siteUrl, repoUrl, tools, models, stacks, effort, plan, costNote,
                    durationNote, promptCount, experience, workflow, deployNote, envNames, stuckNote, stuckBad,
                    stuckFixed, prompts, setups, newRoles, imageTokens, confirmedWarnings, baseUpdatedAt);
        }
    }

    /** 역할 한 줄. roles 칸이 없으면(null) 새 글은 빈 목록, 고치기는 있던 역할을 그대로 둬요 */
    public record RoleForm(String role, String tool, String model, String effort, String note) {
    }

    public record PromptForm(String body, String resultNote) {
    }

    public record SetupForm(String kind, String name, String note, String content, String url, String source) {
    }

    /** expected: 화면이 보던 상태 (PENDING | APPROVED | REJECTED). 없으면 견주지 않아요 */
    public record SetupReviewForm(String status, String reason, String expected) {
    }

    public record CommentForm(String body, Long parentId) {
    }

    public record NicknameForm(String nickname) {
    }

    public record ReportForm(String reason, String note) {
    }

    // ── 응답 ──

    public record Author(String nickname, String avatar) {
    }

    public record Card(long id, String title, String category, String coverUrl, Author author, List<String> tools, List<String> models,
                       int promptItemCount, int mcpCount, int skillCount, int roleCount, long likeCount,
                       long saveCount, long commentCount, long followerCount, Instant createdAt, boolean liked,
                       boolean saved, boolean hidden, ContestBadge contest, List<AwardBadge> awards) {

        /** 콘테스트 표시를 붙인 새 카드 */
        Card withContest(ContestBadge contest, List<AwardBadge> awards) {
            return new Card(id, title, category, coverUrl, author, tools, models, promptItemCount, mcpCount, skillCount,
                    roleCount, likeCount, saveCount, commentCount, followerCount, createdAt, liked, saved,
                    hidden, contest, awards);
        }
    }

    public record CardPage(List<Card> items, boolean hasNext) {
    }

    public record Recipe(long id, String title, String category, String siteUrl, String repoUrl, Author author, List<String> tools,
                         List<String> models, List<String> stacks, String effort, String plan, String costNote,
                         String durationNote, Integer promptCount, String experience, String workflow,
                         String deployNote, String envNames, String stuckNote, String stuckBad, String stuckFixed,
                         List<Prompt> prompts, List<Role> roles, List<Setup> setups, List<Image> images, long likeCount, long saveCount,
                         long commentCount, boolean liked, boolean saved, boolean mine, boolean hidden,
                         Instant createdAt, Instant updatedAt, List<RecipeContest> contests,
                         // 발사: 체크리스트 개수 · 발사한 사람 수
                         int checkCount, long followerCount) {
    }

    public record Prompt(String body, String resultNote) {
    }

    /** 역할 한 줄. effort: LOW | MEDIUM | HIGH | MAX 또는 null */
    public record Role(String role, String tool, String model, String effort, String note) {
    }

    /** review: PENDING | APPROVED | REJECTED, 확인 대상이 아니면 null */
    public record Setup(String kind, String name, String note, String content, String url, String source,
                        String review, String reviewReason) {
    }

    public record Image(String token, String url) {
    }

    public record Created(long id) {
    }

    public record Toggle(boolean on, long count) {
    }

    /** 답글에는 replies 칸이 없어요 */
    public record Comment(long id, Author author, String body, Instant createdAt, boolean mine, boolean deleted,
                          boolean hidden, @JsonInclude(JsonInclude.Include.NON_NULL) List<Comment> replies) {
    }

    /**
     * 운영자 신고 목록의 한 대상. 신고한 사람은 담지 않아요.
     * type: RECIPE | COMMENT | RESULT. 결과물이면 resultId · resultNote · resultUrl · resultImages · resultTags(도구와 모델) (지운 것은 내용 없음)
     */
    public record ReportTarget(String type, long recipeId, Long commentId, String recipeTitle, String commentBody,
                               Author author, boolean hidden, boolean deleted, long reportCount,
                               java.util.Map<String, Long> reasons, List<ReportNote> notes,
                               Instant lastReportedAt, Long resultId, String resultNote, String resultUrl,
                               List<Image> resultImages, List<String> resultTags) {
    }

    public record ReportNote(String reason, String note, Instant createdAt) {
    }

    public record ReportPage(List<ReportTarget> items, boolean hasNext) {
    }

    /** 운영자 설정 확인 목록의 한 줄. 이메일 · 회원 번호 · 확인한 사람은 담지 않아요 */
    public record SetupReviewItem(long recipeId, String recipeTitle, Author author, int position, String kind,
                                  String name, String note, String content, String url, String source,
                                  String reviewKey, String status, String reason, Instant reviewedAt,
                                  List<SetupRisk.Risk> risks) {
    }

    public record SetupReviewPage(List<SetupReviewItem> items, boolean hasNext) {
    }

    public record Uploaded(String token) {
    }

    public record AvatarForm(String avatar) {
    }

    public record ProfileAward(long contestId, String contestTitle, String award, long recipeId, String recipeTitle) {
    }

    /** 사람 팔로우 결과. count 는 그 사람의 팔로워 수, followId 는 내 팔로우 번호 (취소했으면 null) */
    public record MemberFollow(boolean on, long count, Long followId) {
    }

    /** following: 보는 사람이 팔로우했는지. 로그인 안 했거나 내 프로필이면 false. followId 는 그 팔로우 번호 (없으면 null) */
    public record Profile(String nickname, String avatar, long recipeCount, long likeCount, long launchCount,
                          long resultCount, long followerCount, List<String> tools, List<String> models,
                          List<ProfileAward> awards, boolean mine, boolean following, Long followId) {
    }

    /** 내 팔로잉 한 줄. id 는 팔로우 번호이고 회원 번호가 아니에요 */
    public record Following(long id, Author author, long recipeCount) {
    }

    public record FollowingPage(List<Following> items, boolean hasNext) {
    }

    public record ProfileResult(long id, String siteUrl, String note, String imageUrl, List<String> tools,
                                List<String> models, Instant createdAt, long recipeId, String recipeTitle) {
    }

    public record ProfileResults(List<ProfileResult> items, boolean hasNext) {
    }

    public record Me(String nickname, String avatar, boolean admin) {
    }

    // ── 콘테스트 (V76) ──

    /**
     * 운영자: 만들기 · 고치기. 시각은 ISO (예: 2027-01-01T00:00:00+09:00).
     * 투표 끝 시각은 마감 뒤로 정해요.
     */
    public record ContestForm(String title, String description, Instant startsAt, Instant endsAt,
                              Instant voteEndsAt) {
    }

    /** 운영자: 상 붙이기. order 는 보여 줄 순서(1~100) */
    public record AwardForm(String award, Integer order) {
    }

    /** 내 레시피를 콘테스트에 내기 */
    public record EnterForm(Long contestId) {
    }

    /** 카드에 붙는 최근 회차. award 는 발표 뒤에만 */
    public record ContestBadge(long id, String title, String award) {
    }

    /** 발표된 상 */
    public record AwardBadge(long contestId, String contestTitle, String award) {
    }

    /** 상세에 붙는 나간 회차. editedAfterClose: 그 회차 마감 뒤에 고쳤는지 */
    public record RecipeContest(long id, String title, String status, String award, boolean editedAfterClose) {
    }

    /** status: UPCOMING | OPEN | VOTING | JUDGING | ANNOUNCED. voteEndsAt: 투표가 없으면 null */
    public record ContestSummary(long id, String title, Instant startsAt, Instant endsAt, String status,
                                 long entryCount, Instant voteEndsAt) {
    }

    /**
     * myEntry: 내가 이 회차에 낸 레시피 id (없거나 로그인 안 했으면 null).
     * myVote: 내가 투표한 작품 id. 숨긴 작품은 myVoteTitle만 null이에요.
     */
    public record ContestDetail(long id, String title, String description, Instant startsAt, Instant endsAt,
                                String status, Instant announcedAt, long entryCount, List<Winner> winners,
                                Long myEntry, Instant voteEndsAt, Long myVote, String myVoteTitle) {
    }

    /** wins: 표 수 (투표가 있었던 회차만, 아니면 null) */
    public record Winner(String award, Card recipe, Long wins) {
    }

    /** 운영자 목록 한 줄 */
    public record AdminContest(long id, String title, String description, Instant startsAt, Instant endsAt,
                               String status, Instant announcedAt, long entryCount, long awardCount,
                               Instant voteEndsAt, long voteCount, boolean deletable) {
    }

    /**
     * 운영자: 참가작 한 줄 (숨긴 것도 보여요). 순위 순으로 와요.
     * wins: 표 수(숨긴 작품은 0)
     */
    public record AdminEntry(long recipeId, String recipeTitle, Author author, boolean hidden, String award,
                             Integer awardOrder, Instant enteredAt, boolean editedAfterClose,
                             long wins) {
    }

    // ── 콘테스트 투표 (V79) ──

    /** 투표할 작품 */
    public record VoteForm(Long recipeId) {
    }

    // ── Orbit 팀에서 가져오기 ──

    public record ImportTeam(long teamId, String name, boolean archived, List<ImportMilestone> milestones,
                             List<ImportRepo> repos) {
    }

    public record ImportMilestone(long id, String title, LocalDate startDate, LocalDate endDate) {
    }

    public record ImportRepo(long id, String fullName) {
    }

    /** github: OK | NO_REPO | NOT_CONNECTED | NO_ACCESS | FAILED */
    public record ImportResult(String github, ImportRepoInfo repo, boolean partial, List<String> stacks,
                               List<ImportSetup> setups, int moreSetups, List<ImportCard> cards, ImportPeriod period) {
    }

    /** isPrivate 를 GitHub 에서 확인하지 못했으면 null */
    public record ImportRepoInfo(String fullName, String url, Boolean isPrivate) {
    }

    /** secrets: 올리기를 막는 값의 수, warnings: 확인해 볼 값의 수. tooLarge 면 content 는 null */
    public record ImportSetup(String path, String kind, String name, String content, String url, int secrets,
                              int warnings, boolean tooLarge) {
    }

    public record ImportCard(int number, String title, Instant completedAt, List<String> steps) {
    }

    public record ImportPeriod(LocalDate from, LocalDate to, long days) {
    }
}
