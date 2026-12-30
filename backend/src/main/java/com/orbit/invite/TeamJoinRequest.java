package com.orbit.invite;

import java.time.OffsetDateTime;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 팀 가입 신청 (team_join_requests) */
@Entity
@Table(name = "team_join_requests")
public class TeamJoinRequest {

    public enum Status { PENDING, APPROVED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    /** 신청한 사람 */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 예전 초대 링크 방식의 기록. 팀 주소로 신청하면 null */
    @Column(name = "invite_id")
    private Long inviteId;

    /** 예전 초대 링크의 초대한 사람. 팀 주소로 신청하면 null */
    @Column(name = "inviter_id")
    private Long inviterId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "reviewed_by")
    private Long reviewedBy;

    @Column(name = "reviewed_at")
    private OffsetDateTime reviewedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected TeamJoinRequest() {
    }

    public TeamJoinRequest(Long teamId, Long userId, OffsetDateTime now) {
        this.teamId = teamId;
        this.userId = userId;
        this.status = Status.PENDING;
        this.createdAt = now;
    }

    public void approve(Long reviewerId, OffsetDateTime now) {
        review(Status.APPROVED, reviewerId, now);
    }

    public void reject(Long reviewerId, OffsetDateTime now) {
        review(Status.REJECTED, reviewerId, now);
    }

    private void review(Status result, Long reviewerId, OffsetDateTime now) {
        if (status != Status.PENDING) {
            throw new BusinessException(ErrorCode.JOIN_REQUEST_ALREADY_REVIEWED);
        }
        this.status = result;
        this.reviewedBy = reviewerId;
        this.reviewedAt = now;
    }

    public Long getId() {
        return id;
    }

    public Long getTeamId() {
        return teamId;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getInviteId() {
        return inviteId;
    }

    public Long getInviterId() {
        return inviterId;
    }

    public Status getStatus() {
        return status;
    }

    public Long getReviewedBy() {
        return reviewedBy;
    }

    public OffsetDateTime getReviewedAt() {
        return reviewedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
