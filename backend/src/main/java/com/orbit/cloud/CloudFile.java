package com.orbit.cloud;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

/**
 * files — 팀 클라우드 파일. 실제 내용은 file_versions 의 storage_key 위치에 있어요.
 * deleted_at 이 있으면 휴지통에 있는 파일이에요.
 * (ai_summary, ai_tags 등 ai_ 칸은 AI 담당(com.orbit.ai.FileAiService)이 채우고, 읽기는 FileAiReader 가 해요)
 *
 * <p>@DynamicUpdate: 고친 칸만 UPDATE 해요. 모든 칸을 쓰면 이름을 바꾸는 사이에 저장된 새 버전 번호를 옛 값으로 되돌려서,
 * 방금 올리거나 저장한 내용이 안 보여요.
 */
@Entity
@DynamicUpdate
@Table(name = "files")
public class CloudFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    @Column(name = "folder_id")
    private Long folderId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "current_version_id")
    private Long currentVersionId;

    @Column(name = "uploaded_by")
    private Long uploadedBy;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    protected CloudFile() {
    }

    public CloudFile(Long teamId, Long folderId, String name, Long uploadedBy) {
        this.teamId = teamId;
        this.folderId = folderId;
        this.name = name;
        this.uploadedBy = uploadedBy;
        this.createdAt = OffsetDateTime.now();
    }

    public void setCurrentVersion(Long versionId) {
        this.currentVersionId = versionId;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void moveTo(Long folderId) {
        this.folderId = folderId;
    }

    public void trash() {
        this.deletedAt = OffsetDateTime.now();
    }

    public void restore() {
        this.deletedAt = null;
    }

    public boolean isTrashed() {
        return deletedAt != null;
    }

    public Long getId() {
        return id;
    }

    public Long getTeamId() {
        return teamId;
    }

    public Long getFolderId() {
        return folderId;
    }

    public String getName() {
        return name;
    }

    public Long getCurrentVersionId() {
        return currentVersionId;
    }

    public Long getUploadedBy() {
        return uploadedBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }
}
