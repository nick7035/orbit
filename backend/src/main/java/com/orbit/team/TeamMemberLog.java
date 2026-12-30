package com.orbit.team;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 팀원 변동 기록 (team_member_logs): 누가 언제 누구를 어떻게 했는지 */
@Entity
@Table(name = "team_member_logs")
public class TeamMemberLog {

    public enum Action { JOINED, KICKED, LEFT, ROLE_CHANGED, LEADER_TRANSFERRED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Action action;

    /** 대상 팀원 */
    @Column(name = "target_id")
    private Long targetId;

    /** 한 사람 (스스로 나가면 targetId 와 같아요) */
    @Column(name = "actor_id")
    private Long actorId;

    @Column(name = "from_role")
    private String fromRole;

    @Column(name = "to_role")
    private String toRole;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected TeamMemberLog() {
    }

    public static TeamMemberLog of(Long teamId, Action action, Long targetId, Long actorId) {
        return withRoles(teamId, action, targetId, actorId, null, null);
    }

    public static TeamMemberLog withRoles(Long teamId, Action action, Long targetId, Long actorId,
                                          String fromRole, String toRole) {
        TeamMemberLog log = new TeamMemberLog();
        log.teamId = teamId;
        log.action = action;
        log.targetId = targetId;
        log.actorId = actorId;
        log.fromRole = fromRole;
        log.toRole = toRole;
        log.createdAt = OffsetDateTime.now();
        return log;
    }

    public Long getId() {
        return id;
    }

    public Long getTeamId() {
        return teamId;
    }

    public Action getAction() {
        return action;
    }

    public Long getTargetId() {
        return targetId;
    }

    public Long getActorId() {
        return actorId;
    }

    public String getFromRole() {
        return fromRole;
    }

    public String getToRole() {
        return toRole;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
