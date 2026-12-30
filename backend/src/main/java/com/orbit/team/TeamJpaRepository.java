package com.orbit.team;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 팀 엔티티(Team) 조회용 JPA 리포지토리 (초대 링크·팀원 권한 기능에서 써요).
 * 팀 만들기·목록은 JdbcTemplate 로 만든 {@link TeamRepository} 가 맡아요.
 */
public interface TeamJpaRepository extends JpaRepository<Team, Long> {

    Optional<Team> findBySlug(String slug);
}
