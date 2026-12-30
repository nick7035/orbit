package com.orbit.community;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.community.CommunityDtos.ImportCard;
import com.orbit.community.CommunityDtos.ImportPeriod;
import com.orbit.community.CommunityDtos.ImportRepoInfo;
import com.orbit.community.CommunityDtos.ImportResult;
import com.orbit.community.CommunityDtos.ImportSetup;
import com.orbit.community.CommunityDtos.ImportTeam;
import com.orbit.community.CommunityLimits.Action;
import com.orbit.github.GitHubAccountService;
import com.orbit.github.GitHubClient;
import com.orbit.github.GitHubClient.RemoteFile;
import com.orbit.github.GitHubException;
import com.orbit.github.TeamRepoRepository;
import com.orbit.github.TeamRepoRepository.TeamRepo;
import com.orbit.team.TeamAccess;

/**
 * 내 Orbit 팀에서 레시피에 채울 것을 읽어 와요. 저장하는 것은 없어요.
 * GitHub 를 부르는 동안 DB 연결을 잡지 않게 {@code @Transactional} 을 붙이지 않고 DB 부분만 감싸요.
 */
@Service
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    /** GitHub 를 읽는 데 쓰는 시간. 요청 사이마다 봐요 */
    private static final Duration BUDGET = Duration.ofSeconds(20);
    private static final long MAX_SETUP_BYTES = 120_000;
    private static final int MAX_SETUP_LENGTH = 30_000;
    private static final long MAX_MANIFEST_BYTES = 200_000;

    private final ImportRepository imports;
    private final TeamAccess teamAccess;
    private final TeamRepoRepository repos;
    private final GitHubAccountService accounts;
    private final GitHubClient github;
    private final CommunityLimits limits;
    private final TransactionTemplate tx;
    /** 지금 GitHub 를 읽고 있는 사람 */
    private final Set<Long> reading = ConcurrentHashMap.newKeySet();

    public ImportService(ImportRepository imports, TeamAccess teamAccess, TeamRepoRepository repos,
                         GitHubAccountService accounts, GitHubClient github, CommunityLimits limits,
                         PlatformTransactionManager transactions) {
        this.imports = imports;
        this.teamAccess = teamAccess;
        this.repos = repos;
        this.accounts = accounts;
        this.github = github;
        this.limits = limits;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setReadOnly(true);
    }

    public List<ImportTeam> teams(long userId) {
        return tx.execute(status -> imports.teams(userId));
    }

    /** DB 에서 읽은 것. repo 가 null 이면 읽을 저장소가 없어요 */
    private record FromDb(TeamRepo repo, List<ImportCard> cards, ImportPeriod period, String token) {
    }

    /** GitHub 에서 읽은 것 */
    private record FromGitHub(String github, Boolean isPrivate, boolean partial, List<String> stacks,
                              List<ImportSetup> setups, int moreSetups) {

        static FromGitHub without(String github) {
            return new FromGitHub(github, null, false, List.of(), List.of(), 0);
        }
    }

    public ImportResult read(long userId, long teamId, Long milestoneId, Long repoId) {
        FromDb db = tx.execute(status -> readDb(userId, teamId, milestoneId, repoId));
        TeamRepo repo = db.repo();
        FromGitHub found;
        if (repo == null) {
            found = FromGitHub.without("NO_REPO");
        } else if (db.token() == null) {
            found = FromGitHub.without("NOT_CONNECTED");
        } else {
            found = readGitHubOnce(userId, db.token(), repo);
        }
        ImportRepoInfo info = repo == null ? null
                : new ImportRepoInfo(repo.fullName(), "https://github.com/" + repo.fullName(), found.isPrivate());
        return new ImportResult(found.github(), info, found.partial(), found.stacks(), found.setups(),
                found.moreSetups(), db.cards(), db.period());
    }

    private FromDb readDb(long userId, long teamId, Long milestoneId, Long repoId) {
        teamAccess.requireMember(teamId, userId);
        if (imports.template(teamId).filter(template -> !template.equals("TRAVEL")).isEmpty()) {
            throw new BusinessException(ErrorCode.TEAM_NOT_FOUND);
        }
        if (milestoneId != null && !imports.hasMilestone(teamId, milestoneId)) {
            throw new BusinessException(ErrorCode.TIMELINE_MILESTONE_NOT_FOUND);
        }
        TeamRepo repo = pickRepo(teamId, repoId);
        // 검사를 모두 지난 뒤, GitHub 를 부르기 전에 세요
        limits.count(Action.IMPORT, userId);
        return new FromDb(repo, imports.doneCards(teamId, milestoneId), imports.period(teamId, milestoneId),
                accounts.tokenOrNull(userId));
    }

    /** 고르지 않았으면 저장소가 하나뿐일 때만 그것을 써요 */
    private TeamRepo pickRepo(long teamId, Long repoId) {
        if (repoId != null) {
            return repos.find(teamId, repoId).orElseThrow(() -> new BusinessException(ErrorCode.REPO_NOT_FOUND));
        }
        List<TeamRepo> all = repos.list(teamId);
        return all.size() == 1 ? all.get(0) : null;
    }

    /** 한 사람당 한 번에 하나만 읽어요 */
    private FromGitHub readGitHubOnce(long userId, String token, TeamRepo repo) {
        if (!reading.add(userId)) {
            throw new BusinessException(ErrorCode.COMMUNITY_RATE_LIMITED);
        }
        try {
            return readGitHub(token, repo);
        } finally {
            reading.remove(userId);
        }
    }

    private static final class OutOfTime extends RuntimeException {
    }

    private static void checkTime(long deadline) {
        if (System.nanoTime() - deadline > 0) {
            throw new OutOfTime();
        }
    }

    /** GitHub 에서 생긴 문제는 오류로 끝내지 않고 github 값으로 알려 줘요. 읽던 것은 버려요 */
    private FromGitHub readGitHub(String token, TeamRepo repo) {
        long deadline = System.nanoTime() + BUDGET.toNanos();
        String fullName = repo.fullName();
        try {
            GitHubClient.RepoInfo info = github.repo(token, fullName);
            if (info == null) {
                return FromGitHub.without("NO_ACCESS");
            }
            checkTime(deadline);
            String head = github.branchHead(token, fullName, info.defaultBranch());
            if (head == null || head.isEmpty()) {
                return new FromGitHub("OK", info.isPrivate(), false, List.of(), List.of(), 0);
            }
            checkTime(deadline);
            GitHubClient.QuickFiles files = github.quickFiles(token, fullName, head);
            ImportFiles.Picked picked = ImportFiles.pick(files.files());

            List<ImportSetup> setups = new ArrayList<>();
            for (ImportFiles.Found found : picked.setups()) {
                String url = info.isPrivate() ? null : ImportFiles.blobUrl(repo.owner(), repo.name(),
                        info.defaultBranch(), found.file().path());
                ImportSetup setup = setup(token, fullName, found, url, deadline);
                if (setup != null) {
                    setups.add(setup);
                }
            }
            Map<String, String> manifests = new LinkedHashMap<>();
            for (RemoteFile file : StackDetect.manifests(files.files())) {
                if (file.size() > MAX_MANIFEST_BYTES) {
                    continue;
                }
                checkTime(deadline);
                String content = github.blobText(token, fullName, file.sha());
                if (content != null) {
                    manifests.put(file.path(), content);
                }
            }
            return new FromGitHub("OK", info.isPrivate(), files.truncated(), StackDetect.detect(manifests), setups,
                    picked.more());
        } catch (GitHubException e) {
            int status = e.status();
            if (status == 401 || status == 403 || status == 404) {
                return FromGitHub.without("NO_ACCESS");
            }
            log.warn("GitHub 에서 가져오지 못했어요 (상태 {})", status);
            return FromGitHub.without("FAILED");
        } catch (OutOfTime e) {
            return FromGitHub.without("FAILED");
        } catch (RuntimeException e) {
            log.warn("GitHub 에서 가져오지 못했어요", e);
            return FromGitHub.without("FAILED");
        }
    }

    /** 설정 파일 하나. UTF-8 글자가 아니면 null */
    private ImportSetup setup(String token, String fullName, ImportFiles.Found found, String url, long deadline) {
        String path = found.file().path();
        String kind = found.kind().name();
        String name = ImportFiles.name(path);
        ImportSetup tooLarge = new ImportSetup(path, kind, name, null, url, 0, 0, true);
        if (found.file().size() > MAX_SETUP_BYTES) {
            return tooLarge;
        }
        checkTime(deadline);
        String text = github.blobText(token, fullName, found.file().sha());
        if (text == null) {
            return null;
        }
        String content = (text.startsWith("\uFEFF") ? text.substring(1) : text)
                .replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
        if (content.length() > MAX_SETUP_LENGTH) {
            return tooLarge;
        }
        List<SecretScan.Finding> findings = SecretScan.scan(List.of(new SecretScan.Text("content", content)));
        int secrets = (int) findings.stream().filter(f -> f.level() == SecretScan.Level.BLOCK).count();
        return new ImportSetup(path, kind, name, content, url, secrets, findings.size() - secrets, false);
    }
}
