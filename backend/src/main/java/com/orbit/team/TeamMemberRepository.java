package com.orbit.team;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface TeamMemberRepository extends JpaRepository<TeamMember, TeamMember.Key> {

    Optional<TeamMember> findByTeamIdAndUserId(Long teamId, Long userId);

    boolean existsByTeamIdAndUserId(Long teamId, Long userId);

    List<TeamMember> findByTeamIdOrderByJoinedAtAsc(Long teamId);

    List<TeamMember> findByUserIdOrderByJoinedAtAsc(Long userId);

    boolean existsByTeamIdAndRole(Long teamId, String role);

    /**
     * 팀원 행을 잠그고 읽어요 (트랜잭션이 끝날 때까지 다른 요청이 같은 행을 못 바꿔요).
     * 내보내기·역할 변경·팀장 넘기기·링크 만들기가 동시에 일어나도 꼬이지 않게 써요.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from TeamMember m where m.teamId = :teamId and m.userId = :userId")
    Optional<TeamMember> findForUpdate(@Param("teamId") Long teamId, @Param("userId") Long userId);
}
