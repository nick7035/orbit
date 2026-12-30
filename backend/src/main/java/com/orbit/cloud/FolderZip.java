package com.orbit.cloud;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.orbit.cloud.storage.FileLinkSigner;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

@Service
public class FolderZip {

    private static final Logger log = LoggerFactory.getLogger(FolderZip.class);
    private static final long MAX_BYTES = 200L * 1024 * 1024;
    private static final String TOO_BIG = "폴더가 너무 커서 ZIP 으로 받을 수 없어요 (파일 500개 · 200MB까지). 파일을 골라서 받아 주세요.";
    private final Path directory = Path.of(System.getProperty("java.io.tmpdir"), "orbit-zip");
    private final Set<Long> active = new HashSet<>();
    private final FolderRepository folders;
    private final JdbcTemplate jdbc;
    private final TeamLookup teams;
    private final FileLinkSigner signer;
    private final StorageService storage;
    private final TransactionTemplate read;

    FolderZip(FolderRepository folders, JdbcTemplate jdbc, TeamLookup teams, FileLinkSigner signer,
              StorageService storage, PlatformTransactionManager manager) {
        this.folders = folders;
        this.jdbc = jdbc;
        this.teams = teams;
        this.signer = signer;
        this.storage = storage;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
    }

    public record Link(String downloadUrl, String fileName, int fileCount, long sizeBytes) {
    }

    private record Item(long folderId, String name, String key, long size) {
    }

    private record Plan(String name, long size, List<Item> items, Map<Long, ZipNames.Directory> paths) {
    }

    public Link link(long folderId, long userId) {
        Plan plan = prepare(folderId, userId);
        checkSpace(userId, false);
        return new Link("/api/folders/zip?token=" + signer.signFolder(folderId, userId),
                plan.name(), plan.items().size(), plan.size());
    }

    private void checkSpace(long userId, boolean reserve) {
        synchronized (active) {
            if (active.size() >= 3 || active.contains(userId)) {
                throw new BusinessException(ErrorCode.CLOUD_ZIP_BUSY);
            }
            if (reserve) active.add(userId);
        }
    }

    @FunctionalInterface
    interface Sender {
        void send(Path path, String name) throws IOException;
    }

    void download(String token, Sender sender) throws IOException {
        var claims = signer.verifyFolder(token);
        Plan plan = prepare(claims.folderId(), claims.userId());
        checkSpace(claims.userId(), true);
        try {
            Files.createDirectories(directory);
            Path path = Files.createTempFile(directory, "folder-", ".zip");
            try {
                write(plan, path);
                sender.send(path, plan.name());
            } finally {
                remove(path);
            }
        } finally {
            synchronized (active) {
                active.remove(claims.userId());
            }
        }
    }

    private Plan prepare(long folderId, long userId) {
        return read.execute(status -> {
            Folder root = folders.findActive(folderId).orElseThrow(() -> ApiException.notFound("폴더"));
            long team = root.getTeamId();
            teams.requireMember(team, userId);
            Map<Long, List<Folder>> children = new HashMap<>();
            Set<Long> launchpads = new HashSet<>();
            for (Folder folder : folders.findByTeamIdAndDeletedAtIsNullOrderByNameAsc(team)) {
                if (folder.getParentId() == null && CloudBundles.LAUNCHPAD_ROOT.equals(folder.getName())) {
                    launchpads.add(folder.getId());
                }
                children.computeIfAbsent(folder.getParentId(), key -> new ArrayList<>()).add(folder);
            }
            Map<Long, Folder> tree = new HashMap<>();
            var queue = new ArrayDeque<Folder>();
            queue.add(root);
            while (!queue.isEmpty()) {
                Folder next = queue.remove();
                if (tree.putIfAbsent(next.getId(), next) == null) {
                    queue.addAll(children.getOrDefault(next.getId(), List.of()));
                }
            }
            List<Item> items = jdbc.query("""
                    select f.folder_id, f.name, v.storage_key, v.size_bytes
                      from files f join file_versions v on v.id = f.current_version_id and v.file_id = f.id
                     where f.team_id = ? and f.deleted_at is null and f.folder_id = any (?)
                     order by f.id limit 501
                    """, (rs, i) -> new Item(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                    team, tree.keySet().toArray(Long[]::new));
            if (items.isEmpty()) throw ApiException.badRequest("받을 파일이 없어요.");
            if (items.size() > 500) throw ApiException.badRequest(TOO_BIG);
            long size = 0;
            // 발사 폴더: 위 폴더째 받아도 설정 파일을 따로 담게, 받는 폴더뿐 아니라 하위 폴더도 봐요
            Set<Long> launches = new HashSet<>();
            for (Item item : items) {
                if (item.size() > MAX_BYTES - size) throw ApiException.badRequest(TOO_BIG);
                size += item.size();
                if (item.name().equals("시작하기.md")
                        && launchpads.contains(tree.get(item.folderId()).getParentId())) {
                    launches.add(item.folderId());
                }
            }
            // 파일이 든 경로만 만들어요. 이미 경로를 정한 곳에서 멈춰서 고리도 다시 돌지 않아요.
            Map<Long, ZipNames.Directory> paths = new HashMap<>();
            paths.put(folderId, new ZipNames.Directory(root.getName(), launches.contains(folderId)));
            for (Item item : items) {
                var missing = new ArrayDeque<Folder>();
                long id = item.folderId();
                while (!paths.containsKey(id)) {
                    Folder folder = tree.get(id);
                    missing.push(folder);
                    id = folder.getParentId();
                }
                var parent = paths.get(id);
                while (!missing.isEmpty()) {
                    Folder folder = missing.pop();
                    parent = parent.child(folder.getName(), launches.contains(folder.getId()));
                    paths.put(folder.getId(), parent);
                }
            }
            return new Plan(ZipNames.clean(root.getName()) + ".zip", size, items, paths);
        });
    }

    private void write(Plan plan, Path path) throws IOException {
        try (var zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            zip.setLevel(Deflater.BEST_SPEED);
            byte[] buffer = new byte[65536];
            long total = 0;
            for (Item item : plan.items()) {
                zip.putNextEntry(new ZipEntry(plan.paths().get(item.folderId()).file(item.name())));
                try (var in = storage.load(item.key()).getInputStream()) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > MAX_BYTES) throw ApiException.badRequest(TOO_BIG);
                        zip.write(buffer, 0, n);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    @PostConstruct
    void cleanup() {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        Instant cutoff = Instant.now().minus(1, ChronoUnit.HOURS);
        try (var paths = Files.newDirectoryStream(directory, "*.zip")) {
            for (Path path : paths) {
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        && Files.getLastModifiedTime(path).toInstant().isBefore(cutoff)) {
                    remove(path);
                }
            }
        } catch (IOException e) {
            log.warn("지난 ZIP 파일을 확인하지 못했어요", e);
        }
    }

    private void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("임시 ZIP 파일을 지우지 못했어요", e);
        }
    }
}
