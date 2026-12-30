package com.orbit.community;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.cloud.CloudBundles;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.FollowDtos.Existing;
import com.orbit.community.FollowDtos.FileItem;
import com.orbit.community.FollowDtos.FolderRecipe;
import com.orbit.community.FollowDtos.FollowForm;
import com.orbit.community.FollowDtos.Period;
import com.orbit.community.FollowDtos.Preview;
import com.orbit.community.FollowDtos.Result;
import com.orbit.community.FollowDtos.SkippedSetup;
import com.orbit.community.FollowDtos.TeamOption;
import com.orbit.community.RecipeRepository.Head;
import com.orbit.community.RecipeRepository.Lock;
import com.orbit.community.RecipeRepository.Row;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.task.TaskDetailRepository;
import com.orbit.task.TaskDtos;
import com.orbit.task.TaskService;
import com.orbit.task.TimelineRepository;
import com.orbit.team.PersonalSpaces;
import com.orbit.team.TeamRepository;
import com.orbit.team.TeamRepository.TeamBrief;

/**
 * 발사(따라 만들기): 설계도 하나 → Orbit 팀의 마일스톤 + 할 일 카드, 그리고/또는 팀 클라우드의 파일 폴더.
 * 넣을 곳은 내 개인 공간(없으면 이때 생겨요) 또는 내가 팀장 · 관리자인 팀.
 * 설계: docs/커뮤니티-따라만들기-설계.md, docs/커뮤니티-발사-클라우드-설계.md
 */
@Service
public class FollowService {

    static final int DAILY_MAX = 5;
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String ALREADY = "이미 넣은 설계도예요. 넣은 것을 열거나 '그래도 또 넣기'를 눌러 주세요";
    private static final int NOTICE_TITLE_MAX = 80;

    private final RecipeService recipeService;
    private final RecipeRepository recipes;
    private final FollowRepository follows;
    private final TeamRepository teams;
    private final PersonalSpaces personalSpaces;
    private final TimelineRepository timeline;
    private final TaskService tasks;
    private final TaskDetailRepository details;
    private final OgPage og;
    private final CloudBundles bundles;
    private final TeamLookup teamLookup;
    private final NotificationService notifications;
    private final ProfileRepository members;
    private final CommunityNotificationRepository memberLocks;

    public FollowService(RecipeService recipeService, RecipeRepository recipes, FollowRepository follows,
                         TeamRepository teams, PersonalSpaces personalSpaces, TimelineRepository timeline,
                         TaskService tasks, TaskDetailRepository details, OgPage og, CloudBundles bundles, TeamLookup teamLookup,
                         NotificationService notifications, ProfileRepository members,
                         CommunityNotificationRepository memberLocks) {
        this.members = members;
        this.memberLocks = memberLocks;
        this.recipeService = recipeService;
        this.recipes = recipes;
        this.follows = follows;
        this.teams = teams;
        this.personalSpaces = personalSpaces;
        this.timeline = timeline;
        this.tasks = tasks;
        this.details = details;
        this.og = og;
        this.bundles = bundles;
        this.teamLookup = teamLookup;
        this.notifications = notifications;
    }

    /** 숨긴 설계도는 작성자 본인도 발사할 수 없어요 (404) */
    private void requireFollowable(long recipeId, long userId, Lock lock) {
        Head head = recipeService.require(recipeId, userId, lock);
        if (head.hidden()) {
            throw RecipeService.notFound();
        }
    }

    /** 설계도 한 번 읽기: 원문(기간에 써요)과 걸러진 자료 */
    private record Loaded(Row row, FollowSafe.Safe safe) {
    }

    private Loaded load(long recipeId, long userId) {
        Row r = recipes.find(recipeId, userId).orElseThrow(RecipeService::notFound);
        return new Loaded(r, FollowSafe.of(recipeId, r, recipes.prompts(recipeId), recipes.setups(recipeId),
                recipes.roles(recipeId)));
    }

    // ── 미리보기 ──

    /** 한 시점으로 읽어요. 읽는 사이 숨기고 고쳐도 숨긴 뒤에 쓴 내용이 나가지 않아요 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(long recipeId, long userId) {
        requireFollowable(recipeId, userId, Lock.NONE);
        Loaded loaded = load(recipeId, userId);
        FollowSafe.Safe safe = loaded.safe();
        var card = card(safe.title(), safe);
        boolean setupItem = safe.setups().stream().anyMatch(s -> !s.rejected());
        FollowFiles.Built built = FollowFiles.build(safe, url(recipeId));
        FollowPeriod.Period p = FollowPeriod.of(loaded.row().durationNote(), LocalDate.now(SEOUL));
        TeamOption personal = personalSpaces.find(userId).map(FollowService::option).orElse(null);
        List<TeamOption> options = teams.findFollowTargets(userId).stream().map(FollowService::option).toList();
        int remaining = Math.max(0, DAILY_MAX - follows.countLastDay(userId));
        List<FileItem> files = built.files().stream().map(f -> new FileItem(f.name(), f.caution())).toList();
        List<SkippedSetup> skipped = safe.setups().stream().filter(s -> s.skip() != null)
                .map(s -> new SkippedSetup(s.name(), s.skip().name())).toList();
        List<Long> teamIds = new ArrayList<>();
        if (personal != null) {
            teamIds.add(personal.teamId());
        }
        options.forEach(team -> teamIds.add(team.teamId()));
        return new Preview(new FollowDtos.Card(card.title(), card.items(), setupItem),
                new Period(p.from(), p.to(), p.days()), personal, options, remaining, built.folderName(), files,
                skipped, safe.skippedPrompts(), existing(recipeId, userId, teamIds));
    }

    // ── 클라우드 폴더 → 설계도 ──

    /** 없는 폴더와 남의 팀 폴더는 똑같이 404. 번호를 바꿔 가며 물어도 남의 폴더가 있는지 알 수 없게요 */
    @Transactional(readOnly = true)
    public FolderRecipe folderRecipe(long folderId, long userId) {
        Long teamId = bundles.existingFolders(List.of(folderId)).get(folderId);
        if (teamId == null || !teamLookup.isMember(teamId, userId)) {
            throw ApiException.notFound("폴더");
        }
        return new FolderRecipe(follows.recipeOfFolder(folderId).orElse(null));
    }

    // ── 발사 ──

    /**
     * 한 트랜잭션: 사람 잠금 → 설계도 → 넣을 팀 → 10분 중복 → 하루 횟수 → 저장소에 파일 쓰기 → (개인 공간) →
     * 설계도 · 팀 다시 확인 → 클라우드 폴더 → 마일스톤 · 카드 → 기록 → 알림 (설계 5-2)
     */
    @Transactional
    public Result follow(long recipeId, long userId, FollowForm form) {
        boolean wantCards = form == null || form.cards() == null || form.cards();
        boolean wantFiles = form == null || form.files() == null || form.files();
        // 0) 둘 다 끄면 할 일이 없어요
        if (!wantCards && !wantFiles) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "할 일 카드나 파일 중 하나는 골라 주세요");
        }
        // 1) 사람 잠금. TaskService.create 가 잡는 팀 행 잠금보다 항상 먼저예요 (설계 6-1)
        teams.lockPerson(userId);
        // 2) 설계도
        requireFollowable(recipeId, userId, Lock.NONE);
        // 3) 넣을 팀: 고른 팀이면 조건을 한 번에 보고, 하나라도 아니면 403 하나로 (없는 팀 포함)
        Long chosen = form == null ? null : form.teamId();
        Long targetId;
        if (chosen == null) {
            targetId = teams.findPersonal(userId).map(TeamBrief::id).orElse(null);
        } else {
            if (!teams.isFollowTarget(chosen, userId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "이 팀에는 넣을 수 없어요. 팀장 · 관리자인 팀만 골라 주세요");
            }
            targetId = chosen;
        }
        // 4) 이미 넣은 것을 확인하고 다시 누른 경우에는 10분 안에도 새로 만들어요.
        Long after = form == null ? null : form.after();
        if (targetId != null) {
            Optional<Existing> conflict = conflict(recipeId, userId, targetId, wantCards, wantFiles, after);
            if (conflict.isPresent()) {
                long lastId = conflict.get().lastId();
                if (after == null || (after > 0 && after < lastId)) {
                    var recent = follows.recent(userId, recipeId, targetId, wantCards, wantFiles)
                            .filter(p -> p.id() == lastId && stillThere(p, wantCards, wantFiles));
                    if (recent.isPresent()) {
                        var p = recent.get();
                        Long taskId = p.milestoneId() == null ? null
                                : timeline.soleTasks(List.of(p.milestoneId())).get(p.milestoneId());
                        return new Result(targetId, teamName(targetId), p.milestoneId(), taskId, wantCards ? 1 : 0, false,
                                p.folderId(), p.fileCount());
                    }
                }
                throw ApiException.conflict(ALREADY);
            }
        }
        // 5) 하루 횟수
        if (follows.countLastDay(userId) >= DAILY_MAX) {
            throw new BusinessException(ErrorCode.COMMUNITY_RATE_LIMITED, "발사는 하루 " + DAILY_MAX + "번까지예요");
        }
        // 6) 파일을 고르면 내용을 만들어 저장소에 먼저 다 써요. 팀 행을 잠그기 전이라 다른 요청을 오래 막지 않아요
        FollowSafe.Safe safe = load(recipeId, userId).safe();
        FollowFiles.Built built = null;
        List<CloudBundles.Stored> stored = List.of();
        if (wantFiles) {
            built = FollowFiles.build(safe, url(recipeId));
            stored = bundles.store(built.files().stream().map(f -> new CloudBundles.Doc(f.name(), f.text())).toList());
        }
        // 7) 회원 행을 팀 쪽 행보다 먼저 잠가요. 탈퇴가 회원 행 → 팀 순서라, 거꾸로면 서로 기다리다 멈춰요
        lockMembers(userId, wantFiles ? targetId : null);
        // 개인 공간이 없으면 지금 만들기
        boolean created = false;
        if (targetId == null) {
            PersonalSpaces.Space space = personalSpaces.getOrCreate(userId);
            targetId = space.teamId();
            created = space.created();
        }
        // 8) 설계도 다시 확인: 그 사이 숨김 · 삭제 · 수정이 있었으면 되돌려요. 이어서 팀 잠금과 다시 확인
        requireFollowable(recipeId, userId, Lock.SHARE);
        Loaded again = load(recipeId, userId);
        if (!again.safe().equals(safe)) {
            throw ApiException.conflict("방금 설계도가 바뀌었어요. 다시 발사해 주세요");
        }
        teams.lockMember(targetId, userId);
        if (!teams.lockTeamForFollow(targetId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "이 팀에는 넣을 수 없어요. 팀장 · 관리자인 팀만 골라 주세요");
        }
        if (chosen != null && !teams.isFollowTarget(chosen, userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "이 팀에는 넣을 수 없어요. 팀장 · 관리자인 팀만 골라 주세요");
        }
        // 저장하는 사이 다른 관리자가 넣었는지 권한을 확인한 뒤에만 봐요.
        if (!created && conflict(recipeId, userId, targetId, wantCards, wantFiles, after).isPresent()) {
            throw ApiException.conflict(ALREADY);
        }
        // 9) 클라우드 폴더와 파일 (카드가 거는 팀 행 FOR UPDATE 보다 먼저, 설계 5-3)
        Long folderId = null;
        int fileCount = 0;
        if (wantFiles) {
            CloudBundles.Bundle bundle = bundles.attach(targetId, userId, CloudBundles.LAUNCHPAD_ROOT,
                    built.folderName(), stored);
            folderId = bundle.folderId();
            fileCount = bundle.fileCount();
        }
        // 10) 마일스톤 → 카드
        Long milestoneId = null;
        Long taskId = null;
        if (wantCards) {
            FollowPeriod.Period p = FollowPeriod.of(again.row().durationNote(), LocalDate.now(SEOUL));
            String title = FollowExisting.milestoneTitle(safe.title(), timeline.milestoneTitles(targetId));
            milestoneId = timeline.insertMilestoneReturningId(targetId, userId, title, p.from(), p.to());
            var card = card(title, safe);
            taskId = tasks.create(targetId,
                    new TaskDtos.CreateRequest(card.title(), card.description(), null, null), userId).id();
            timeline.setTaskMilestone(targetId, taskId, milestoneId);
            for (String item : card.items()) {
                details.insertChecklistItem(taskId, item, userId);
            }
        }
        int taskCount = wantCards ? 1 : 0;
        // 11) 기록
        follows.insert(recipeId, userId, targetId, milestoneId, taskCount, folderId, fileCount);
        // 12) 파일을 넣었으면 발사한 사람을 뺀 팀원에게 알림 하나
        if (wantFiles) {
            notifyTeam(targetId, userId, safe.title(), folderId, fileCount);
        }
        return new Result(targetId, teamName(targetId), milestoneId, taskId, taskCount, created, folderId, fileCount);
    }

    // ── 도우미 ──

    private List<Existing> existing(long recipeId, long userId, List<Long> teamIds) {
        var rows = follows.history(recipeId, teamIds);
        var ids = rows.stream().map(FollowRepository.History::milestoneId).toList();
        return FollowExisting.merge(userId, rows, timeline.existingMilestones(ids),
                bundles.existingFolders(rows.stream().map(FollowRepository.History::folderId).toList()),
                timeline.soleTasks(ids));
    }

    private Optional<Existing> conflict(long recipeId, long userId, long teamId, boolean cards, boolean files,
                                        Long after) {
        return existing(recipeId, userId, List.of(teamId)).stream()
                .filter(e -> FollowExisting.overlaps(e, cards, files) && !Objects.equals(after, e.lastId()))
                .findFirst();
    }

    /** 앞의 결과가 아직 그대로인지: 카드를 골랐으면 마일스톤이, 파일을 골랐으면 폴더가 있어야 해요 */
    private boolean stillThere(FollowRepository.Previous p, boolean wantCards, boolean wantFiles) {
        if (wantCards && (p.milestoneId() == null || !timeline.milestoneExists(p.teamId(), p.milestoneId()))) {
            return false;
        }
        return !wantFiles || (p.folderId() != null && bundles.folderExists(p.teamId(), p.folderId()));
    }

    /** 발사하는 사람과, 알림을 받을 팀(없으면 null)의 팀원. 기다리는 사이 탈퇴했으면 넣지 않아요 */
    private void lockMembers(long userId, Long noticeTeamId) {
        List<Long> ids = new ArrayList<>(List.of(userId));
        if (noticeTeamId != null) {
            teamLookup.members(noticeTeamId).forEach(m -> ids.add(m.id()));
        }
        memberLocks.lockUsers(ids.toArray(Long[]::new));
        if (!members.lockActive(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    private void notifyTeam(long teamId, long userId, String title, long folderId, int fileCount) {
        List<Long> others = teamLookup.members(teamId).stream().map(TeamLookup.UserBrief::id)
                .filter(id -> id != userId).toList();
        if (others.isEmpty()) {
            return;
        }
        String name = teamLookup.user(teamId, userId).name();
        notifications.send(Notice.of(NotificationType.FILE, teamId,
                        name + "님이 설계도를 발사했어요: 「" + FollowCards.cut(title, NOTICE_TITLE_MAX) + "」")
                .push("설계도를 발사했어요")
                .body("파일 " + fileCount + "개")
                .link("/teams/" + teamId + "/cloud?folder=" + folderId)
                .from(userId), others);
    }

    private FollowCards.Card card(String title, FollowSafe.Safe safe) {
        List<String> prompts = safe.prompts().stream().map(FollowSafe.SafePrompt::body).toList();
        return FollowCards.one(title, safe.steps(), prompts, setupItems(safe),
                "Launchpad 설계도 「" + safe.title() + "」 " + url(safe.recipeId()));
    }

    /** 카드 설명에 넣는 설정: 거절된 것만 빼요. 이름 · 종류만 (내용 · 링크 · 출처 · 이유는 넣지 않아요) */
    private List<FollowCards.SetupItem> setupItems(FollowSafe.Safe safe) {
        return safe.setups().stream()
                .filter(s -> !s.rejected())
                .map(s -> new FollowCards.SetupItem(s.kind(), s.name()))
                .toList();
    }

    private String url(long recipeId) {
        return blueprintUrl(og, recipeId);
    }

    /** 원본 설계도 주소. 사이트 주소는 서버 설정(orbit.public-url)만 써요. 비면 경로만 */
    static String blueprintUrl(OgPage og, long recipeId) {
        return og.publicUrl() + "/community/blueprint/" + recipeId;
    }

    private String teamName(long teamId) {
        return teams.findTeam(teamId).stream().findFirst().map(t -> t.name()).orElse("");
    }

    private static TeamOption option(TeamBrief t) {
        return new TeamOption(t.id(), t.name());
    }
}
