package com.orbit.cloud;

import java.time.OffsetDateTime;

import org.hibernate.annotations.DynamicUpdate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** folders — 팀 클라우드 폴더. parent_id 가 null 이면 최상위 */
@Entity
@DynamicUpdate
@Table(name = "folders")
public class Folder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    @Column(name = "parent_id")
    private Long parentId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    /** 휴지통으로 옮긴 때. 적는 일은 FolderTrash 가 SQL 로 해요 */
    @Column(name = "deleted_at", insertable = false, updatable = false)
    private OffsetDateTime deletedAt;

    protected Folder() {
    }

    public Folder(Long teamId, Long parentId, String name, Long createdBy) {
        this.teamId = teamId;
        this.parentId = parentId;
        this.name = name;
        this.createdBy = createdBy;
        this.createdAt = OffsetDateTime.now();
    }

    public void rename(String name) {
        this.name = name;
    }

    public void moveTo(Long parentId) {
        this.parentId = parentId;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public Long getId() {
        return id;
    }

    public Long getTeamId() {
        return teamId;
    }

    public Long getParentId() {
        return parentId;
    }

    public String getName() {
        return name;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
