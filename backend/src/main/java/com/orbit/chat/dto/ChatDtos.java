package com.orbit.chat.dto;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.vote.dto.VoteDto;

/** 채팅 API 의 요청·응답 모양 */
public final class ChatDtos {

    private ChatDtos() {
    }

    /**
     * 채팅방 요약.
     * <ul>
     *   <li>canDelete: 내가 이 방을 지울 수 있는지 ({@code ChatService.canDeleteRoom}. 기본 방 "팀 대화"는 못 지워요)</li>
     *   <li>privateRoom: 지정 멤버만 참여하는 방인지 (false 면 팀원 전체 방)</li>
     *   <li>memberCount: 현재 이 방에 참여 중인 팀원 수</li>
     *   <li>canManageMembers: 내가 이 방의 참여 멤버를 바꿀 수 있는지 (지정 멤버 방의 만든 사람·팀장·관리자)</li>
     * </ul>
     */
    public record RoomDto(long id, long teamId, String type, String name,
                          long unreadCount, long mentionCount, Long lastMessageId, boolean canDelete,
                          boolean privateRoom, int memberCount, boolean canManageMembers, boolean canRename) {
    }

    /** 채팅방 이름 바꾸기 요청 */
    public record RenameRoomRequest(
            @NotBlank(message = "채팅방 이름을 입력해 주세요.") @Size(max = 100, message = "이름은 100자까지예요.") String name) {
    }

    /** 참여자가 모두 나간 지정 멤버 방. 팀장·관리자가 지울 수 있게 이름만 알려 줘요 (내용은 주지 않아요) */
    public record AbandonedRoom(long id, String name) {
    }

    /**
     * 새 채팅방 만들기 요청.
     * privateRoom 이 true 면 지정 멤버 전용 방을 만들어요 (만든 사람은 자동으로 포함돼요).
     * privateRoom 이 false 이거나 비어 있으면 팀원 전체가 참여하는 방이에요.
     */
    public record CreateRoomRequest(
            @NotBlank(message = "채팅방 이름을 입력해 주세요.") @Size(max = 100, message = "이름은 100자까지예요.") String name,
            @Schema(description = "true 면 고른 멤버만 참여하는 방, false·생략이면 팀원 전체 방")
            Boolean privateRoom,
            @Schema(description = "privateRoom 이 true 일 때 함께 참여할 팀원 id 목록 (만든 사람은 자동으로 들어가요)")
            List<Long> memberUserIds) {
    }

    /** 지정 멤버 채팅방의 참여 멤버 바꾸기 요청 */
    public record UpdateRoomMembersRequest(
            @Schema(description = "예전 화면: 참여할 팀원 전체 목록. addUserIds · removeUserIds 가 있으면 안 써요") List<Long> memberUserIds,
            @Schema(description = "새로 넣을 팀원") List<Long> addUserIds,
            @Schema(description = "뺄 팀원") List<Long> removeUserIds) {
    }

    /** 채팅 메시지 하나의 글자 수. 더 긴 글은 파일로 올려요 */
    public static final int MAX_TEXT = 10_000;
    private static final String TOO_LONG = "메시지는 10,000자까지 보낼 수 있어요. 더 길면 파일로 올려 주세요.";

    /** mentionUserIds: 화면의 @ 자동완성에서 고른 팀원 id */
    public record SendMessageRequest(
            @NotBlank(message = "메시지를 입력해 주세요.")
            @Size(max = MAX_TEXT, message = TOO_LONG) String content,
            List<Long> mentionUserIds,
            @Schema(description = "답장할 원래 메시지 id (같은 방의 메시지). 답장이 아니면 생략")
            Long replyToId,
            @Schema(description = "화면이 메시지마다 만드는 번호 (64자까지). 같은 번호로 다시 보내면 한 번만 저장돼요")
            String clientKey) {
    }

    /** 채팅방에 파일 올리기: 팀 클라우드에 먼저 올린 파일(fileId)을 이 방에 파일 메시지로 남겨요 */
    public record ShareFileRequest(
            @NotNull(message = "올릴 파일을 골라 주세요.") Long fileId,
            boolean newVersion) {
    }

    public record EditMessageRequest(
            @NotBlank(message = "메시지를 입력해 주세요.")
            @Size(max = MAX_TEXT, message = TOO_LONG) String content) {
    }

    public record ReadRequest(long messageId) {
    }

    public record MessageDto(long id, long roomId, String type, String content, UserBrief sender,
                             List<UserBrief> mentions, String refType, Long refId,
                             VoteDto vote, FileBrief file,
                             OffsetDateTime createdAt, OffsetDateTime editedAt, boolean deleted,
                             @Schema(description = "보낸 사람의 팀 역할 LEADER·MANAGER·MEMBER (팀을 나갔거나 알림이면 null). 누가 지울 수 있는지 정할 때 써요")
                             String senderRole,
                             @Schema(description = "남이 지운 메시지면 지운 사람의 역할 (LEADER·MANAGER·MEMBER), 아니면 null")
                             String deletedByRole,
                             @Schema(description = "답장이면 원래 메시지 요약, 아니면 null")
                             ReplyBrief reply) {
    }

    /** 답장한 원래 메시지 요약. deleted 면 content 는 null 이에요 */
    public record ReplyBrief(long id, UserBrief sender, String type, String content, boolean deleted) {
    }

    /**
     * 웹소켓으로 방송하는 이벤트. event:
     * MESSAGE_CREATED, MESSAGE_UPDATED, MESSAGE_DELETED (message 포함), VOTE_UPDATED (vote 포함)
     */
    public record ChatEvent(String event, long roomId, MessageDto message, VoteDto vote) {
    }

    /** 모아보기의 파일 하나. 같은 파일을 여러 번 올렸으면 가장 최근 메시지만 */
    public record SharedFile(long messageId, FileBrief file, UserBrief sender, OffsetDateTime createdAt) {
    }

    /** 모아보기의 링크 하나. index 는 그 메시지 안에서 몇 번째 링크인지 (0부터) */
    public record SharedLink(long messageId, int index, long roomId, String roomName, String url,
                             UserBrief sender, OffsetDateTime createdAt) {
    }

    /** 채팅방 모아보기 (최신순). 화면이 사진·동영상과 파일을 mimeType 으로 나눠요 */
    public record SharedItems(List<SharedFile> files, List<SharedLink> links) {
    }

    /** 이 사람이 방에서 어디까지 읽었는지. 메시지 id 가 이 값 이하면 읽은 거예요 */
    public record RoomRead(long userId, long messageId) {
    }

    /** 누가 더 읽었을 때 방에 방송해요 (event 는 늘 ROOM_READ) */
    public record ReadEvent(String event, long roomId, long userId, long messageId) {
    }
}
