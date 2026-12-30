package com.orbit.cloud;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** file_versions — 같은 이름으로 다시 올리면 버전이 하나 늘어요 */
@Entity
@Table(name = "file_versions")
public class FileVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "file_id", nullable = false)
    private Long fileId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "storage_key", nullable = false, length = 500)
    private String storageKey;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "mime_type", length = 100)
    private String mimeType;

    /** 내용의 SHA-256 (16진수). 예전에 올린 파일은 비어 있고, 견줄 일이 생기면 그때 채워요 */
    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "uploaded_by")
    private Long uploadedBy;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected FileVersion() {
    }

    public FileVersion(Long fileId, int versionNo, String storageKey, long sizeBytes, String mimeType,
                       Long uploadedBy) {
        this.fileId = fileId;
        this.versionNo = versionNo;
        this.storageKey = storageKey;
        this.sizeBytes = sizeBytes;
        this.mimeType = mimeType;
        this.uploadedBy = uploadedBy;
        this.createdAt = OffsetDateTime.now();
    }

    void setContentHash(String contentHash) {
        this.contentHash = contentHash;
    }

    public Long getId() {
        return id;
    }

    public Long getFileId() {
        return fileId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getMimeType() {
        return mimeType;
    }

    public Long getUploadedBy() {
        return uploadedBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
