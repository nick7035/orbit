package com.orbit.chat;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * chat_messages — 채팅 메시지.
 * type: TEXT, SYSTEM, FILE(예전 파일 업로드 알림. 지금은 새로 만들지 않아요), VOTE(투표 카드), COMMIT, AI
 * ref_type/ref_id: FILE 이면 files.id, VOTE 면 votes.id
 */
@Entity
@Table(name = "chat_messages")
public class ChatMessage {

    public static final String TEXT = "TEXT";
    public static final String SYSTEM = "SYSTEM";
    public static final String FILE = "FILE";
    public static final String VOTE = "VOTE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

    @Column(name = "sender_id")
    private Long senderId;

    @Column(nullable = false, length = 10)
    private String type;

    @Column(columnDefinition = "text")
    private String content;

    @Column(name = "ref_type", length = 20)
    private String refType;

    @Column(name = "ref_id")
    private Long refId;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "edited_at")
    private OffsetDateTime editedAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    protected ChatMessage() {
    }

    public ChatMessage(Long roomId, Long senderId, String type, String content, String refType, Long refId) {
        this.roomId = roomId;
        this.senderId = senderId;
        this.type = type;
        this.content = content;
        this.refType = refType;
        this.refId = refId;
        this.createdAt = OffsetDateTime.now();
    }

    public void edit(String newContent) {
        this.content = newContent;
        this.editedAt = OffsetDateTime.now();
    }

    public void softDelete() {
        this.deletedAt = OffsetDateTime.now();
    }

    public void attach(String refType, Long refId) {
        this.refType = refType;
        this.refId = refId;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public Long getId() {
        return id;
    }

    public Long getRoomId() {
        return roomId;
    }

    public Long getSenderId() {
        return senderId;
    }

    public String getType() {
        return type;
    }

    public String getContent() {
        return content;
    }

    public String getRefType() {
        return refType;
    }

    public Long getRefId() {
        return refId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getEditedAt() {
        return editedAt;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }
}
