package com.orbit.chat;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** 고치거나 지우기 전에 잠그고 읽어요. 겹치면 나중 것이 먼저 한 것(삭제 포함)을 보고 정하게요 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ChatMessage m where m.id = :id")
    Optional<ChatMessage> findForUpdate(Long id);

    /** 최신 메시지부터 (화면에서는 뒤집어서 오래된 순으로 보여 줘요) */
    @Query("select m from ChatMessage m where m.roomId = :roomId order by m.id desc")
    List<ChatMessage> findLatest(Long roomId, Pageable page);

    /** 위로 스크롤할 때: beforeId 보다 오래된 메시지 */
    @Query("select m from ChatMessage m where m.roomId = :roomId and m.id < :beforeId order by m.id desc")
    List<ChatMessage> findBefore(Long roomId, Long beforeId, Pageable page);

    /** 검색 결과로 건너갈 때: id 와 그보다 오래된 메시지 (id 포함) */
    @Query("select m from ChatMessage m where m.roomId = :roomId and m.id <= :id order by m.id desc")
    List<ChatMessage> findUpTo(Long roomId, Long id, Pageable page);

    /** 검색 결과에서 건너간 뒤 아래로 스크롤할 때: afterId 보다 새 메시지 (오래된 순) */
    @Query("select m from ChatMessage m where m.roomId = :roomId and m.id > :afterId order by m.id asc")
    List<ChatMessage> findAfter(Long roomId, Long afterId, Pageable page);

    /**
     * 메시지 검색 (pg_trgm 인덱스 idx_chat_messages_search 사용).
     * pattern 의 %, _ 는 ChatService 가 \ 로 막아 둬요. PostgreSQL 의 LIKE 는 원래 \ 를 escape 문자로 쓰니까
     * escape '\' 를 따로 적지 않아요 (적으면 IDE 의 SQL 검사가 '\' 를 닫히지 않은 문자열로 잘못 봐요)
     */
    @Query(value = """
            select * from chat_messages
            where room_id = :roomId and deleted_at is null and type = 'TEXT' and content ilike :pattern
            order by id desc limit 50""", nativeQuery = true)
    List<ChatMessage> search(Long roomId, String pattern);
}
