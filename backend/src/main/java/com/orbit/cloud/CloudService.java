package com.orbit.cloud;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.EntityManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.orbit.cloud.dto.CloudDtos.FileAi;
import com.orbit.cloud.dto.CloudDtos.FileDetailDto;
import com.orbit.cloud.dto.CloudDtos.FileDto;
import com.orbit.cloud.dto.CloudDtos.FileLinks;
import com.orbit.cloud.dto.CloudDtos.FolderDto;
import com.orbit.cloud.dto.CloudDtos.StorageUsage;
import com.orbit.cloud.dto.CloudDtos.RestoreFileRequest;
import com.orbit.cloud.dto.CloudDtos.UpdateFolderRequest;
import com.orbit.cloud.dto.CloudDtos.UpdateFileRequest;
import com.orbit.cloud.dto.CloudDtos.UploadResult;
import com.orbit.cloud.dto.CloudDtos.VersionDto;
import com.orbit.cloud.preview.DocumentPreviewService;
import com.orbit.cloud.storage.FileLinkSigner;
import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.ActivityRecorder;
import com.orbit.common.AfterCommit;
import com.orbit.notification.Notice;
import com.orbit.notification.NotificationService;
import com.orbit.notification.NotificationType;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.TeamLookup.UserBrief;

@Service
public class CloudService {

    private static final Logger log = LoggerFactory.getLogger(CloudService.class);

    private final FolderRepository folders;
    private final CloudFileRepository files;
    private final FileVersionRepository versions;
    private final StorageService storage;
    private final FileLinkSigner signer;
    private final TeamLookup teamAccess;
    private final ActivityRecorder activity;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final NotificationService notifications;
    private final DocumentPreviewService previews;
    private final FileAiReader aiReader;
    private final ApplicationEventPublisher events;
    private final EntityManager entities;
    private final FolderTrash folderTrash;

    CloudService(FolderRepository folders, CloudFileRepository files, FileVersionRepository versions,
                 StorageService storage, FileLinkSigner signer, TeamLookup teamAccess,
                 ActivityRecorder activity, JdbcTemplate jdbc, TransactionTemplate tx,
                 NotificationService notifications, DocumentPreviewService previews, FileAiReader aiReader,
                 ApplicationEventPublisher events, EntityManager entities, FolderTrash folderTrash) {
        this.folderTrash = folderTrash;
        this.entities = entities;
        this.aiReader = aiReader;
        this.events = events;
        this.folders = folders;
        this.files = files;
        this.versions = versions;
        this.storage = storage;
        this.signer = signer;
        this.teamAccess = teamAccess;
        this.activity = activity;
        this.jdbc = jdbc;
        this.tx = tx;
        this.notifications = notifications;
        this.previews = previews;
    }

    // ------------------------------------------------------------------ 폴더

    @Transactional(readOnly = true)
    public List<FolderDto> folders(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return folders.findByTeamIdAndDeletedAtIsNullOrderByNameAsc(teamId).stream()
                .map(f -> new FolderDto(f.getId(), f.getParentId(), f.getName(), f.getCreatedAt())).toList();
    }

    @Transactional
    public FolderDto createFolder(long teamId, long userId, String rawName, Long parentId) {
        teamAccess.requireMember(teamId, userId);
        String name = cleanName(rawName, 100);
        if (parentId != null) {
            requireFolder(parentId, teamId);
            useFolder(parentId);
        }
        files.lockFolderName(teamId, parentId, name);
        if (folders.existsName(teamId, parentId, name)) {
            throw ApiException.conflict("같은 이름의 폴더가 이미 있어요.");
        }
        Folder f = folders.save(new Folder(teamId, parentId, name, userId));
        return new FolderDto(f.getId(), f.getParentId(), f.getName(), f.getCreatedAt());
    }

    @Transactional
    public FolderDto renameFolder(long folderId, long userId, String rawName) {
        return updateFolder(folderId, userId, new UpdateFolderRequest(rawName, null, false));
    }

    /** 폴더 이름 바꾸기 · 옮기기. 둘을 한 번에 하면 새 자리에서 새 이름으로 겹침을 봐요 */
    @Transactional
    public FolderDto updateFolder(long folderId, long userId, UpdateFolderRequest req) {
        long teamId = requireFolderMember(folderId, userId);
        boolean toRoot = Boolean.TRUE.equals(req.moveToRoot());
        boolean moving = toRoot || req.parentId() != null;
        if (req.name() == null ? !moving : req.name().isBlank()) {
            throw ApiException.badRequest("폴더 이름을 입력해 주세요.");
        }
        if (moving) {
            files.lockTree(teamId);
        }
        lockFolder(folderId, "for no key update");
        Folder f = folders.findActive(folderId).orElseThrow(() -> ApiException.notFound("폴더"));
        String name = req.name() == null ? f.getName() : cleanName(req.name(), 100);
        Long parent = f.getParentId();
        if (moving) {
            parent = toRoot ? null : req.parentId();
            if (parent != null) {
                requireTarget(folderId, teamId, parent);
            }
        }
        boolean moved = !Objects.equals(parent, f.getParentId());
        if (moved) {
            // 맨 위 "Launchpad 설계도" 바로 아래라는 자리로 설계도 폴더를 알아봐요
            if (topLaunchpad(f.getId()) || f.getParentId() != null && topLaunchpad(f.getParentId())) {
                throw ApiException.conflict("설계도 폴더는 옮길 수 없어요.");
            }
            if (parent != null && topLaunchpad(parent)) {
                throw ApiException.conflict("설계도 폴더 안으로는 옮길 수 없어요.");
            }
        }
        if (moved || !name.equals(f.getName())) {
            files.lockFolderName(teamId, parent, name);
            if (folders.existsName(teamId, parent, name)) {
                throw ApiException.conflict(moved ? "옮길 곳에 같은 이름의 폴더가 있어요." : "같은 이름의 폴더가 이미 있어요.");
            }
        }
        f.rename(name);
        f.moveTo(parent);
        return new FolderDto(f.getId(), f.getParentId(), f.getName(), f.getCreatedAt());
    }

    /** 옮길 곳을 잡아요. 다른 팀의 행은 잠그지 않아요 */
    private void requireTarget(long folderId, long teamId, long targetId) {
        if (jdbc.queryForList("select id from folders where id = ? and team_id = ? and deleted_at is null "
                + "for key share", Long.class, targetId, teamId).isEmpty()) {
            throw ApiException.notFound("폴더");
        }
        Boolean inside = jdbc.queryForObject("""
                with recursive up(id, parent_id) as (
                    select id, parent_id from folders where id = ?
                    union
                    select f.id, f.parent_id from folders f join up on f.id = up.parent_id
                )
                select exists (select 1 from up where id = ?)""", Boolean.class, targetId, folderId);
        if (Boolean.TRUE.equals(inside)) {
            throw ApiException.badRequest("폴더를 자기 안으로 옮길 수 없어요.");
        }
    }

    private boolean topLaunchpad(long folderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from folders where id = ? and parent_id is null and name = ?)",
                Boolean.class, folderId, CloudBundles.LAUNCHPAD_ROOT));
    }

    /** 빈 폴더만 휴지통으로. 안에 든 것까지는 FolderTrash.delete */
    public void deleteFolder(long folderId, long userId) {
        folderTrash.delete(folderId, userId, false);
    }

    private long requireFolderMember(long folderId, long userId) {
        long teamId = jdbc.queryForList("select team_id from folders where id = ? and deleted_at is null",
                        Long.class, folderId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("폴더"));
        teamAccess.requireMember(teamId, userId);
        return teamId;
    }

    /** 폴더에 무언가를 넣기 전에: 그사이 지워지지 않게 잡아요. 잠금 순서는 폴더 → 이름 → 파일 행 */
    private void useFolder(long folderId) {
        lockFolder(folderId, "for key share");
    }

    private void lockFolder(long folderId, String mode) {
        if (!tryLockFolder(folderId, mode)) {
            throw ApiException.notFound("폴더");
        }
    }

    private boolean tryLockFolder(long folderId, String mode) {
        return !jdbc.queryForList("select id from folders where id = ? and deleted_at is null " + mode,
                Long.class, folderId).isEmpty();
    }

    // ------------------------------------------------------------------ 파일 목록

    @Transactional(readOnly = true)
    public List<FileDto> list(long teamId, long userId, Long folderId, String q, String tag) {
        teamAccess.requireMember(teamId, userId);
        List<CloudFile> list;
        if (tag != null && !tag.isBlank()) {
            // AI 가 붙인 태그로 거르기 (팀 전체에서)
            List<Long> ids = aiReader.fileIdsWithTag(teamId, tag.strip());
            Map<Long, CloudFile> found = new HashMap<>();
            files.findAllById(ids).forEach(f -> found.put(f.getId(), f));
            list = ids.stream().map(found::get).filter(f -> f != null).toList();
        } else if (q != null && !q.isBlank()) {
            String pattern = "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            list = files.searchByName(teamId, pattern);
        } else {
            if (folderId != null) {
                requireFolder(folderId, teamId);
            }
            list = files.findInFolder(teamId, folderId);
        }
        return toDtos(list);
    }

    @Transactional(readOnly = true)
    public List<FileDto> trash(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return toDtos(files.findTrash(teamId));
    }

    @Transactional(readOnly = true)
    public FileDetailDto detail(long fileId, long userId) {
        CloudFile f = requireFile(fileId, userId);
        List<FileVersion> vs = versions.findByFileIdOrderByVersionNoDesc(fileId);
        Set<Long> uids = new HashSet<>();
        vs.forEach(v -> {
            if (v.getUploadedBy() != null) {
                uids.add(v.getUploadedBy());
            }
        });
        Map<Long, UserBrief> users = teamAccess.users(f.getTeamId(), uids);
        List<VersionDto> vds = vs.stream().map(v -> new VersionDto(v.getId(), v.getVersionNo(), v.getSizeBytes(),
                v.getMimeType(), FileTypes.kind(f.getName(), v.getMimeType()), v.getUploadedBy() == null ? null : users.get(v.getUploadedBy()), v.getCreatedAt()))
                .toList();
        return new FileDetailDto(toDtos(List.of(f)).getFirst(), vds);
    }

    @Transactional(readOnly = true)
    public StorageUsage usage(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        return jdbc.queryForObject("""
                select coalesce(sum(v.size_bytes) filter (where f.deleted_at is null), 0),
                       count(distinct f.id) filter (where f.deleted_at is null),
                       coalesce(sum(v.size_bytes) filter (where f.deleted_at is not null), 0)
                from files f join file_versions v on v.file_id = f.id
                where f.team_id = ?""",
                (rs, i) -> new StorageUsage(rs.getLong(1), rs.getLong(2), rs.getLong(3)), teamId);
    }

    // ------------------------------------------------------------------ 업로드

    /**
     * 파일 올리기. 같은 폴더에 같은 이름의 파일이 있으면 새 버전으로 올라가요.
     * 내용을 먼저 저장소에 쓰고, DB 기록은 그다음에 한 트랜잭션으로 해요. (DB 가 실패하면 저장한 내용을 지워요)
     */
    public UploadResult upload(long teamId, long userId, Long folderId, MultipartFile part) {
        return upload(teamId, userId, folderId, part, Naming.NEW_VERSION);
    }

    /**
     * 할 일 제출에 붙이는 파일 올리기. 팀원들이 "보고서.pdf" 처럼 같은 이름을 많이 써서,
     * 다른 사람이 올린 파일이면 새 버전으로 덮지 않고 "보고서 (2).pdf" 처럼 따로 올려요. 내 파일이면 새 버전이에요
     */
    public UploadResult uploadFromTask(long teamId, long userId, Long folderId, MultipartFile part) {
        return upload(teamId, userId, folderId, part, Naming.OWN_VERSION);
    }

    /** 같은 폴더에 같은 이름이 있을 때: 새 버전으로 / 내 파일일 때만 새 버전으로 / 늘 따로 (내용이 같으면 그 파일을 써요) */
    private enum Naming { NEW_VERSION, OWN_VERSION, SEPARATE }

    /**
     * 채팅방에 첨부한 파일 올리기. 제목이 아니라 내용(SHA-256)으로 같은 파일인지 봐요.
     * <ul>
     *   <li>팀 클라우드에 내용이 같은 파일이 있으면(휴지통 제외) 제목이 달라도 또 올리지 않고 그 파일을 써요</li>
     *   <li>제목만 같고 내용이 다르면 덮지 않고 "이름 (2).png" 처럼 따로 올려요</li>
     * </ul>
     */
    public UploadResult uploadFromChat(long teamId, long userId, Long folderId, MultipartFile part) {
        return upload(teamId, userId, folderId, part, Naming.SEPARATE);
    }

    private UploadResult upload(long teamId, long userId, Long folderId, MultipartFile part, Naming naming) {
        boolean byContent = naming == Naming.SEPARATE;
        teamAccess.requireMember(teamId, userId);
        if (part == null || part.isEmpty()) {
            throw ApiException.badRequest("빈 파일은 올릴 수 없어요.");
        }
        String original = cleanName(part.getOriginalFilename(), 255);
        String mime = FileTypes.detectMime(original, part.getContentType());
        String folderName = folderId == null ? null : requireFolder(folderId, teamId).getName();

        String hash;
        try (InputStream in = part.getInputStream()) {
            hash = sha256(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (byContent) {
            fillMissingHashes(teamId, part.getSize());
            CloudFile same = findSameContent(teamId, hash);
            if (same != null) {
                return new UploadResult(toDtos(List.of(same)).getFirst(), false);
            }
        }

        StoredObject stored;
        try (InputStream in = part.getInputStream()) {
            stored = storage.save(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        boolean[] reused = {false};
        boolean[] begun = {false};
        try {
            UploadResult result = tx.execute(status -> {
                // 저장됐는지 모르는 실패(커밋 중에 끊김)에서는 지우지 않아요. 저장된 파일의 내용이 사라질 수 있어요
                AfterCommit.onRollback(() -> storage.deleteQuietly(stored.key()));
                begun[0] = true;
                if (folderId != null) {
                    useFolder(folderId); // 내용을 쓰는 동안 폴더가 지워졌을 수 있어요
                }
                if (byContent) {
                    // 같은 사진 여러 장을 한꺼번에 올려도 하나만 남게, 같은 내용끼리 차례로 한 번 더 봐요
                    files.advisoryLock("orbit-content:" + teamId + ":" + hash);
                    CloudFile same = findSameContent(teamId, hash);
                    if (same != null) {
                        reused[0] = true;
                        return new UploadResult(toDtos(List.of(same)).getFirst(), false);
                    }
                }
                String name = byContent || naming == Naming.OWN_VERSION && othersFile(teamId, userId, folderId, original)
                        ? files.lockFreeName(teamId, folderId, original) : original;
                files.lockName(teamId, folderId, name); // 같은 이름을 동시에 올리면 차례로 (새 버전이 돼요)
                CloudFile file = files.findActiveByName(teamId, folderId, name).orElse(null);
                boolean newVersion = file != null;
                if (file == null) {
                    file = files.save(new CloudFile(teamId, folderId, name, userId));
                }
                int next = versions.maxVersion(file.getId()) + 1;
                FileVersion v = new FileVersion(file.getId(), next, stored.key(), stored.sizeBytes(), mime, userId);
                v.setContentHash(hash);
                versions.save(v);
                file.setCurrentVersion(v.getId());
                files.flush();
                if (FileTypes.convertible(name)) {
                    // PPT·워드·엑셀은 미리 PDF 로 바꿔 둬요 (저장이 끝난 뒤 뒤에서 시작)
                    previews.ensure(v.getId(), FileTypes.ext(name), stored.key(), stored.sizeBytes());
                }

                activity.record(teamId, userId, "UPLOAD", "FILE", file.getId());
                String text = newVersion ? "'" + name + "' 새 버전(v" + next + ")을 올렸어요"
                        : "'" + name + "' 파일을 올렸어요";
                // 팀원에게는 알림(알림 센터 "파일" 탭)으로만 알려요. 팀 대화방에는 올리지 않아요 (대화가 묻혀서)
                notifyUpload(teamId, userId, file.getId(), text, folderName, stored.sizeBytes());
                // AI 자료 요약이 받아서 요약 대기열에 넣어요 (같은 트랜잭션 안에서)
                events.publishEvent(new CloudFileUploaded(teamId, file.getId(), v.getId(), name,
                        stored.sizeBytes()));
                return new UploadResult(toDtos(List.of(file)).getFirst(), newVersion);
            });
            if (reused[0]) {
                storage.deleteQuietly(stored.key()); // 이미 있는 파일을 쓰니 방금 저장한 내용은 필요 없어요
            }
            return result;
        } catch (RuntimeException e) {
            if (!begun[0]) {
                storage.deleteQuietly(stored.key()); // DB 에 닿기도 전에 실패했어요
            }
            throw e;
        }
    }

    /** 같은 이름의 파일이 있고, 내가 올린 것이 아닌지 */
    private boolean othersFile(long teamId, long userId, Long folderId, String name) {
        files.lockName(teamId, folderId, name);
        return files.findActiveByName(teamId, folderId, name)
                .filter(f -> f.getUploadedBy() == null || f.getUploadedBy() != userId).isPresent();
    }

    /** 지금 버전의 내용이 똑같은 팀 클라우드 파일 (휴지통 제외). 여러 개면 먼저 올린 것, 없으면 null */
    private CloudFile findSameContent(long teamId, String hash) {
        return jdbc.queryForList("""
                select f.id from files f join file_versions v on v.id = f.current_version_id
                 where f.team_id = ? and f.deleted_at is null and v.content_hash = ?
                 order by f.id limit 1""", Long.class, teamId, hash)
                .stream().findFirst().flatMap(files::findById).orElse(null);
    }

    /** 해시가 없는 예전 파일 중 크기가 같은 것만 내용을 읽어 채워요 (크기가 다르면 같은 파일일 수 없어요) */
    private void fillMissingHashes(long teamId, long sizeBytes) {
        record Old(long versionId, String key) {
        }
        List<Old> olds = jdbc.query("""
                select v.id, v.storage_key from files f join file_versions v on v.id = f.current_version_id
                 where f.team_id = ? and f.deleted_at is null and v.size_bytes = ? and v.content_hash is null""",
                (rs, i) -> new Old(rs.getLong(1), rs.getString(2)), teamId, sizeBytes);
        for (Old old : olds) {
            try (InputStream in = storage.load(old.key()).getInputStream()) {
                jdbc.update("update file_versions set content_hash = ? where id = ?", sha256(in), old.versionId());
            } catch (IOException | RuntimeException e) {
                // 내용을 못 읽는 옛 파일은 건너뛰어요. 그 파일과는 다른 것으로 보고 새로 올려요
                log.warn("파일 내용을 읽지 못해 견주지 못했어요 (version {}): {}", old.versionId(), e.toString());
            }
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return sha256(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(InputStream in) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), digest));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 파일을 올리면 올린 사람을 뺀 팀원 모두에게 알림 (알림 센터 "파일" 탭) */
    private void notifyUpload(long teamId, long uploaderId, long fileId, String text, String folderName,
                              long sizeBytes) {
        String uploader = teamAccess.user(teamId, uploaderId).name();
        String where = folderName == null ? "팀 클라우드" : "'" + folderName + "' 폴더";
        notifications.send(
                Notice.of(NotificationType.FILE, teamId, uploader + "님이 " + text)
                        .push("파일을 올렸어요")
                        .body(where + " · " + readableSize(sizeBytes))
                        .link("/teams/" + teamId + "/cloud?file=" + fileId)
                        .from(uploaderId),
                teamAccess.members(teamId).stream().map(TeamLookup.UserBrief::id).toList());
    }

    static String readableSize(long bytes) {
        if (bytes < 1024) {
            return bytes + "B";
        }
        String[] units = {"KB", "MB", "GB"};
        double v = bytes;
        int i = -1;
        do {
            v /= 1024;
            i++;
        } while (v >= 1024 && i < units.length - 1);
        return (v >= 10 ? String.format("%.0f", v) : String.format("%.1f", v)) + units[i];
    }

    // ------------------------------------------------------------------ 수정·휴지통

    @Transactional
    public FileDto update(long fileId, long userId, UpdateFileRequest req) {
        CloudFile f = requireFile(fileId, userId);
        if (f.isTrashed()) {
            throw ApiException.badRequest("휴지통에 있는 파일은 먼저 복원해 주세요.");
        }
        Long targetFolder = f.getFolderId();
        if (req.moveToRoot()) {
            targetFolder = null;
        } else if (req.folderId() != null) {
            requireFolder(req.folderId(), f.getTeamId());
            targetFolder = req.folderId();
        }
        String original = f.getName();
        Long originalFolder = f.getFolderId();
        String name = req.name() == null ? original : cleanName(req.name(), 255);
        // 복원과 같은 순서: 갈 폴더 → 이름 → 파일 행. 그사이 폴더째 지워졌는지 잠근 뒤에 다시 봐요
        if (targetFolder != null && !targetFolder.equals(originalFolder)) {
            useFolder(targetFolder);
        }
        files.lockName(f.getTeamId(), targetFolder, name);
        lockFile(f);
        if (f.isTrashed()) {
            throw ApiException.badRequest("휴지통에 있는 파일은 먼저 복원해 주세요.");
        }
        if (!f.getName().equals(original) || !Objects.equals(f.getFolderId(), originalFolder)) {
            throw ApiException.conflict("그사이 파일이 바뀌었어요. 다시 해 주세요.");
        }
        if (!name.equals(original) || !Objects.equals(targetFolder, originalFolder)) {
            files.findActiveByName(f.getTeamId(), targetFolder, name)
                    .filter(other -> !other.getId().equals(f.getId()))
                    .ifPresent(other -> {
                        throw ApiException.conflict("그 위치에 같은 이름의 파일이 있어요.");
                    });
            f.rename(name);
            f.moveTo(targetFolder);
        }
        return toDtos(List.of(f)).getFirst();
    }

    /** 파일 행을 잠그고 다시 읽어요 (잠그기 전에 읽은 값은 옛것일 수 있어요) */
    private void lockFile(CloudFile f) {
        files.findForUpdate(f.getId()).orElseThrow(() -> ApiException.notFound("파일"));
        entities.refresh(f);
    }

    @Transactional
    public void moveToTrash(long fileId, long userId) {
        CloudFile f = requireFile(fileId, userId);
        lockFile(f);
        if (!f.isTrashed()) {
            f.trash(); // 이미 휴지통이면 폴더 묶음의 시각을 덮지 않아요
        }
    }

    /**
     * 휴지통 비우기: 이 팀 휴지통의 폴더 · 파일을 모두 영구 삭제해요 (되돌릴 수 없어요).
     * DB 기록(버전·댓글·미리보기 등은 함께 지워져요)을 먼저 지우고, 저장된 내용은 commit 뒤에 지워요.
     *
     * @return 지운 파일 수
     */
    @Transactional
    public int emptyTrash(long teamId, long userId) {
        return folderTrash.purge(teamId, userId, null, null, null);
    }

    /** 휴지통에서 적힌 파일만 영구 삭제. only 가 null 이면 전부 */
    @Transactional
    public int emptyTrash(long teamId, long userId, List<Long> only) {
        return folderTrash.purge(teamId, userId, only, null, null);
    }

    @Transactional
    public FileDto restore(long fileId, long userId) {
        return restore(fileId, userId, RestoreFileRequest.AS_IS);
    }

    /**
     * 휴지통에서 되돌려요. 기본은 원래 폴더·원래 이름 (원래 폴더가 지워졌으면 최상위).
     * req.folderId / toRoot 로 다른 곳에, req.name 으로 다른 이름으로 복원할 수 있어요 (같은 이름이 있을 때)
     */
    @Transactional
    public FileDto restore(long fileId, long userId, RestoreFileRequest req) {
        CloudFile f = requireFile(fileId, userId);
        if (!f.isTrashed()) {
            return toDtos(List.of(f)).getFirst();
        }
        // 폴더를 먼저 잡아요. 파일 행을 먼저 잠그면, 폴더 삭제(폴더 → 휴지통 파일의 folder_id 비우기)와 서로 기다려요
        Long target = f.getFolderId();
        if (req.toRoot()) {
            target = null;
        } else if (req.folderId() != null) {
            requireFolder(req.folderId(), f.getTeamId());
            useFolder(req.folderId());
            target = req.folderId();
        } else if (target != null && !tryLockFolder(target, "for key share")) {
            target = null; // 원래 폴더가 지워졌으면 최상위로
        }
        // 이름을 먼저, 파일 행을 다음에 잠가요. 업로드 · 문서 저장과 순서가 다르면 서로 기다려요
        String original = f.getName();
        String name = req.name() == null || req.name().isBlank() ? original : cleanName(req.name(), 255);
        files.lockName(f.getTeamId(), target, name);
        // 휴지통 비우기와 겹치면 끝날 때까지 기다려요. 그사이 지워졌으면 없는 파일이에요
        files.findForUpdate(fileId).orElseThrow(() -> ApiException.notFound("파일"));
        entities.refresh(f); // 잠그기 전에 읽은 값이라 다시 읽어요
        if (!f.isTrashed()) {
            return toDtos(List.of(f)).getFirst(); // 그사이 다른 요청이 되돌렸어요
        }
        if (!f.getName().equals(original)) {
            throw ApiException.conflict("그사이 파일이 바뀌었어요. 다시 복원해 주세요.");
        }
        if (files.findActiveByName(f.getTeamId(), target, name).isPresent()) {
            throw ApiException.conflict("복원할 곳에 같은 이름의 파일이 이미 있어요. 다른 이름으로 복원해 주세요.");
        }
        f.moveTo(target);
        f.rename(name);
        f.restore();
        return toDtos(List.of(f)).getFirst();
    }

    // ------------------------------------------------------------------ 다운로드·미리보기

    /**
     * 서명된 다운로드·미리보기 주소를 만들어요 (10분 유효).
     * PPT·워드·엑셀은 PDF 로 바꾼 결과를 보여 줘요. 아직 없으면 여기서 변환을 시작해요 (예전에 올린 파일도)
     */
    @Transactional
    public FileLinks links(long fileId, long userId, Long versionId) {
        CloudFile f = requireFile(fileId, userId);
        FileVersion v = version(f, versionId);
        String base = "/api/files/content?token=";
        String download = base + signer.sign(f.getId(), v.getId(), userId, false);
        if (FileTypes.convertible(f.getName())) {
            DocumentPreviewService.State s = previews.ensure(v.getId(), FileTypes.ext(f.getName()),
                    v.getStorageKey(), v.getSizeBytes());
            String preview = s.status() == DocumentPreviewService.Status.READY
                    ? base + signer.signConverted(f.getId(), v.getId(), userId) : null;
            return new FileLinks(download, preview, signer.ttlSeconds(), s.status().name(), s.error());
        }
        String preview = FileTypes.previewable(f.getName(), v.getMimeType())
                ? base + signer.sign(f.getId(), v.getId(), userId, true) : null;
        return new FileLinks(download, preview, signer.ttlSeconds(), null, null);
    }

    public record Content(String fileName, String contentType, boolean inline,
                          org.springframework.core.io.Resource resource, long size) {
    }

    /** 서명 토큰을 확인하고 내용을 돌려줘요. 그사이 팀에서 나갔으면 막아요 */
    @Transactional(readOnly = true)
    public Content content(String token) {
        FileLinkSigner.Claims c = signer.verify(token);
        CloudFile f = files.findById(c.fileId()).orElseThrow(() -> ApiException.notFound("파일"));
        teamAccess.requireMember(f.getTeamId(), c.userId());
        FileVersion v = versions.findById(c.versionId())
                .filter(x -> x.getFileId().equals(f.getId()))
                .orElseThrow(() -> ApiException.notFound("파일 버전"));
        if (c.converted()) {
            DocumentPreviewService.State s = previews.find(v.getId());
            if (s == null || s.status() != DocumentPreviewService.Status.READY) {
                throw ApiException.notFound("미리보기");
            }
            return new Content(baseName(f.getName()) + ".pdf", "application/pdf", true,
                    storage.load(s.storageKey()), 0);
        }
        boolean inline = c.inline() && FileTypes.previewable(f.getName(), v.getMimeType());
        String type = inline ? FileTypes.inlineContentType(f.getName(), v.getMimeType())
                : (v.getMimeType() == null ? "application/octet-stream" : v.getMimeType());
        return new Content(f.getName(), type, inline, storage.load(v.getStorageKey()), v.getSizeBytes());
    }

    // ------------------------------------------------------------------ 내부

    private static String baseName(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private FileVersion version(CloudFile f, Long versionId) {
        Long id = versionId != null ? versionId : f.getCurrentVersionId();
        if (id == null) {
            throw ApiException.notFound("파일 내용");
        }
        return versions.findById(id).filter(v -> v.getFileId().equals(f.getId()))
                .orElseThrow(() -> ApiException.notFound("파일 버전"));
    }

    // ---------- 즐겨찾기 (회원마다 따로)

    /** 이 팀에서 내가 즐겨찾기한 파일 (휴지통에 있는 것은 빼고, 최근에 넣은 것부터) */
    @Transactional(readOnly = true)
    public List<FileDto> favorites(long teamId, long userId) {
        teamAccess.requireMember(teamId, userId);
        List<Long> ids = jdbc.queryForList("""
                select cf.file_id from cloud_favorites cf join files f on f.id = cf.file_id
                where cf.user_id = ? and f.team_id = ? and f.deleted_at is null
                order by cf.created_at desc, cf.file_id desc
                """, Long.class, userId, teamId);
        Map<Long, CloudFile> found = new HashMap<>();
        files.findAllById(ids).forEach(f -> found.put(f.getId(), f));
        return toDtos(ids.stream().map(found::get).filter(f -> f != null).toList());
    }

    /** 즐겨찾기 넣기·빼기. 여러 번 불러도 같아요 */
    @Transactional
    public void setFavorite(long fileId, long userId, boolean on) {
        CloudFile f = requireFile(fileId, userId);
        if (!on) {
            jdbc.update("delete from cloud_favorites where user_id = ? and file_id = ?", userId, fileId);
            return;
        }
        if (f.isTrashed()) {
            throw ApiException.badRequest("휴지통에 있는 파일은 즐겨찾기에 넣을 수 없어요.");
        }
        jdbc.update("insert into cloud_favorites (user_id, file_id) values (?, ?) on conflict do nothing", userId, fileId);
    }

    private CloudFile requireFile(long fileId, long userId) {
        CloudFile f = files.findById(fileId).orElseThrow(() -> ApiException.notFound("파일"));
        teamAccess.requireMember(f.getTeamId(), userId);
        return f;
    }

    private Folder requireFolder(long folderId, long teamId) {
        Folder f = folders.findActive(folderId).orElseThrow(() -> ApiException.notFound("폴더"));
        if (f.getTeamId() != teamId) {
            throw ApiException.notFound("폴더");
        }
        return f;
    }

    /** 이름 정리: 경로 구분자·제어 문자 제거, 앞뒤 공백 제거 */
    static String cleanName(String raw, int max) {
        String n = raw == null ? "" : raw;
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) {
            n = n.substring(slash + 1);
        }
        n = n.replaceAll("[\\p{Cntrl}]", "").strip();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            throw ApiException.badRequest("이름을 입력해 주세요.");
        }
        if (n.length() > max) {
            throw ApiException.badRequest("이름은 " + max + "자까지예요.");
        }
        return n;
    }

    private List<FileDto> toDtos(List<CloudFile> list) {
        Set<Long> vids = new HashSet<>();
        list.forEach(f -> {
            if (f.getCurrentVersionId() != null) {
                vids.add(f.getCurrentVersionId());
            }
        });
        Map<Long, FileVersion> vmap = new HashMap<>();
        versions.findByIdIn(vids).forEach(v -> vmap.put(v.getId(), v));
        Set<Long> uids = new HashSet<>();
        list.forEach(f -> {
            if (f.getUploadedBy() != null) {
                uids.add(f.getUploadedBy());
            }
        });
        vmap.values().forEach(v -> {
            if (v.getUploadedBy() != null) {
                uids.add(v.getUploadedBy());
            }
        });
        // 한 번에 바꾸는 파일은 모두 같은 팀 것이에요
        Map<Long, UserBrief> users = list.isEmpty() ? Map.of() : teamAccess.users(list.getFirst().getTeamId(), uids);
        Map<Long, FileAi> ai = aiReader.read(list.stream().map(CloudFile::getId).toList());
        return list.stream().map(f -> {
            FileVersion v = f.getCurrentVersionId() == null ? null : vmap.get(f.getCurrentVersionId());
            String mime = v == null ? null : v.getMimeType();
            Long by = v != null && v.getUploadedBy() != null ? v.getUploadedBy() : f.getUploadedBy();
            return new FileDto(f.getId(), f.getFolderId(), f.getName(), FileTypes.kind(f.getName(), mime),
                    FileTypes.previewable(f.getName(), mime)
                            || (FileTypes.convertible(f.getName()) && previews.enabled()),
                    v == null ? 0 : v.getSizeBytes(), mime,
                    v == null ? 0 : v.getVersionNo(), by == null ? null : users.get(by), f.getCreatedAt(),
                    v == null ? f.getCreatedAt() : v.getCreatedAt(), f.getDeletedAt(),
                    ai.getOrDefault(f.getId(), FileAi.none(FileAiReader.summarizable(f.getName()))));
        }).toList();
    }
}
