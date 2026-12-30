package com.orbit.cloud;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

final class CloudRepositories {

    private CloudRepositories() {
    }
}

interface FolderRepository extends JpaRepository<Folder, Long> {

    /** 이 팀의 쓰는 중인 폴더 (휴지통 폴더는 어디에서도 없는 폴더예요) */
    List<Folder> findByTeamIdAndDeletedAtIsNullOrderByNameAsc(Long teamId);

    @Query("select f from Folder f where f.id = :id and f.deletedAt is null")
    Optional<Folder> findActive(Long id);

    @Query("select count(f) > 0 from Folder f where f.teamId = :teamId and f.name = :name and f.deletedAt is null and "
            + "((:parentId is null and f.parentId is null) or f.parentId = :parentId)")
    boolean existsName(Long teamId, Long parentId, String name);

    boolean existsByParentIdAndDeletedAtIsNull(Long parentId);
}

interface CloudFileRepository extends JpaRepository<CloudFile, Long> {

    /** 파일 행을 잠가요. 이미 영구 삭제됐으면 비어 있어요 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from CloudFile f where f.id = :id")
    Optional<CloudFile> findForUpdate(Long id);

    @Query("select f from CloudFile f where f.teamId = :teamId and f.deletedAt is null and "
            + "((:folderId is null and f.folderId is null) or f.folderId = :folderId) order by f.name")
    List<CloudFile> findInFolder(Long teamId, Long folderId);

    /** 파일 이름 또는 올린 사람(이 프로젝트에서 보이는 이름)으로 찾기 */
    @Query(value = "select f.* from files f where f.team_id = :teamId and f.deleted_at is null and ("
            + "lower(f.name) like lower(:pattern) escape '\\' "
            + "or lower(member_name(:teamId, f.uploaded_by)) like lower(:pattern) escape '\\') order by f.name",
            nativeQuery = true)
    List<CloudFile> searchByName(Long teamId, String pattern);

    /** 휴지통 파일. 폴더와 함께 지운 것은 그 폴더 안에 있어서 빼요 */
    @Query(value = "select f.* from files f left join folders fo on fo.id = f.folder_id "
            + "where f.team_id = :teamId and f.deleted_at is not null and fo.deleted_at is distinct from f.deleted_at "
            + "order by f.deleted_at desc", nativeQuery = true)
    List<CloudFile> findTrash(Long teamId);

    @Query("select f from CloudFile f where f.teamId = :teamId and f.deletedAt is null and f.name = :name and "
            + "((:folderId is null and f.folderId is null) or f.folderId = :folderId) order by f.id desc")
    List<CloudFile> findAllActiveByName(Long teamId, Long folderId, String name);

    /** 예전에 같은 이름이 둘 생긴 팀도 오류가 나지 않게, 여러 개면 가장 새것 */
    default Optional<CloudFile> findActiveByName(Long teamId, Long folderId, String name) {
        return findAllActiveByName(teamId, folderId, name).stream().findFirst();
    }

    /**
     * 같은 (팀, 폴더, 이름)의 활성 파일이 둘 생기지 않게 하는 잠금. 트랜잭션이 끝날 때 풀려요.
     * 이름이 겹치는지 확인하기({@link #findActiveByName}) 전에 불러요. 여러 서버가 같은 DB 를 써도 돼요
     */
    default void lockName(Long teamId, Long folderId, String name) {
        advisoryLock("orbit-file:" + teamId + ":" + (folderId == null ? 0 : folderId) + ":" + name);
    }

    /** 비어 있는 이름을 골라 잠가요: "사진.png" → "사진 (2).png" → … */
    default String lockFreeName(Long teamId, Long folderId, String name) {
        for (int n = 1; ; n++) {
            String candidate = n == 1 ? name : ZipNames.fit(name, " (" + n + ")");
            lockName(teamId, folderId, candidate);
            if (findActiveByName(teamId, folderId, candidate).isEmpty()) {
                return candidate;
            }
        }
    }

    /** 같은 곳에 같은 이름의 폴더가 둘 생기지 않게 하는 잠금 */
    default void lockFolderName(Long teamId, Long parentId, String name) {
        advisoryLock("orbit-folder:" + teamId + ":" + (parentId == null ? 0 : parentId) + ":" + name);
    }

    /** 폴더 나무를 바꾸는 일(폴더 지우기 · 복원 · 옮기기 · 휴지통 비우기)은 팀마다 차례로. 다른 잠금보다 먼저 잡아요 */
    default void lockTree(Long teamId) {
        advisoryLock("orbit-folder-tree:" + teamId);
    }

    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) t", nativeQuery = true)
    int advisoryLock(String key);

    @Query("select count(f) > 0 from CloudFile f where f.folderId = :folderId and f.deletedAt is null")
    boolean existsActiveInFolder(Long folderId);
}

interface FileVersionRepository extends JpaRepository<FileVersion, Long> {

    List<FileVersion> findByFileIdOrderByVersionNoDesc(Long fileId);

    List<FileVersion> findByIdIn(Collection<Long> ids);

    @Query("select coalesce(max(v.versionNo), 0) from FileVersion v where v.fileId = :fileId")
    int maxVersion(Long fileId);
}
