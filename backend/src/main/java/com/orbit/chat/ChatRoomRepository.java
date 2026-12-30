package com.orbit.chat;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {

    List<ChatRoom> findByTeamIdOrderByIdAsc(Long teamId);

    Optional<ChatRoom> findFirstByTeamIdAndTypeOrderByIdAsc(Long teamId, String type);
}
