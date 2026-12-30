package com.orbit.vote;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

final class VoteRepositories {

    private VoteRepositories() {
    }
}

interface VoteRepository extends JpaRepository<Vote, Long> {

    List<Vote> findByIdIn(Collection<Long> ids);

    /** 같은 사람이 투표 버튼을 빠르게 여러 번 눌러도 순서대로 처리되게 잠가요 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vote v where v.id = :id")
    Optional<Vote> findForUpdate(Long id);
}

interface VoteOptionRepository extends JpaRepository<VoteOption, Long> {

    List<VoteOption> findByVoteIdInOrderByPositionAsc(Collection<Long> voteIds);
}
