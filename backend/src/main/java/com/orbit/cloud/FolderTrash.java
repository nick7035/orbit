package com.orbit.cloud;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.cloud.dto.CloudDtos.FolderContentsDto;
import com.orbit.cloud.dto.CloudDtos.FolderDto;
import com.orbit.cloud.dto.CloudDtos.TrashFolderDto;
import com.orbit.cloud.preview.DocumentPreviewService;
import com.orbit.cloud.storage.StorageService;
import com.orbit.common.AfterCommit;
import com.orbit.common.ApiException;
import com.orbit.common.TeamLookup;

/**
 * 폴더째 휴지통: 지우기 · 복원 · 영구 삭제. 설계: docs/클라우드-폴더-삭제-드래그-설계.md 1 · 2장
 *
 * <p>함께 지운 폴더 · 파일은 deleted_at 이 똑같아요. 이것을 "묶음" 이라고 하고, 수 세기 · 복원 · 영구 삭제는 묶음 안에서만 해요.
 * 잠금 순서는 나무 → 폴더 행(번호순) → 이름 → 파일 행(번호순) → 미리보기 행.
 */
@Service
public class FolderTrash {

    /** 고른 휴지통 폴더에서 내려가며, 같은 때 지운 폴더 */
    private static final String BUNDLE = """
            with recursive b(id, deleted_at) as (
                select id, deleted_at from folders where id = any (?) and deleted_at is not null
                union
                select c.id, c.deleted_at from folders c join b on c.parent_id = b.id and c.deleted_at = b.deleted_at
            )
            select id from b""";

    /** 묶음 폴더에 든 파일 중 폴더와 같은 때 지운 것 */
    private static final String BUNDLE_FILES = """
            select f.id from files f join folders fo on fo.id = f.folder_id
             where fo.id = any (?) and f.deleted_at = fo.deleted_at
             order by f.id""";

    private record Row(long id, long teamId, Long parentId, String name, OffsetDateTime deletedAt,
                       OffsetDateTime createdAt) {
        FolderDto dto() {
            return new FolderDto(id, parentId, name, createdAt);
        }
    }

    private final JdbcTemplate jdbc;
    private final TeamLookup teams;
    private final FolderRepository folders;
    private final CloudFileRepository files;
    private final CloudBundles bundles;
    private final DocumentPreviewService previews;
    private final StorageService storage;

    FolderTrash(JdbcTemplate jdbc, TeamLookup teams, FolderRepository folders, CloudFileRepository files,
                CloudBundles bundles, DocumentPreviewService previews, StorageService storage) {
        this.jdbc = jdbc;
        this.teams = teams;
        this.folders = folders;
        this.files = files;
        this.bundles = bundles;
        this.previews = previews;
        this.storage = storage;
    }

    // ------------------------------------------------------------------ 보기

    /** 지우기 전에 보여 줄, 안에 든 것 (자기 자신은 빼고) */
    @Transactional(readOnly = true)
    public FolderContentsDto contents(long folderId, long userId) {
        requireActiveMember(folderId, userId);
        return jdbc.queryForObject("""
                with recursive t(id) as (
                    select ?::bigint
                    union
                    select c.id from folders c join t on c.parent_id = t.id where c.deleted_at is null
                )
                select count(distinct f.id), (select count(*) - 1 from t), coalesce(sum(v.size_bytes), 0)
                  from files f left join file_versions v on v.file_id = f.id
                 where f.folder_id in (select id from t) and f.deleted_at is null""",
                (rs, i) -> new FolderContentsDto(rs.getLong(1), rs.getLong(2), rs.getLong(3)), folderId);
    }

    /** 휴지통의 맨 위 폴더. 늦게 지운 것부터 */
    @Transactional(readOnly = true)
    public List<TrashFolderDto> trashed(long teamId, long userId) {
        teams.requireMember(teamId, userId);
        return jdbc.query("""
                with recursive b(root, id, deleted_at) as (
                    select f.id, f.id, f.deleted_at from folders f left join folders p on p.id = f.parent_id
                     where f.team_id = ? and f.deleted_at is not null and p.deleted_at is distinct from f.deleted_at
                    union
                    select b.root, c.id, c.deleted_at from folders c
                      join b on c.parent_id = b.id and c.deleted_at = b.deleted_at
                ), inside as (
                    select b.root, count(distinct f.id) as file_count, coalesce(sum(v.size_bytes), 0) as size_bytes
                      from b join files f on f.folder_id = b.id and f.deleted_at = b.deleted_at
                      left join file_versions v on v.file_id = f.id
                     group by b.root
                )
                select r.id, r.parent_id, r.name, r.deleted_at, coalesce(i.file_count, 0),
                       (select count(*) - 1 from b where b.root = r.id), coalesce(i.size_bytes, 0)
                  from folders r left join inside i on i.root = r.id
                 where r.id in (select root from b)
                 order by r.deleted_at desc, r.id desc""",
                (rs, i) -> new TrashFolderDto(rs.getLong(1), rs.getObject(2, Long.class), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class), rs.getLong(5), rs.getLong(6), rs.getLong(7)), teamId);
    }

    // ------------------------------------------------------------------ 지우기

    /** withContents 가 아니면 빈 폴더만 (배포 뒤에도 열려 있던 옛 화면이 통째로 지우지 않게) */
    @Transactional
    public void delete(long folderId, long userId, boolean withContents) {
        long teamId = requireActiveMember(folderId, userId);
        files.lockTree(teamId);
        if (!withContents) {
            // 잠근 뒤에 비었는지 봐요. 이 폴더를 쓰는 중인 요청(하위 폴더·업로드·옮기기·복원)이 끝날 때까지 기다려요
            if (lockActive(List.of(folderId)).isEmpty()) {
                throw ApiException.notFound("폴더");
            }
            if (folders.existsByParentIdAndDeletedAtIsNull(folderId) || files.existsActiveInFolder(folderId)) {
                throw ApiException.conflict("폴더 안에 파일이나 폴더가 있어요. 먼저 비워 주세요.");
            }
            mark(folderId, List.of(folderId), List.of());
            return;
        }
        Set<Long> locked = new HashSet<>();
        List<Long> found = activeUnder(folderId);
        // 잠그는 사이 새 하위 폴더가 생겼으면 그것도 잠가요. 잠근 폴더에는 더 들어올 수 없어요
        while (!locked.containsAll(found)) {
            locked.addAll(lockActive(found));
            if (!locked.contains(folderId)) {
                throw ApiException.notFound("폴더");
            }
            found = activeUnder(folderId);
        }
        List<Long> inside = jdbc.queryForList("select id from files where folder_id = any (?) and deleted_at is null "
                + "order by id for update", Long.class, (Object) array(found));
        mark(folderId, found, inside);
    }

    private List<Long> activeUnder(long folderId) {
        return jdbc.queryForList("""
                with recursive t(id) as (
                    select ?::bigint
                    union
                    select c.id from folders c join t on c.parent_id = t.id where c.deleted_at is null
                )
                select id from t""", Long.class, folderId);
    }

    private List<Long> lockActive(List<Long> ids) {
        return jdbc.queryForList("select id from folders where id = any (?) and deleted_at is null "
                + "order by id for update", Long.class, (Object) array(ids));
    }

    /** 모두에 똑같은 시각을 적어요. 먼저 따로 지운 것보다 늘 뒤라서 묶음이 섞이지 않아요 */
    private void mark(long rootId, List<Long> folderIds, List<Long> fileIds) {
        OffsetDateTime at = jdbc.queryForObject("""
                with recursive t(id) as (
                    select ?::bigint
                    union
                    select c.id from folders c join t on c.parent_id = t.id
                )
                select greatest(clock_timestamp(), max(x.deleted_at) + interval '1 microsecond')
                  from (select deleted_at from folders where id in (select id from t)
                        union all
                        select deleted_at from files where folder_id in (select id from t)) x""",
                OffsetDateTime.class, rootId);
        jdbc.update("update folders set deleted_at = ? where id = any (?)", at, array(folderIds));
        if (!fileIds.isEmpty()) {
            jdbc.update("update files set deleted_at = ? where id = any (?)", at, array(fileIds));
        }
    }

    // ------------------------------------------------------------------ 복원

    @Transactional
    public FolderDto restore(long folderId, long userId) {
        Row seen = row(folderId);
        teams.requireMember(seen.teamId(), userId);
        if (seen.deletedAt() == null) {
            return seen.dto();
        }
        long teamId = seen.teamId();
        // 1) 나무 잠금을 맨 먼저. 이 안에서는 지우기 · 옮기기 · 복원 · 비우기가 못 끼어들어서, 다시 읽은 값으로만 판단해요
        files.lockTree(teamId);
        Row now = row(folderId);
        if (now.deletedAt() == null) {
            return now.dto();
        }
        if (exists("select exists (select 1 from folders f join folders p on p.id = f.parent_id "
                + "and p.deleted_at = f.deleted_at where f.id = ?)", folderId)) {
            throw ApiException.conflict("함께 지운 위 폴더를 복원해 주세요.");
        }
        // 2) 설계도 폴더는 갈 곳을 폴더 · 파일 행을 잠그기 전에 정해요 (새 폴더를 만들면 팀 행을 잡아요)
        boolean top = now.parentId() == null && isLaunchpadTop(now);
        Long merge = null;
        Long design = null;
        if (top) {
            files.lockFolderName(teamId, null, CloudBundles.LAUNCHPAD_ROOT);
            merge = activeLaunchpad(teamId);
        } else if (needsDesignHome(now)) {
            design = bundles.topFolder(teamId, userId, CloudBundles.LAUNCHPAD_ROOT);
        }
        List<Long> bundle = jdbc.queryForList(BUNDLE, Long.class, (Object) array(List.of(folderId)));
        jdbc.queryForList("select id from folders where id = any (?) order by id for update", Long.class,
                (Object) array(bundle));
        if (merge != null) {
            return mergeLaunchpad(now, merge, bundle);
        }
        // 3) 갈 곳 4) 이름
        Long target = design;
        if (target == null && now.parentId() != null && !jdbc.queryForList(
                "select id from folders where id = ? and deleted_at is null for key share", Long.class,
                now.parentId()).isEmpty()) {
            target = now.parentId();
        }
        String name = freeFolderName(teamId, target, now.name());
        List<Long> inside = lockBundleFiles(bundle);
        // 5) 한 줄은 한 번만 고쳐요 (두 번 고치면 팀 행을 다시 확인하느라 잠가요)
        jdbc.update("update folders set parent_id = ?, name = ?, deleted_at = null where id = ?", target, name,
                folderId);
        jdbc.update("update folders set deleted_at = null where id = any (?) and id <> ?", array(bundle), folderId);
        if (!inside.isEmpty()) {
            jdbc.update("update files set deleted_at = null where id = any (?)", (Object) array(inside));
        }
        return new FolderDto(folderId, target, name, now.createdAt());
    }

    /**
     * 원래 부모가 쓰는 중이면 늘 그 부모로 가요. 아니면 원래 부모가 맨 위 설계도 폴더였거나,
     * 부모가 없거나 휴지통인데 발사로 받은 폴더면 설계도 폴더로 돌아가야 해요 (설정 파일을 따로 빼는 자리).
     */
    private boolean needsDesignHome(Row folder) {
        if (folder.parentId() != null) {
            Row parent = row(folder.parentId());
            if (parent.deletedAt() == null) {
                return false;
            }
            if (parent.parentId() == null && isLaunchpadTop(parent)) {
                return true;
            }
        }
        return bundles.receivedFolder(folder.id());
    }

    /** 부모가 없는 "Launchpad 설계도". 받은 설계도의 제목이 같은 것일 수 있어서, 발사로 받은 폴더는 아니에요 */
    private boolean isLaunchpadTop(Row folder) {
        return CloudBundles.LAUNCHPAD_ROOT.equals(folder.name()) && !bundles.receivedFolder(folder.id());
    }

    private Long activeLaunchpad(long teamId) {
        return jdbc.queryForList("select id from folders where team_id = ? and parent_id is null and name = ? "
                + "and deleted_at is null order by id limit 1", Long.class, teamId, CloudBundles.LAUNCHPAD_ROOT)
                .stream().findFirst().orElse(null);
    }

    /** 쓰는 중인 설계도 폴더가 이미 있으면 "(2)" 로 만들지 않고 그 안으로 합쳐요 */
    private FolderDto mergeLaunchpad(Row root, long into, List<Long> bundle) {
        long teamId = root.teamId();
        jdbc.queryForList("select id from folders where id = ? for key share", Long.class, into);
        record Named(long id, String name) {
        }
        // 파일 행보다 이름을 먼저 잠가요
        Set<String> taken = new HashSet<>();
        List<Named> moving = new ArrayList<>();
        for (Named file : jdbc.query("select id, name from files where folder_id = ? and deleted_at = ? "
                + "order by name, id", (rs, i) -> new Named(rs.getLong(1), rs.getString(2)), root.id(),
                root.deletedAt())) {
            String free = file.name();
            for (int n = 2;; n++) {
                if (!taken.contains(free)) {
                    files.lockName(teamId, into, free);
                    if (files.findActiveByName(teamId, into, free).isEmpty()) {
                        break;
                    }
                }
                free = ZipNames.fit(file.name(), " (" + n + ")");
            }
            taken.add(free);
            moving.add(new Named(file.id(), free));
        }
        List<Named> children = jdbc.query("select id, name from folders where parent_id = ? and id = any (?) "
                + "order by name, id", (rs, i) -> new Named(rs.getLong(1), rs.getString(2)), root.id(),
                array(bundle));
        // 하위 폴더 이름도 파일 행보다 먼저 정해요 (폴더 행 → 이름 → 파일 행)
        List<Named> renamed = new ArrayList<>();
        for (Named child : children) {
            renamed.add(new Named(child.id(), freeFolderName(teamId, into, child.name())));
        }
        // 폴더의 시각을 비우기 전에 골라야 묶음 파일이 다 잡혀요
        List<Long> inside = lockBundleFiles(bundle);
        // 잠그는 사이 따로 복원된 파일은 옮기지 않아요
        moving.removeIf(file -> !inside.contains(file.id()));
        for (Named child : renamed) {
            jdbc.update("update folders set parent_id = ?, name = ?, deleted_at = null where id = ?", into,
                    child.name(), child.id());
        }
        List<Long> moved = new ArrayList<>(children.stream().map(Named::id).toList());
        moved.add(root.id());
        jdbc.update("update folders set deleted_at = null where id = any (?) and id <> all (?)", array(bundle),
                array(moved));
        for (Named file : moving) {
            jdbc.update("update files set folder_id = ?, name = ?, deleted_at = null where id = ?", into, file.name(),
                    file.id());
        }
        Set<Long> rest = new HashSet<>(inside);
        moving.forEach(file -> rest.remove(file.id()));
        if (!rest.isEmpty()) {
            jdbc.update("update files set deleted_at = null where id = any (?)", (Object) array(List.copyOf(rest)));
        }
        // 먼저 따로 지운 것은 휴지통에 둔 채 합친 폴더를 가리키게 해요
        jdbc.update("update folders set parent_id = ? where parent_id = ?", into, root.id());
        jdbc.update("update files set folder_id = ? where folder_id = ?", into, root.id());
        jdbc.update("delete from folders where id = ?", root.id());
        return row(into).dto();
    }

    /** "기획", "기획 (2)", … 중 비어 있는 이름을 잠가요 (100자까지) */
    private String freeFolderName(long teamId, Long parentId, String name) {
        for (int n = 1;; n++) {
            String suffix = n == 1 ? "" : " (" + n + ")";
            int end = Math.min(name.length(), 100 - suffix.length());
            if (end < name.length() && Character.isHighSurrogate(name.charAt(end - 1))) {
                end--;
            }
            String candidate = name.substring(0, end) + suffix;
            files.lockFolderName(teamId, parentId, candidate);
            if (!folders.existsName(teamId, parentId, candidate)) {
                return candidate;
            }
        }
    }

    private List<Long> lockBundleFiles(List<Long> bundle) {
        return jdbc.queryForList(BUNDLE_FILES + " for update of f", Long.class, (Object) array(bundle));
    }

    // ------------------------------------------------------------------ 영구 삭제

    /**
     * 휴지통에서 영구 삭제. 두 목록이 모두 null 이면 전부, 아니면 그중 휴지통 맨 위에 보이는 이 팀 것만.
     *
     * until 이 있으면 그때까지 지운 것만. 화면에서 본 뒤 복원됐다가 다시 지운 것은 남겨요.
     *
     * @return 지운 파일 수
     */
    @Transactional
    public int purge(long teamId, long userId, List<Long> fileIds, List<Long> folderIds, OffsetDateTime until) {
        teams.requireMember(teamId, userId);
        boolean all = fileIds == null && folderIds == null;
        List<Long> pickedFiles = fileIds == null ? List.of() : fileIds;
        List<Long> pickedFolders = folderIds == null ? List.of() : folderIds;
        if (!all && pickedFiles.isEmpty() && pickedFolders.isEmpty()) {
            return 0;
        }
        files.lockTree(teamId);
        // 폴더와 파일의 시각은 나무 잠금과 행 잠금 뒤에 견줘요
        OffsetDateTime limit = until == null ? OffsetDateTime.parse("9999-12-31T00:00:00Z") : until;
        List<Long> bundle;
        if (all) {
            bundle = jdbc.queryForList("select id from folders where team_id = ? and deleted_at <= ?",
                    Long.class, teamId, limit);
        } else {
            List<Long> roots = jdbc.queryForList("""
                    select f.id from folders f left join folders p on p.id = f.parent_id
                     where f.team_id = ? and f.id = any (?) and f.deleted_at <= ?
                       and p.deleted_at is distinct from f.deleted_at""", Long.class, teamId, array(pickedFolders),
                    limit);
            bundle = jdbc.queryForList(BUNDLE, Long.class, (Object) array(roots));
        }
        if (!bundle.isEmpty()) {
            // 떼어 놓을 자식까지 파일보다 먼저 잠가요
            jdbc.queryForList("select id from folders where team_id = ? and (id = any (?) or parent_id = any (?)) "
                    + "order by id for update", Long.class, teamId, array(bundle), array(bundle));
        }
        // 행을 잠그고 시작해요. 그사이 누가 복원하면 그 파일의 내용까지 지워지지 않게요 (복원은 여기가 끝날 때까지 기다려요)
        List<Long> targets;
        if (all) {
            targets = jdbc.queryForList("select id from files where team_id = ? and deleted_at <= ? "
                    + "order by id for update", Long.class, teamId, limit);
        } else {
            List<Long> wanted = new ArrayList<>(jdbc.queryForList(BUNDLE_FILES, Long.class, (Object) array(bundle)));
            wanted.addAll(jdbc.queryForList("""
                    select f.id from files f left join folders fo on fo.id = f.folder_id
                     where f.team_id = ? and f.id = any (?) and f.deleted_at is not null
                       and fo.deleted_at is distinct from f.deleted_at""", Long.class, teamId, array(pickedFiles)));
            targets = jdbc.queryForList("select id from files where team_id = ? and deleted_at <= ? "
                    + "and id = any (?) order by id for update", Long.class, teamId, limit, array(wanted));
        }
        int deleted = 0;
        if (!targets.isEmpty()) {
            Long[] ids = array(targets);
            List<String> keys = new ArrayList<>(jdbc.queryForList(
                    "select storage_key from file_versions where file_id = any(?)", String.class, (Object) ids));
            keys.addAll(previews.storageKeysOfFiles(ids));
            deleted = jdbc.update("delete from files where team_id = ? and deleted_at is not null and id = any(?)",
                    teamId, ids);
            AfterCommit.run(() -> keys.forEach(storage::deleteQuietly));
        }
        if (!bundle.isEmpty()) {
            // 안 떼면 on delete cascade 로 고르지 않은 폴더까지 지워져요
            jdbc.update("update folders set parent_id = null where parent_id = any (?) and id <> all (?)",
                    array(bundle), array(bundle));
            jdbc.update("delete from folders where id = any (?)", (Object) array(bundle));
        }
        return deleted;
    }

    // ------------------------------------------------------------------ 도우미

    private long requireActiveMember(long folderId, long userId) {
        long teamId = jdbc.queryForList("select team_id from folders where id = ? and deleted_at is null",
                Long.class, folderId).stream().findFirst().orElseThrow(() -> ApiException.notFound("폴더"));
        teams.requireMember(teamId, userId);
        return teamId;
    }

    private Row row(long folderId) {
        return jdbc.query("select id, team_id, parent_id, name, deleted_at, created_at from folders where id = ?",
                (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getObject(3, Long.class), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class), rs.getObject(6, OffsetDateTime.class)), folderId)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("폴더"));
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    private static Long[] array(List<Long> ids) {
        return ids.toArray(Long[]::new);
    }
}
