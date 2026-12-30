package com.orbit.chat;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.chat.dto.ChatDtos.AbandonedRoom;
import com.orbit.chat.dto.ChatDtos.CreateRoomRequest;
import com.orbit.chat.dto.ChatDtos.EditMessageRequest;
import com.orbit.chat.dto.ChatDtos.MessageDto;
import com.orbit.chat.dto.ChatDtos.ReadRequest;
import com.orbit.chat.dto.ChatDtos.RenameRoomRequest;
import com.orbit.chat.dto.ChatDtos.RoomDto;
import com.orbit.chat.dto.ChatDtos.RoomRead;
import com.orbit.chat.dto.ChatDtos.SharedItems;
import com.orbit.chat.dto.ChatDtos.SharedLink;
import com.orbit.chat.link.LinkPreview;
import com.orbit.chat.link.LinkPreviewFetcher;
import com.orbit.chat.dto.ChatDtos.SendMessageRequest;
import com.orbit.chat.dto.ChatDtos.ShareFileRequest;
import com.orbit.chat.dto.ChatDtos.UpdateRoomMembersRequest;
import com.orbit.common.TeamLookup.UserBrief;
import com.orbit.common.auth.CurrentUser;

/** 실시간 채팅 REST API. 새 메시지는 웹소켓 /topic/rooms/{roomId} 로도 방송돼요. */
@RestController
@RequestMapping("/api")
public class ChatController {

    private final ChatService chat;
    private final CurrentUser me;

    private final LinkPreviewFetcher linkPreviews;

    public ChatController(ChatService chat, CurrentUser me, LinkPreviewFetcher linkPreviews) {
        this.chat = chat;
        this.me = me;
        this.linkPreviews = linkPreviews;
    }

    /** 팀의 채팅방 목록 (안 읽은 수, 나를 멘션한 수 포함). 기본 방 "팀 대화"가 없으면 만들어요 */
    @GetMapping("/teams/{teamId}/rooms")
    public List<RoomDto> rooms(@PathVariable long teamId) {
        return chat.rooms(teamId, me.id());
    }

    /** 참여자가 모두 나간 지정 멤버 방의 이름 (팀장·관리자만). 지우기는 DELETE /rooms/{roomId} */
    @GetMapping("/teams/{teamId}/rooms/abandoned")
    public List<AbandonedRoom> abandonedRooms(@PathVariable long teamId) {
        return chat.abandonedRooms(teamId, me.id());
    }

    @PostMapping("/teams/{teamId}/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public RoomDto createRoom(@PathVariable long teamId, @Valid @RequestBody CreateRoomRequest req) {
        return chat.createRoom(teamId, me.id(), req.name(), req.privateRoom(), req.memberUserIds());
    }

    /** 채팅방 이름 바꾸기 (방을 만든 사람·팀장·관리자만) */
    @PatchMapping("/rooms/{roomId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void renameRoom(@PathVariable long roomId, @Valid @RequestBody RenameRoomRequest req) {
        chat.renameRoom(roomId, me.id(), req.name());
    }

    /** 채팅방 지우기 (만든 사람·팀장·관리자, 만든 사람이 나간 지정 멤버 방은 참여자 누구나). 메시지·투표도 같이 지워져요 */
    @DeleteMapping("/rooms/{roomId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRoom(@PathVariable long roomId) {
        chat.deleteRoom(roomId, me.id());
    }

    /**
     * 메시지 목록 (오래된 → 최신). beforeId: 그보다 오래된 것 (위로 스크롤), afterId: 그보다 새 것 (아래로 스크롤),
     * aroundId: 그 메시지를 가운데에 두고 앞뒤로 (검색 결과를 눌렀을 때)
     */
    @GetMapping("/rooms/{roomId}/messages")
    public List<MessageDto> messages(@PathVariable long roomId,
                                     @RequestParam(required = false) Long beforeId,
                                     @RequestParam(required = false) Long afterId,
                                     @RequestParam(required = false) Long aroundId,
                                     @RequestParam(defaultValue = "30") int size) {
        return chat.messages(roomId, me.id(), beforeId, afterId, aroundId, size);
    }

    @GetMapping("/rooms/{roomId}/messages/search")
    public List<MessageDto> search(@PathVariable long roomId, @RequestParam String q) {
        return chat.search(roomId, me.id(), q);
    }

    /** 모아보기: 이 방에 올라온 파일과 링크 */
    @GetMapping("/rooms/{roomId}/shared")
    public SharedItems shared(@PathVariable long roomId) {
        return chat.shared(roomId, me.id());
    }

    /** 모아보기의 "링크 전체 보기": 내가 들어갈 수 있는 팀 채팅방 모두 */
    @GetMapping("/teams/{teamId}/shared-links")
    public List<SharedLink> teamLinks(@PathVariable long teamId) {
        return chat.teamLinks(teamId, me.id());
    }

    /** 링크 카드의 제목·설명·그림. 못 읽으면 모두 null 이에요 */
    @GetMapping("/messages/{messageId}/links/{index}/preview")
    public LinkPreview linkPreview(@PathVariable long messageId, @PathVariable int index) {
        return linkPreviews.fetch(chat.linkUrl(messageId, index, me.id())); // 다른 사이트를 기다리는 동안 DB 연결은 안 잡아요
    }

    @PostMapping("/rooms/{roomId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto send(@PathVariable long roomId, @Valid @RequestBody SendMessageRequest req) {
        return chat.send(roomId, me.id(), req.content(), req.mentionUserIds(), req.replyToId(), req.clientKey());
    }

    /** 채팅방에 파일 올리기 (파일은 먼저 POST /api/teams/{teamId}/files 로 팀 클라우드에 올려요) */
    @PostMapping("/rooms/{roomId}/files")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto shareFile(@PathVariable long roomId, @Valid @RequestBody ShareFileRequest req) {
        return chat.shareFile(roomId, me.id(), req.fileId(), req.newVersion());
    }

    /** 이 방의 참여 멤버 목록 (@ 자동완성에도 써요) */
    @GetMapping("/rooms/{roomId}/members")
    public List<UserBrief> members(@PathVariable long roomId) {
        return chat.mentionCandidates(roomId, me.id());
    }

    /** 지정 멤버 채팅방의 참여 멤버 바꾸기 (만든 사람·팀장·관리자만) */
    @PutMapping("/rooms/{roomId}/members")
    public List<UserBrief> updateMembers(@PathVariable long roomId, @Valid @RequestBody UpdateRoomMembersRequest req) {
        return chat.updateRoomMembers(roomId, me.id(), req);
    }

    /** 지정 멤버 채팅방에서 나가기 */
    @DeleteMapping("/rooms/{roomId}/members/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leaveRoom(@PathVariable long roomId) {
        chat.leaveRoom(roomId, me.id());
    }

    @PutMapping("/rooms/{roomId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable long roomId, @RequestBody ReadRequest req) {
        chat.markRead(roomId, me.id(), req.messageId());
    }

    /** 방 사람들이 어디까지 읽었는지 (메시지 옆 안 읽은 사람 수). 그 뒤 바뀐 것은 웹소켓 ROOM_READ 로 와요 */
    @GetMapping("/rooms/{roomId}/reads")
    public List<RoomRead> reads(@PathVariable long roomId) {
        return chat.reads(roomId, me.id());
    }

    @PatchMapping("/messages/{messageId}")
    public MessageDto edit(@PathVariable long messageId, @Valid @RequestBody EditMessageRequest req) {
        return chat.edit(messageId, me.id(), req.content());
    }

    @DeleteMapping("/messages/{messageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long messageId) {
        chat.delete(messageId, me.id());
    }
}
