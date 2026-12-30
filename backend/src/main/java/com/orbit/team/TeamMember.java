package com.orbit.team;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * 팀원 (team_members). 기본키는 (team_id, user_id) 예요.
 *
 * 역할
 *   LEADER  팀장. 팀에 한 명. 모든 권한 + 역할 바꾸기·팀장 넘기기
 *   MANAGER 관리자. 가입 신청 수락·거절, 초대 링크 관리, 일반 팀원 내보내기
 *   MEMBER  팀원
 */
@Entity
@Table(name = "team_members")
@IdClass(TeamMember.Key.class)
public class TeamMember {

    public static final String LEADER = "LEADER";
    public static final String MANAGER = "MANAGER";
    public static final String MEMBER = "MEMBER";

    @Id
    @Column(name = "team_id")
    private Long teamId;

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(nullable = false)
    private String role;

    @Column(name = "joined_at", nullable = false)
    private OffsetDateTime joinedAt;

    protected TeamMember() {
    }

    /** 가입 신청이 수락돼 새로 들어온 팀원 */
    public static TeamMember newMember(Long teamId, Long userId) {
        TeamMember m = new TeamMember();
        m.teamId = teamId;
        m.userId = userId;
        m.role = MEMBER;
        m.joinedAt = OffsetDateTime.now();
        return m;
    }

    public boolean isLeader() {
        return LEADER.equals(role);
    }

    public boolean isManager() {
        return MANAGER.equals(role);
    }

    /** 가입 신청 수락·초대 링크 관리·팀원 내보내기를 할 수 있는지 (팀장·관리자) */
    public boolean canManage() {
        return isLeader() || isManager();
    }

    /** 이 사람이 target 을 내보낼 수 있는지: 팀장은 팀장 외 누구나, 관리자는 일반 팀원만, 자기 자신은 안 돼요 */
    public boolean canKick(TeamMember target) {
        if (target.userId.equals(userId) || target.isLeader()) {
            return false;
        }
        return isLeader() || (isManager() && MEMBER.equals(target.role));
    }

    public void changeRole(String role) {
        this.role = role;
    }

    public Long getTeamId() {
        return teamId;
    }

    public Long getUserId() {
        return userId;
    }

    public String getRole() {
        return role;
    }

    public OffsetDateTime getJoinedAt() {
        return joinedAt;
    }

    /** 복합 기본키 */
    public static class Key implements Serializable {

        private Long teamId;
        private Long userId;

        public Key() {
        }

        public Key(Long teamId, Long userId) {
            this.teamId = teamId;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(teamId, k.teamId) && Objects.equals(userId, k.userId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(teamId, userId);
        }
    }
}
