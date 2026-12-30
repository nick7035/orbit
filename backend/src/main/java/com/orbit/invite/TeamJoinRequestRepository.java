package com.orbit.invite;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface TeamJoinRequestRepository extends JpaRepository<TeamJoinRequest, Long> {

    boolean existsByTeamIdAndUserIdAndStatus(Long teamId, Long userId, TeamJoinRequest.Status status);

    List<TeamJoinRequest> findByTeamIdAndStatusOrderByCreatedAtAsc(Long teamId, TeamJoinRequest.Status status);

    /**
     * 신청 행을 잠그고 읽어요. 두 관리자가 동시에 수락·거절해도 두 번째 요청은 첫 번째가 끝난 상태를 봐요.
     */
    /** 신청한 사람 번호만 (행을 읽어 두지 않아서, 잠근 뒤 {@link #findForUpdate} 가 새 값을 읽어요) */
    @Query("select r.userId from TeamJoinRequest r where r.id = :id and r.teamId = :teamId")
    Optional<Long> findApplicant(@Param("id") Long id, @Param("teamId") Long teamId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from TeamJoinRequest r where r.id = :id and r.teamId = :teamId")
    Optional<TeamJoinRequest> findForUpdate(@Param("id") Long id, @Param("teamId") Long teamId);
}
