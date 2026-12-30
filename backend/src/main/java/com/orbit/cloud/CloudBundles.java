package com.orbit.cloud;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.orbit.cloud.storage.StorageService;
import com.orbit.cloud.storage.StorageService.StoredObject;
import com.orbit.common.ApiException;

/**
 * 커뮤니티 발사가 팀 클라우드에 글 파일 묶음을 넣는 곳. 업로드(CloudService.upload)와 달리 파일마다 알림 · 활동 기록 ·
 * AI 요약이 따라오지 않아요. 커뮤니티가 클라우드 표를 직접 고치지 않도록 클라우드 쪽에 둬요.
 * 설계: docs/커뮤니티-발사-클라우드-설계.md 5-1
 */
@Component
public class CloudBundles {

    private static final Logger log = LoggerFactory.getLogger(CloudBundles.class);

    public static final String LAUNCHPAD_ROOT = "Launchpad 설계도";
    private static final int FOLDER_TRIES = 1000;

    public record Doc(String name, String text) {
    }

    public record Stored(String name, String key, long sizeBytes, String mime) {
    }

    public record Bundle(long folderId, int fileCount) {
    }

    private final StorageService storage;
    private final FolderRepository folders;
    private final CloudFileRepository files;
    private final FileVersionRepository versions;
    private final JdbcTemplate jdbc;

    CloudBundles(StorageService storage, FolderRepository folders, CloudFileRepository files,
                 FileVersionRepository versions, JdbcTemplate jdbc) {
        this.storage = storage;
        this.folders = folders;
        this.files = files;
        this.versions = versions;
        this.jdbc = jdbc;
    }

    /**
     * 저장소에 먼저 써요. 트랜잭션이 되돌려지면 지워요.
     * 커밋 결과를 모를 때는 지우지 않아요 (살아 있는 파일의 내용이 없어질 수 있어서)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Stored> store(List<Doc> docs) {
        List<Stored> out = new ArrayList<>();
        for (Doc doc : docs) {
            byte[] bytes = doc.text().getBytes(StandardCharsets.UTF_8);
            StoredObject saved = storage.save(new ByteArrayInputStream(bytes));
            // 하나 쓸 때마다 바로 정리를 걸어서, 다음 것이 실패해도 앞의 것이 지워져요
            cleanOnRollback(saved.key());
            out.add(new Stored(doc.name(), saved.key(), saved.sizeBytes(), mimeOf(doc.name())));
        }
        return out;
    }

    /** 맨 위에서 이름으로 폴더를 찾고 없으면 만들어요 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long topFolder(long teamId, long userId, String name) {
        files.lockFolderName(teamId, null, name);
        List<Long> tops = jdbc.queryForList("select id from folders where team_id = ? and parent_id is null "
                + "and name = ? and deleted_at is null order by id for key share", Long.class, teamId, name);
        return tops.isEmpty()
                ? folders.save(new Folder(teamId, null, name, userId)).getId() : tops.getFirst();
    }

    /** 폴더와 파일 줄 만들기. 부르는 쪽 트랜잭션 안에서만 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Bundle attach(long teamId, long userId, String parent, String title, List<Stored> stored) {
        long parentId = topFolder(teamId, userId, parent);
        Long folderId = null;
        for (int i = 1; i <= FOLDER_TRIES && folderId == null; i++) {
            String candidate = i == 1 ? title : title + " (" + i + ")";
            files.lockFolderName(teamId, parentId, candidate);
            if (!folders.existsName(teamId, parentId, candidate)) {
                folderId = folders.save(new Folder(teamId, parentId, candidate, userId)).getId();
            }
        }
        if (folderId == null) {
            throw ApiException.conflict("같은 이름의 폴더가 너무 많아요. 폴더를 정리한 뒤 다시 해 주세요.");
        }
        List<CloudFile> created = new ArrayList<>();
        for (Stored s : stored) {
            CloudFile file = files.save(new CloudFile(teamId, folderId, s.name(), userId));
            FileVersion v = versions.save(new FileVersion(file.getId(), 1, s.key(), s.sizeBytes(), s.mime(), userId));
            file.setCurrentVersion(v.getId());
            created.add(file);
        }
        files.flush();
        return new Bundle(folderId, created.size());
    }

    /** 폴더가 아직 이 팀에 있는지 */
    public boolean folderExists(long teamId, long folderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from folders where id = ? and team_id = ? and deleted_at is null)", Boolean.class, folderId, teamId));
    }

    public Map<Long, Long> existingFolders(List<Long> ids) {
        Long[] unique = ids.stream().filter(Objects::nonNull).distinct().toArray(Long[]::new);
        if (unique.length == 0) {
            return Map.of();
        }
        return jdbc.query("select id, team_id from folders where id = any (?) and deleted_at is null",
                (rs, i) -> Map.entry(rs.getLong(1), rs.getLong(2)), (Object) unique)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** 발사로 받은 폴더인지 (휴지통에서 되돌릴 자리를 정할 때) */
    boolean receivedFolder(long folderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from community.recipe_follows where folder_id = ?)", Boolean.class, folderId));
    }

    /** 파일 묶음을 받은 때: 어느 팀에 누가 언제 */
    public record Delivery(long teamId, long userId, Instant at) {
    }

    public record Received(long teamId, long fileId) {
    }

    /** files 는 팀마다 하나 (가장 새 파일). unreadable 은 내용을 못 읽어 확인하지 못한 파일 수 */
    public record Search(List<Received> files, int unreadable) {
    }

    /**
     * 받은 파일 가운데 내용이 이 글과 같은 것을 팀마다 하나씩 찾아요. 휴지통에 있는 것은 빼요.
     * 폴더와 이름은 보지 않아서 옮기거나 이름을 바꿔도 찾고, 첫 버전으로 견줘서 새 버전을 올려도 찾아요.
     * 사람이 따로 올린 같은 내용의 파일을 고르지 않게, 첫 버전이 받은 때의 2분 전 ~ 10분 뒤인 것만 봐요.
     * 해시가 비어 있으면 저장소의 원래 바이트로 채워요 (CloudService 와 같은 기준). 트랜잭션 밖에서 불러요
     */
    public Search findReceived(List<Delivery> deliveries, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String hash = sha256(new ByteArrayInputStream(bytes));
        record Candidate(long fileId, long versionId, String key, String hash) {
        }
        Map<Long, Long> newest = new LinkedHashMap<>();
        Map<Long, String> hashes = new HashMap<>(); // 같은 버전을 두 번 읽지 않게
        Set<Long> unreadable = new HashSet<>();
        for (Delivery d : deliveries) {
            List<Candidate> candidates = jdbc.query("""
                    select f.id, v.id, v.storage_key, v.content_hash
                      from files f
                      join file_versions v on v.file_id = f.id
                       and v.version_no = (select min(x.version_no) from file_versions x where x.file_id = f.id)
                     where f.team_id = ? and f.deleted_at is null and v.uploaded_by = ? and v.size_bytes = ?
                       and v.created_at between ? and ?
                    """, (rs, i) -> new Candidate(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)),
                    d.teamId(), d.userId(), (long) bytes.length,
                    d.at().minusSeconds(120).atOffset(ZoneOffset.UTC), d.at().plusSeconds(600).atOffset(ZoneOffset.UTC));
            for (Candidate c : candidates) {
                String found = c.hash() != null ? c.hash() : hashes.get(c.versionId());
                if (found == null && !unreadable.contains(c.versionId())) {
                    try (InputStream in = storage.load(c.key()).getInputStream()) {
                        found = sha256(in);
                        jdbc.update("update file_versions set content_hash = ? where id = ?", found, c.versionId());
                        hashes.put(c.versionId(), found);
                    } catch (IOException | RuntimeException e) {
                        log.warn("파일 내용을 읽지 못해 확인하지 못했어요 (version {}): {}", c.versionId(), e.toString());
                        unreadable.add(c.versionId());
                    }
                }
                if (hash.equals(found)) {
                    newest.merge(d.teamId(), c.fileId(), Math::max);
                }
            }
        }
        return new Search(newest.entrySet().stream().map(e -> new Received(e.getKey(), e.getValue())).toList(),
                unreadable.size());
    }

    private static String sha256(InputStream in) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            in.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(), digest));
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        return lower.endsWith(".md") ? "text/markdown" : "text/plain";
    }

    /** 롤백으로 끝났을 때만 지워요 (STATUS_UNKNOWN 은 지우지 않아요) */
    private void cleanOnRollback(String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    storage.deleteQuietly(key);
                }
            }
        });
    }
}
