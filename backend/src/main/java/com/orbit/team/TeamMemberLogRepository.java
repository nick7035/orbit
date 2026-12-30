package com.orbit.team;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TeamMemberLogRepository extends JpaRepository<TeamMemberLog, Long> {

    List<TeamMemberLog> findByTeamIdOrderByCreatedAtDescIdDesc(Long teamId, Pageable pageable);
}
