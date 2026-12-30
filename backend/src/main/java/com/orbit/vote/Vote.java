package com.orbit.vote;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** votes — 채팅 안에서 만든 투표. message_id 의 채팅 메시지(type VOTE)가 투표 카드로 보여요. */
@Entity
@Table(name = "votes")
public class Vote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "message_id", nullable = false, unique = true)
    private Long messageId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false)
    private boolean multiple;

    @Column(nullable = false)
    private boolean anonymous;

    /** 마감 시각. 지나면 투표할 수 없어요. null 이면 직접 마감하기 전까지 열려 있어요 */
    @Column(name = "closes_at")
    private OffsetDateTime closesAt;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected Vote() {
    }

    public Vote(Long messageId, String title, boolean multiple, boolean anonymous, OffsetDateTime closesAt,
                Long createdBy) {
        this.messageId = messageId;
        this.title = title;
        this.multiple = multiple;
        this.anonymous = anonymous;
        this.closesAt = closesAt;
        this.createdBy = createdBy;
        this.createdAt = OffsetDateTime.now();
    }

    public boolean isClosed() {
        return closesAt != null && !closesAt.isAfter(OffsetDateTime.now());
    }

    public void closeNow() {
        this.closesAt = OffsetDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public Long getMessageId() {
        return messageId;
    }

    public String getTitle() {
        return title;
    }

    public boolean isMultiple() {
        return multiple;
    }

    public boolean isAnonymous() {
        return anonymous;
    }

    public OffsetDateTime getClosesAt() {
        return closesAt;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
