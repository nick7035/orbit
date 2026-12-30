package com.orbit.ai;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.cloud.CloudFileEdited;
import com.orbit.cloud.CloudFileUploaded;
import com.orbit.cloud.FileAiReader;
import com.orbit.cloud.dto.CloudDtos.FileAi;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.realtime.RealtimeRelay;
import com.orbit.team.TeamAccess;

import tools.jackson.databind.json.JsonMapper;

/**
 * 자료 자동 요약·태그.
 * 흐름: 파일 업로드(같은 트랜잭션에서 PENDING 표시) → 대기열(스레드 하나) → AI 서버 /files/summarize
 * → files.ai_summary·ai_tags 저장 → 웹소켓 /topic/teams/{teamId}/cloud 로 FILE_AI_UPDATED
 *
 * <ul>
 *   <li>사용자는 업로드할 때 기다리지 않아요. 요약은 뒤에서 몇 초 뒤에 채워져요</li>
 *   <li>팀 설정(teams.features.aiFileSummary)에서 끌 수 있어요. 파일 내용이 외부 AI(Anthropic)로 나가니까요</li>
 *   <li>이 기능 전에 올린 파일은 자동으로 요약하지 않아요. 파일 미리보기의 "AI 요약 만들기"로 하나씩 해요</li>
 *   <li>파일 내용은 공용 DB 에 있어서(SharedStorageService) 어느 서버든 처리해요. 공용 DB 저장 전에 올린 파일은
 *       그 파일을 저장한 서버의 디스크에만 있어서, 내 디스크에 없으면 건너뛰고 파일을 가진 서버가 처리해요</li>
 * </ul>
 */
@Service
public class FileAiService {

    private static final Logger log = LoggerFactory.getLogger(FileAiService.class);

    /** 이보다 큰 파일은 요약하지 않아요 (AI 서버도 같은 값) */
    static final long MAX_BYTES = 30L * 1024 * 1024;
    /** 실패하면 이만큼까지 시도해요 (처음 포함) */
    static final int MAX_ATTEMPTS = 3;
    static final int TEAM_TAGS = 30;
    static final Duration RETRY_COOLDOWN = Duration.ofMinutes(1);
    /** 파일을 아무 서버도 못 읽는 채로 이만큼 지나면 실패로 끝내요 (처음 못 읽은 때부터). "다시 요약"으로 다시 할 수 있어요 */
    static final Duration FILE_WAIT = Duration.ofMinutes(30);
    static final String FILE_MISSING = "파일을 읽을 수 있는 서버가 없어서 요약하지 못했어요";

    /** 요약하는 확장자. 목록은 FileAiReader.SUMMARY_EXT 한 곳에 있어요 */
    static final Set<String> SUPPORTED_EXT = FileAiReader.SUMMARY_EXT;

    static final String UNSUPPORTED = "이 형식은 요약하지 않아요";
    static final String TOO_BIG = "파일이 너무 커서(30MB 넘음) 요약하지 않았어요";

    private final FileAiRepository repo;
    private final FileAiReader reader;
    private final TeamAccess teamAccess;
    private final StorageService storage;
    private final AiClient aiClient;
    private final RealtimeRelay realtime;
    private final FileAiQueue queue;
    private final JsonMapper json;
    private final boolean workerEnabled;

    public FileAiService(FileAiRepository repo, FileAiReader reader, TeamAccess teamAccess, StorageService storage,
                         AiClient aiClient, RealtimeRelay realtime, FileAiQueue queue, JsonMapper json,
                         @Value("${orbit.ai.file-summary.worker:true}") boolean workerEnabled) {
        this.repo = repo;
        this.reader = reader;
        this.teamAccess = teamAccess;
        this.storage = storage;
        this.aiClient = aiClient;
        this.realtime = realtime;
        this.queue = queue;
        this.json = json;
        this.workerEnabled = workerEnabled;
    }

    // ------------------------------------------------------------------ 요약 요청

    /**
     * 파일을 올리면 (업로드 트랜잭션 안에서) 요약 대기로 표시해요.
     * 여기서 오류가 나도 업로드는 실패하면 안 돼서 모두 잡아요.
     */
    @EventListener
    public void onUploaded(CloudFileUploaded e) {
        try {
            // 칸이 없는 DB 에서 SQL 이 실패하면 업로드 트랜잭션 전체가 망가져요(PostgreSQL). 그래서 먼저 확인해요
            if (!reader.schemaReady() || !repo.enabled(e.teamId())) {
                return;
            }
            String skip = skipReason(e.fileName(), e.sizeBytes());
            if (skip != null) {
                repo.saveSkipped(e.fileId(), e.versionId(), skip);
                return;
            }
            // 내용이 똑같은 파일을 다시 올렸으면 있던 요약을 그대로 써요 (AI 를 또 부르지 않아요)
            if (repo.reuseSameContent(e.teamId(), e.fileId(), e.versionId())) {
                return;
            }
            repo.markPending(e.fileId());
            enqueueAfterCommit(e.fileId());
        } catch (RuntimeException ex) {
            log.warn("자료 요약 대기 표시 실패 (파일 {}): {}", e.fileId(), ex.toString());
        }
    }

    /** 문서 화면에서 글을 저장하면 (저장 트랜잭션 안에서) 있던 요약을 예전 것으로 표시해요. 새로 요약하지는 않아요 */
    @EventListener
    public void onEdited(CloudFileEdited e) {
        // 칸이 있는데도 실패하면 저장도 되돌려요. 넘어가면 옛 글의 요약이 지금 글의 요약으로 남아요
        if (reader.schemaReady()) {
            repo.markEdited(e.fileId());
        }
    }

    /** "AI 요약 만들기"·"다시 요약" 버튼. 예전에 올린 파일이나 실패한 파일을 요약해요 */
    @Transactional
    public FileAi request(long fileId, long userId) {
        if (!reader.schemaReady()) {
            throw new BusinessException(ErrorCode.AI_FILE_SUMMARY_NOT_READY);
        }
        // 행을 잠가서 동시에 누른 두 요청이 둘 다 "진행 중이 아님" 으로 보고 지나가지 못하게 해요
        FileAiRepository.Job job = repo.findJobForUpdate(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_FILE_NOT_FOUND));
        teamAccess.requireMember(job.teamId(), userId);
        if (job.trashed()) {
            throw new BusinessException(ErrorCode.AI_FILE_TRASHED);
        }
        if (!repo.enabled(job.teamId())) {
            throw new BusinessException(ErrorCode.AI_FILE_SUMMARY_OFF);
        }
        if (FileAiRepository.PENDING.equals(job.status()) || FileAiRepository.RUNNING.equals(job.status())) {
            throw new BusinessException(ErrorCode.AI_FILE_SUMMARY_BUSY);
        }
        if (job.updatedAt() != null && job.updatedAt().isAfter(OffsetDateTime.now().minus(RETRY_COOLDOWN))) {
            throw new BusinessException(ErrorCode.AI_FILE_SUMMARY_TOO_SOON);
        }
        String skip = skipReason(job.name(), job.sizeBytes());
        if (skip != null) {
            repo.saveSkipped(fileId, job.versionId(), skip);
        } else {
            repo.markPending(fileId);
            enqueueAfterCommit(fileId);
        }
        FileAi ai = reader.read(fileId);
        broadcast(job.teamId(), fileId, ai);
        return ai;
    }

    /** 요약하지 않을 파일이면 그 이유, 요약할 파일이면 null */
    static String skipReason(String fileName, long sizeBytes) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!SUPPORTED_EXT.contains(ext)) {
            return UNSUPPORTED;
        }
        if (sizeBytes > MAX_BYTES) {
            return TOO_BIG;
        }
        return null;
    }

    // ------------------------------------------------------------------ 팀 설정

    @Transactional(readOnly = true)
    public AiDtos.AiSettings settings(long teamId, long userId) {
        boolean leader = teamAccess.requireMember(teamId, userId).isLeader();
        return new AiDtos.AiSettings(repo.enabled(teamId), leader);
    }

    /** 팀장만. 끄면 아직 시작하지 않은 대기를 없애요. 켜도 예전 파일을 한꺼번에 요약하지는 않아요 */
    @Transactional
    public AiDtos.AiSettings updateSettings(long teamId, long userId, AiDtos.AiSettingsRequest req) {
        teamAccess.lockLeader(teamId, userId);
        repo.setEnabled(teamId, req.fileSummary());
        if (!req.fileSummary() && reader.schemaReady()) {
            repo.clearPending(teamId);
        }
        return new AiDtos.AiSettings(req.fileSummary(), true);
    }

    // ------------------------------------------------------------------ 처리 (대기열 스레드)

    /** 대기 중인 파일 하나를 요약해요. 대기열 스레드에서만 불러요 */
    void process(long fileId) {
        if (!reader.schemaReady()) {
            return;
        }
        FileAiRepository.Job job = repo.findJob(fileId).orElse(null);
        if (job == null || !FileAiRepository.PENDING.equals(job.status())) {
            return;
        }
        if (job.trashed()) {
            return; // 대기 표시는 그대로 둬요. 복원하면 다시 처리해요
        }
        if (!repo.enabled(job.teamId())) {
            repo.clearStatus(fileId);
            broadcast(job.teamId(), fileId, reader.read(fileId));
            return;
        }
        // 대기 중에 요약 대상에서 빠진 형식은 파일을 읽거나 보내지 않고 건너뛰어요
        String skip = skipReason(job.name(), job.sizeBytes());
        if (skip != null) {
            repo.saveSkipped(job, skip);
            broadcast(job.teamId(), fileId, reader.read(fileId));
            return;
        }
        Resource content;
        try {
            content = storage.load(job.storageKey());
        } catch (RuntimeException e) {
            // 다른 팀원 PC 의 서버가 받은 파일이라 내 디스크에 없어요. 그 서버가 처리해요.
            // 줄 뒤로 보내서, 이런 파일이 앞에 쌓여도 다른 파일이 밀리지 않게 해요.
            // 다만 오래 아무 서버도 못 읽으면 실패로 끝내요 (영원히 대기로 남지 않게)
            if (repo.postpone(job, FILE_MISSING, FILE_WAIT)) {
                broadcast(job.teamId(), fileId, reader.read(fileId));
            }
            return;
        }
        if (!repo.claim(job)) {
            return; // 다른 서버가 먼저 가져갔거나, 그 사이 새 버전이 올라왔어요
        }

        int attempt = job.attempts() + 1;
        try {
            AiDtos.AiFileResult r = aiClient.summarizeFile(job.name(), content,
                    repo.teamTags(job.teamId(), TEAM_TAGS));
            List<String> lines = r == null || r.lines() == null ? List.of()
                    : r.lines().stream().filter(l -> l != null && !l.isBlank()).map(String::strip).limit(3).toList();
            if (r != null && "DONE".equals(r.status()) && !lines.isEmpty()) {
                List<String> tags = r.tags() == null ? List.of()
                        : r.tags().stream().filter(t -> t != null && !t.isBlank()).map(String::strip).distinct()
                                .limit(5).toList();
                repo.saveDone(job, String.join("\n", lines), json.writeValueAsString(tags),
                        r.model(), r.truncated() ? "내용이 길어서 앞부분만 읽고 요약했어요" : null);
            } else {
                repo.saveSkipped(job,
                        r != null && r.reason() != null ? r.reason() : UNSUPPORTED);
            }
        } catch (RuntimeException e) {
            String message = e instanceof BusinessException be ? be.getMessage() : ErrorCode.AI_FAILED.message();
            if (!(e instanceof BusinessException)) {
                log.warn("자료 요약 실패 (파일 {}): {}", fileId, e.toString());
            }
            if (attempt >= MAX_ATTEMPTS) {
                repo.saveFailed(job, message);
            } else {
                repo.retryLater(job, message);
            }
        }
        broadcast(job.teamId(), fileId, reader.read(fileId));
    }

    /**
     * 1분마다: 처리 중에 서버가 꺼져 남은 것을 되살리고, 대기 중인 파일을 줄 세워요.
     * 실패해서 1분 쉬는 중인 파일도 여기서 다시 시도돼요.
     */
    void sweep() {
        if (!reader.schemaReady()) {
            return;
        }
        repo.resetStuck(MAX_ATTEMPTS);
        for (Long id : repo.dueIds(20)) {
            queue.submit(id, this::process);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startWorker() {
        if (workerEnabled) {
            queue.every(Duration.ofSeconds(20), Duration.ofMinutes(1), this::sweep);
        }
    }

    // ------------------------------------------------------------------ 공통

    private void enqueueAfterCommit(long fileId) {
        if (workerEnabled) {
            AfterCommit.run(() -> queue.submit(fileId, this::process));
        }
    }

    private void broadcast(long teamId, long fileId, FileAi ai) {
        realtime.toTopic("/topic/teams/" + teamId + "/cloud", new AiDtos.FileAiEvent("FILE_AI_UPDATED", fileId, ai));
    }
}
